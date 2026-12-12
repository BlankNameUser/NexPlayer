package neel.nex.player;

import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.videolan.libvlc.Dialog;
import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaList;
import org.videolan.libvlc.interfaces.IMedia;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * SMB browsing through libVLC itself — v14: a faithful mirror of VLC
 * Android's own browsing path (org.videolan.libvlc.util.MediaBrowser
 * + NetworkProvider/BrowserProvider in the cloned vlc-android source,
 * commit b34e21f), NOT another home-grown SMB stack.
 *
 * The 13 versions before this one all did the same thing differently
 * from VLC, and every one of them failed the same way: the share or
 * folder listing came back EMPTY even with the correct password, and
 * the native login dialog was NEVER raised (v13's diagnostics never
 * once showed "[native login dialog shown]"). The differences, found
 * by reading VLC's real code, were:
 *
 *  1. PARSE FLAGS. VLC browses with
 *       media.parseAsync(ParseNetwork | DoInteract, 0)
 *     (MediaBrowser.browse(), libvlcjni). v1–v13 used
 *       media.parseAsync(FetchNetwork, timeout)
 *     FetchNetwork only fetches meta/art over the network — it does
 *     not enumerate a directory — and without DoInteract libvlc never
 *     raises the login dialog at all. That is why every v13 attempt
 *     returned "empty share list" in ~1 s regardless of credentials:
 *     the parse never listed anything and never asked for a login.
 *     The native modules prove the dialog is the credential path:
 *     modules/access/smb2.c vlc_smb2_open() first tries guest / URL
 *     userinfo / --smb-user/--smb-pwd with NO dialog, then loops
 *       while (STATUS_DENIED && vlc_credential_get(..., "smb-user",
 *             "smb-pwd", SMB_LOGIN_DIALOG_TITLE, ...) == 0)
 *     and modules/access/dsm/access.c does the same with
 *     SMB1_LOGIN_DIALOG_TITLE; both call vlc_credential_store() on
 *     success. No DoInteract, no dialog, no login, empty list.
 *
 *  2. EVENT-DRIVEN SUB-ITEMS. VLC calls media.subItems() BEFORE
 *     parseAsync, attaches a MediaList.EventListener to it BEFORE
 *     parsing, and collects items as ItemAdded events stream in;
 *     EndReached ends the browse (BrowserProvider.filesFlow collects
 *     onMediaAdded and closes on onBrowseEnd). v1–v13 polled
 *     media.isParsed() and then read subItems() once, breaking 1.5 s
 *     after the parse flag flipped — a poll that can return an empty
 *     list before the (never actually started) listing delivers.
 *     Here, completion is signalled by EndReached, with
 *     Media.Event.ParsedChanged + a 1.5 s grace as the fallback, and
 *     a 30 s watchdog as the backstop. A completed parse that yields
 *     zero items is a GENUINE empty result — never a failure, never
 *     a reason to run another engine. That distinction (completion
 *     signalled by the event, not by item count) is what v12/v13 got
 *     wrong when they treated "empty list" as "auth failed".
 *
 *  3. ONE INSTANCE, CALLBACKS ONCE. VLC keeps ONE LibVLC instance
 *     for the whole app (VLCInstance) and registers its dialog
 *     callbacks ONCE at startup
 *       Dialog.setCallbacks(VLCInstance.getInstance(...), DialogDelegate)
 *     (AppSetupDelegate.kt) — never per-browse, never cleared.
 *     v1–v13 churned a static instance per (user, pass, mode, domain)
 *     key, releasing it under in-flight parses (the v11 crash), and
 *     cleared the callbacks with setCallbacks(lib, null) in a finally
 *     block after every browse. Here there is exactly one browsing
 *     instance, created once, whose key is only (Prefer SMB 1,
 *     network caching); credentials are NEVER part of the key, so a
 *     login can never be destroyed by a later browse.
 *
 *  4. CREDENTIALS ONLY VIA THE NATIVE DIALOG (+ URL userinfo first).
 *     VLC passes NO --smb-user/--smb-pwd/--smb-domain options at all
 *     (VLCOptions.kt: only --smb-force-v1 when Prefer SMB 1 is on).
 *     The access modules read credentials in this order
 *     (vlc_credential_init from the URL, then vlc_credential_get):
 *     URL userinfo, --smb-user/--smb-pwd fallback, keystore, then
 *     the native login dialog. This class browses BARE smb:// URIs
 *     (no userinfo, no smb options) and lets the native dialog do
 *     the login — answered programmatically with the credentials the
 *     user already typed in OUR sign-in dialog, via
 *     postLogin(user, pass, store=true), exactly as VLC's own
 *     VlcLoginDialog does from its OK button. The dialog is answered
 *     AT MOST ONCE per browse: after a denial the native code
 *     re-raises the dialog, and answering the same (wrong) password
 *     again would loop forever — the second display is dismissed so
 *     the parse fails fast with a real auth error instead.
 *
 *  5. KEYSTORE. VLC passes --keystore + --keystore-file (VLCOptions.kt)
 *     so vlc_credential_store() has somewhere to persist the login
 *     (and vlc_credential_get can find it on the next browse without
 *     asking again). v1–v13 never passed --keystore, so even a
 *     successful postLogin(store=true) had nowhere to store. This
 *     class passes VLC's exact keystore options, pointed at the app's
 *     private keystore dir.
 *
 *  What is DELIBERATELY not copied from VLC: MediaBrowser also adds
 *  ":ignore-filetypes=<long list>" to every browse, which hides
 *  subtitle files (.srt/.ass/.ssa/.vtt) from listings. Our player
 *  relies on seeing those files (BrowserActivity.collectSubtitles
 *  finds the episode's .srt in the folder listing and attaches it as
 *  a slave), so the ignore option is left out on purpose.
 *
 *  browse() returns null ONLY when the parse never completed (could
 *  not start / watchdog); a completed parse returns the items, even
 *  when the list is empty. Callers must not treat empty as failure.
 */
public class VlcSmb {
    private static volatile String lastError = "";
    /** Last native error text (Dialog.ErrorMessage) from the most
     *  recent browse() call, "" when the native layer reported
     *  nothing. This is the only working native error channel. */
    private static volatile String lastNativeDiagnosis = "";
    /** True when the most recent browse() actually got an answer from
     *  the server (an item arrived, the parse completed, a dialog was
     *  shown, or a native error was raised) — the reachability
     *  evidence SmbClient uses for its final error. */
    private static volatile boolean lastReachedServer = false;
    /** True when the native layer raised its own login dialog during
     *  the most recent browse() attempt. */
    private static volatile boolean lastDialogShown = false;
    /** Error text the native layer surfaced through a Dialog.ErrorMessage. */
    private static volatile String lastDialogError = "";

    public static String lastError() { return lastError; }
    public static String lastNativeDiagnosis() { return lastNativeDiagnosis; }
    public static boolean lastReachedServer() { return lastReachedServer; }
    public static boolean lastDialogShown() { return lastDialogShown; }
    public static String lastDialogError() { return lastDialogError; }

    /** True when a native error text proves the credentials were rejected. */
    public static boolean diagnosisIsAuthFailure(String diag) {
        if (diag == null) return false;
        String d = diag.toLowerCase(java.util.Locale.US);
        return d.contains("logon rejected") || d.contains("wrong password")
                || d.contains("no such user") || d.contains("access denied")
                || d.contains("login failed") || d.contains("logon failure")
                || d.contains("status_logon_failure") || d.contains("0xc000006d");
    }

    /** True when a native error text proves the server could not be
     *  reached at all (as opposed to answering and refusing auth). */
    public static boolean diagnosisIsConnectFailure(String diag) {
        if (diag == null) return false;
        String d = diag.toLowerCase(java.util.Locale.US);
        return d.contains("refused") || d.contains("timed out") || d.contains("timeout")
                || d.contains("unreachable") || d.contains("no route")
                || d.contains("could not connect") || d.contains("failed to connect")
                || d.contains("network unreachable") || d.contains("host unreachable");
    }

    /** Watchdog for one browse: VLC waits indefinitely (timeout 0),
     *  but a hung parse must not block the UI thread's caller
     *  forever. 30 s is far above anything a LAN server needs (VLC
     *  does the whole flow in seconds) and only fires if the native
     *  parse truly never ends. */
    public static final int BROWSE_WATCHDOG_MS = 30000;
    /** Grace after MediaParsedChanged when EndReached has not fired:
     *  items stream in during the parse, so a short settle after the
     *  parse-completed event is enough to collect what arrived. */
    private static final int PARSED_GRACE_MS = 1500;

    // -------------------------------------------- one browsing instance
    //
    // VLC: ONE LibVLC instance for the whole app (VLCInstance), dialog
    // callbacks registered ONCE at startup, never cleared. The key
    // here is only (Prefer SMB 1, network caching) — the two options
    // that are fixed at instance creation. Credentials are NOT in the
    // key: they travel through the native login dialog / keystore, so
    // no browse can ever release the instance under another browse
    // or destroy an authenticated session (the v11 crash, the v13
    // "different instance" folder failure).

    private static LibVLC browseLib = null;
    private static String browseLibKey = null;

    /** Default SMB1 preference for this device (Prefs, default false since v3.4). */
    public static boolean forceV1(Context ctx) {
        try { return new Prefs(ctx).preferSmb1(); } catch (Exception e) { return false; }
    }

    /** Network caching for browsing, from Prefs (default 1500 ms, like VLC). */
    public static int browseCachingMs(Context ctx) {
        try { return new Prefs(ctx).networkCachingMs(); } catch (Exception e) { return 1500; }
    }

    /** VLC's browsing option set (VLCOptions.kt, browsing-relevant
     *  subset). NOTE what is absent on purpose: NO --smb-user,
     *  --smb-pwd or --smb-domain — VLC passes none of them; the
     *  credentials come from the URL userinfo (we browse bare URLs,
     *  so: none) and then the native login dialog, with the keystore
     *  below as the persistence. --smb-force-v1 follows the Prefer
     *  SMB 1 setting, exactly like VLC's default. */
    private static ArrayList<String> buildBrowseOptions(Context ctx) {
        ArrayList<String> options = new ArrayList<>();
        options.add("--network-caching=" + browseCachingMs(ctx));
        options.add("--no-video-title-show");
        options.add("--avcodec-hw=any");
        options.add("--aout=audiotrack");
        options.add("-v");
        if (forceV1(ctx)) options.add("--smb-force-v1");
        // VLC's keystore (VLCOptions.kt): without this,
        // vlc_credential_store() has nowhere to persist the login
        // from postLogin(store=true), and the next browse asks again.
        options.add("--keystore");
        options.add(Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                ? "file_crypt,none" : "file_plaintext,none");
        options.add("--keystore-file");
        options.add(new File(ctx.getDir("keystore", Context.MODE_PRIVATE), "file")
                .getAbsolutePath());
        return options;
    }

    /** Minimal browsing option set — the known-good shape, used as the
     *  fallback when the full set fails to create a LibVLC instance
     *  (the v8 "can't create LibVLC instance" lesson). Same as the
     *  full set minus the keystore/-v options; --smb-force-v1 kept
     *  (VLC passes it itself). */
    private static ArrayList<String> buildMinimalBrowseOptions(Context ctx) {
        ArrayList<String> options = new ArrayList<>();
        options.add("--network-caching=3000");
        options.add("--no-video-title-show");
        options.add("--avcodec-hw=any");
        options.add("--aout=audiotrack");
        if (forceV1(ctx)) options.add("--smb-force-v1");
        return options;
    }

    /** Message from the last failed LibVLC creation (full set, then minimal). */
    private static volatile String lastCreateError = null;

    /** One LibVLC creation attempt; null on failure (message saved). */
    private static LibVLC tryCreateLib(Context ctx, ArrayList<String> options) {
        try {
            return new LibVLC(ctx.getApplicationContext(), options);
        } catch (Exception e) {
            lastCreateError = e.getMessage();
            return null;
        }
    }

    /** Dialog.setCallbacks is @MainThread in libvlc (Dialog.java) and
     *  the callbacks are invoked on the main thread. browse() runs on
     *  a background thread, so hop to the main thread for the
     *  registration and wait for it — exactly once per instance. */
    private static void setCallbacksOnMain(final LibVLC lib) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            try { Dialog.setCallbacks(lib, CALLBACKS); } catch (Exception ignored) {}
            return;
        }
        final CountDownLatch latch = new CountDownLatch(1);
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override public void run() {
                try { Dialog.setCallbacks(lib, CALLBACKS); } catch (Exception ignored) {}
                latch.countDown();
            }
        });
        try { latch.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
    }

    private static synchronized LibVLC lib(Context ctx) {
        String key = (forceV1(ctx) ? "smb1" : "smb2") + "\n" + browseCachingMs(ctx);
        if (browseLib != null && !browseLib.isReleased() && key.equals(browseLibKey)) return browseLib;
        if (browseLib != null) {
            try { browseLib.release(); } catch (Exception ignored) {}
            browseLib = null;
        }
        LibVLC created = tryCreateLib(ctx, buildBrowseOptions(ctx));
        if (created == null) {
            created = tryCreateLib(ctx, buildMinimalBrowseOptions(ctx));
        }
        if (created == null) {
            lastError = "VLC engine failed to start: " + lastCreateError;
            browseLib = null;
            browseLibKey = null;
            return null;
        }
        browseLib = created;
        browseLibKey = key;
        // VLC registers the dialog callbacks ONCE at startup on the
        // shared instance and NEVER clears them. Same here: registered
        // once per instance creation, never set to null afterwards.
        setCallbacksOnMain(browseLib);
        return browseLib;
    }

    // -------------------------------------------- native login dialog
    //
    // The credentials for the browse currently running. Set by
    // browse() before parsing; read by the dialog callback (which
    // runs on the main thread, like VLC's own VlcLoginDialog OK
    // button). browse() is synchronized, so one browse runs at a
    // time and these are never shared between browses.
    private static volatile String pendingUser = "";
    private static volatile String pendingPass = "";
    /** 4.5.0: normalised host the pending credentials belong to,
     *  so forgetting that host mid-browse can drop them (and only
     *  them) before the native dialog is answered. */
    private static volatile String pendingHost = "";
    /** The native dialog has been answered once in this browse. The
     *  native modules re-raise the dialog after a denial (smb2.c /
     *  dsm access.c retry loop); answering the same credentials again
     *  would loop forever, so the second display is dismissed and
     *  the parse fails fast with a real auth error. */
    private static volatile boolean dialogAnswered = false;

    /** The single dialog callback set, registered once on the browsing
     *  instance — VLC's DialogDelegate shape, with our sign-in dialog's
     *  credentials as the answer instead of a UI prompt. */
    private static final Dialog.Callbacks CALLBACKS = new Dialog.Callbacks() {
        @Override public void onDisplay(Dialog.ErrorMessage msg) {
            try {
                String t = (msg.getTitle() != null ? msg.getTitle() : "") + ": "
                        + (msg.getText() != null ? msg.getText() : "");
                lastDialogError = t;
            } catch (Exception ignored) {}
        }
        @Override public void onDisplay(final Dialog.LoginDialog dlg) {
            lastDialogShown = true;
            try {
                String u = pendingUser;
                if (!dialogAnswered && u != null && !u.isEmpty()) {
                    // VLC's VlcLoginDialog posts the typed login with
                    // store=true on OK; same call, same flag — the
                    // keystore (see buildBrowseOptions) persists it.
                    dialogAnswered = true;
                    dlg.postLogin(u, pendingPass == null ? "" : pendingPass, true);
                } else {
                    // No credentials for this browse (guest attempt),
                    // or already answered once and denied again:
                    // dismiss so the parse fails fast instead of
                    // looping on the same login forever.
                    dlg.dismiss();
                }
            } catch (Exception ignored) {}
        }
        @Override public void onDisplay(Dialog.QuestionDialog dlg) { try { dlg.dismiss(); } catch (Exception ignored) {} }
        @Override public void onDisplay(Dialog.ProgressDialog dlg) {}
        @Override public void onCanceled(Dialog dlg) {}
        @Override public void onProgressUpdate(Dialog.ProgressDialog dlg) {}
    };

    private static boolean isServerRoot(String uri) {
        if (uri == null || !uri.startsWith("smb://")) return false;
        String rest = uri.substring("smb://".length());
        // Only an '@' BEFORE the first '/' is userinfo — an '@'
        // later in the path is part of a filename.
        int slash0 = rest.indexOf('/');
        int at = rest.indexOf('@');
        if (at >= 0 && (slash0 < 0 || at < slash0)) rest = rest.substring(at + 1);
        int slash = rest.indexOf('/');
        return slash < 0 || slash == rest.length() - 1;
    }

    /**
     * Browse an smb:// URI (server root, share, or folder) — VLC's way.
     *
     * Mirrors org.videolan.libvlc.util.MediaBrowser.browse():
     *   subItems() is taken BEFORE parseAsync, a MediaList listener is
     *   attached BEFORE parsing, items arrive as ItemAdded events, and
     *   EndReached ends the browse. Parse flags are ParseNetwork |
     *   DoInteract with timeout 0 (wait indefinitely, bounded here by
     *   the 30 s watchdog). The URI is BARE — no userinfo, no smb
     *   options — so the native login dialog is the credential path,
     *   answered from {@code user}/{@code pass} (the credentials the
     *   user typed in our sign-in dialog) with postLogin(store=true).
     *   Pass ""/"" for a guest attempt: the native dialog is dismissed
     *   and the parse fails fast if the server needs a login.
     *
     * Returns the items on a COMPLETED parse (possibly an empty list —
     * a genuinely empty folder), or null when the parse never
     * completed (could not start / watchdog). Check lastError() and
     * lastNativeDiagnosis() on null.
     *
     * Must be called off the main thread: the MediaList events arrive
     * on the main thread while this thread waits on the latch.
     */
    public static synchronized List<MediaItem> browse(Context ctx, String smbUri,
                                                      String user, String pass) {
        lastError = "";
        lastNativeDiagnosis = "";
        lastReachedServer = false;
        lastDialogShown = false;
        lastDialogError = "";
        pendingUser = user == null ? "" : user;
        pendingPass = pass == null ? "" : pass;
        pendingHost = DataWipe.normalizeHost(smbUri);
        dialogAnswered = false;

        LibVLC lib = lib(ctx);
        if (lib == null) return null;
        // Bare URI — VLC never puts SMB credentials in a URL for
        // browsing (NetworkServerDialog disables the username field
        // for SMB); the login goes through the native dialog.
        String uri = SmbClient.stripCredentials(smbUri);
        uri = uri.endsWith("/") ? uri : uri + "/";

        final List<MediaItem> collected =
                Collections.synchronizedList(new ArrayList<MediaItem>());
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicBoolean anyActivity = new AtomicBoolean(false);
        final AtomicBoolean ended = new AtomicBoolean(false);
        final Handler mainHandler = new Handler(Looper.getMainLooper());

        Media media = null;
        MediaList subs = null;
        try {
            media = new Media(lib, Uri.parse(uri));
            // VLC MediaBrowser: subItems() BEFORE parseAsync, listener
            // attached BEFORE parsing. Items stream in as events.
            subs = media.subItems();
            final MediaList subsFinal = subs;
            subs.setEventListener(new MediaList.EventListener() {
                @Override public void onEvent(MediaList.Event event) {
                    if (event == null) return;
                    if (event.type == MediaList.Event.ItemAdded && event.media != null) {
                        anyActivity.set(true);
                        try {
                            IMedia m = event.media;
                            Uri u = m.getUri();
                            if (u == null) return;
                            String itemUri = SmbClient.stripCredentials(u.toString());
                            int type = m.getType();
                            boolean isDir = type == IMedia.Type.Directory;
                            String name = m.getMeta(IMedia.Meta.Title);
                            if (name == null || name.isEmpty()) name = lastSegment(itemUri);
                            if (name == null || name.isEmpty()) return;
                            if (name.endsWith("$")) return; // hidden admin share
                            collected.add(new MediaItem(name, itemUri, isDir, true, 0));
                        } catch (Exception ignored) {}
                    } else if (event.type == MediaList.Event.EndReached) {
                        anyActivity.set(true);
                        if (ended.compareAndSet(false, true)) done.countDown();
                    }
                }
            }, null); // null handler -> main-thread handler (VLCObject)
            // Fallback completion: if EndReached is ever lost, the
            // parse-completed event still ends the browse after a
            // short grace for straggling ItemAdded events.
            final Media mediaFinal = media;
            media.setEventListener(new IMedia.EventListener() {
                @Override public void onEvent(IMedia.Event event) {
                    if (event != null && event.type == IMedia.Event.ParsedChanged) {
                        anyActivity.set(true);
                        mainHandler.postDelayed(new Runnable() {
                            @Override public void run() {
                                if (ended.compareAndSet(false, true)) done.countDown();
                            }
                        }, PARSED_GRACE_MS);
                    }
                }
            });
            boolean started = media.parseAsync(
                    IMedia.Parse.ParseNetwork | IMedia.Parse.DoInteract, 0);
            if (!started) {
                lastError = "Could not start browsing " + hostOf(uri);
                return null;
            }
            boolean finished = false;
            try {
                finished = done.await(BROWSE_WATCHDOG_MS, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ignored) { }
            // Reachability: the server answered if anything at all
            // came back from the native layer — unless the native
            // error proves the connection itself failed.
            lastReachedServer = anyActivity.get()
                    && !diagnosisIsConnectFailure(lastDialogError);
            if (!finished && collected.isEmpty()) {
                lastError = "No answer from " + hostOf(uri)
                        + " — check the server is on and on the same Wi-Fi.";
                return null;
            }
            return new ArrayList<>(collected);
        } catch (Exception e) {
            lastError = friendly(e);
            return null;
        } finally {
            // Detach the listeners first (VLCObject.setEventListener
            // cancels pending posted events), then release. The
            // callbacks are registered on the LibVLC instance, NOT
            // here — they are never cleared (VLC registers once).
            try { if (subs != null) subs.setEventListener(null, null); } catch (Exception ignored) {}
            try { if (media != null) media.setEventListener(null); } catch (Exception ignored) {}
            try { if (subs != null) subs.release(); } catch (Exception ignored) {}
            try { if (media != null) media.release(); } catch (Exception ignored) {}
            lastNativeDiagnosis = lastDialogError;
            if (lastDialogShown && !dialogAnswered) {
                lastNativeDiagnosis = ("login dialog shown but not answered"
                        + (lastNativeDiagnosis.isEmpty() ? "" : "; " + lastNativeDiagnosis));
            }
            pendingUser = "";
            pendingPass = "";
            pendingHost = "";
        }
    }

    /** Guest browse (no credentials): the native login dialog is
     *  dismissed, so a server that needs a login fails fast. */
    public static List<MediaItem> browse(Context ctx, String smbUri) {
        return browse(ctx, smbUri, "", "");
    }

    /** v16: video dimensions of ONE file — VLC's own way, NO playback,
     *  NO sound. VLC Android reads resolution from the PARSED media's
     *  video track, never by playing it:
     *  medialibrary MediaWrapper.init() — after media.isParsed(),
     *  VlcMigrationHelper.getMediaTracks(media) -> the first
     *  IMedia.VideoTrack -> mWidth / mHeight. Same here: parse the
     *  file (ParseNetwork | DoInteract, credentials via URL userinfo
     *  so no dialog is needed; the browsing instance's callbacks
     *  answer from pendingUser/pendingPass if one is raised), wait
     *  for ParsedChanged, read getTrack(i) for the VideoTrack.
     *  Returns {width, height} or null when the parse times out or
     *  the file has no video track. No MediaPlayer is ever created,
     *  no frame is decoded, no audio output exists in this path — a
     *  parse cannot produce sound. The background-play thumbnailer
     *  that used to supply these dimensions (v15, SmbThumbnailer) is
     *  DELETED: it leaked sound and produced nothing after 30+ s.
     *  Off-main-thread only; synchronized like browse() — same
     *  shared instance + pending credentials, so the two can never
     *  race. Callers must never treat null as an error: no label
     *  simply means no badge (never a wrong badge). */
    public static synchronized int[] videoDimensions(Context ctx, String uri,
                                                     String user, String pass) {
        pendingUser = user == null ? "" : user;
        pendingPass = pass == null ? "" : pass;
        pendingHost = DataWipe.normalizeHost(uri);
        dialogAnswered = false;
        LibVLC lib = lib(ctx);
        if (lib == null) {
            pendingUser = "";
            pendingPass = "";
            pendingHost = "";
            return null;
        }
        String playUri = uri;
        if (uri != null && uri.startsWith("smb://")) {
            playUri = SmbClient.playUri(uri, user, pass);
        }
        Media media = null;
        try {
            media = new Media(lib, Uri.parse(playUri));
            final CountDownLatch parsed = new CountDownLatch(1);
            media.setEventListener(new IMedia.EventListener() {
                @Override public void onEvent(IMedia.Event event) {
                    if (event != null && event.type == IMedia.Event.ParsedChanged) {
                        parsed.countDown();
                    }
                }
            });
            boolean started = media.parseAsync(
                    IMedia.Parse.ParseNetwork | IMedia.Parse.DoInteract, 0);
            if (!started) return null;
            boolean done = false;
            try {
                done = parsed.await(8000, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ignored) {}
            if (!done) return null;
            int n = 0;
            try { n = media.getTrackCount(); } catch (Exception ignored) {}
            for (int i = 0; i < n; i++) {
                try {
                    IMedia.Track t = media.getTrack(i);
                    if (t != null && t.type == IMedia.Track.Type.Video) {
                        IMedia.VideoTrack vt = (IMedia.VideoTrack) t;
                        if (vt.width > 0 && vt.height > 0) {
                            return new int[]{vt.width, vt.height};
                        }
                    }
                } catch (Exception ignored) {}
            }
            return null;
        } catch (Exception e) {
            return null;
        } finally {
            try { if (media != null) media.setEventListener(null); } catch (Exception ignored) {}
            try { if (media != null) media.release(); } catch (Exception ignored) {}
            pendingUser = "";
            pendingPass = "";
            pendingHost = "";
        }
    }

    /** List share names on a server via libVLC (smb://host/ -> shares). */
    public static List<String> listShareNames(Context ctx, String host, String user, String pass) {
        List<MediaItem> items = browse(ctx, "smb://" + host + "/", user, pass);
        if (items == null) return null;
        List<String> out = new ArrayList<>();
        for (MediaItem it : items) {
            if (it.isDirectory) out.add(it.name);
        }
        return out;
    }

    /** 4.5.0: delete libVLC's stored credential for these hosts
     *  (forget a server / proven auth failure, see DataWipe) from
     *  the keystore file buildBrowseOptions points libVLC at.
     *  The file is one entry per line,
     *  "{protocol:BASE64,user:BASE64,server:BASE64,…}:SECRET_BASE64"
     *  (modules/keystore/file.c) — file_crypt encrypts only the
     *  secret, the key values are plain base64, so this host's
     *  SMB lines can be dropped and every other line kept
     *  byte-identical, with no change to browsing/playback for
     *  any other host. The rewrite holds the same exclusive file
     *  lock libVLC itself takes (flock in file_open), so it can
     *  never interleave with a native store/find. Returns entries
     *  removed; 0 when no keystore file/entry exists. */
    public static int forgetStoredCredential(Context ctx,
                                             java.util.Set<String> normalizedHosts) {
        if (ctx == null || normalizedHosts == null || normalizedHosts.isEmpty()) {
            return 0;
        }
        // A browse of this host still in flight must not answer
        // the native dialog with the forgotten login afterwards.
        if (normalizedHosts.contains(pendingHost)) {
            pendingUser = "";
            pendingPass = "";
        }
        lastError = "";
        lastNativeDiagnosis = "";
        lastDialogError = "";
        File file = new File(ctx.getApplicationContext()
                .getDir("keystore", Context.MODE_PRIVATE), "file");
        if (!file.isFile()) return 0;
        java.io.RandomAccessFile raf = null;
        java.nio.channels.FileLock lock = null;
        try {
            raf = new java.io.RandomAccessFile(file, "rw");
            lock = raf.getChannel().lock();
            long len = raf.length();
            if (len <= 0 || len > 1024 * 1024) return 0;
            byte[] raw = new byte[(int) len];
            raf.readFully(raw);
            String text = new String(raw, "UTF-8");
            StringBuilder kept = new StringBuilder(text.length());
            int removed = 0;
            int start = 0;
            while (start < text.length()) {
                int nl = text.indexOf('\n', start);
                int end = nl < 0 ? text.length() : nl + 1;
                String line = text.substring(start, end);
                if (DataWipe.keystoreLineMatches(line, normalizedHosts)) {
                    removed++;
                } else {
                    kept.append(line);
                }
                start = end;
            }
            if (removed == 0) return 0;
            byte[] out = kept.toString().getBytes("UTF-8");
            raf.seek(0);
            raf.write(out);
            raf.setLength(out.length);
            raf.getChannel().force(true);
            return removed;
        } catch (Exception e) {
            NexLog.survived("forget libVLC keystore credential", e);
            return 0;
        } finally {
            try { if (lock != null) lock.release(); } catch (Exception ignored) {}
            try { if (raf != null) raf.close(); } catch (Exception ignored) {}
        }
    }

    private static String lastSegment(String uri) {
        try {
            String s = uri;
            while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
            int slash = s.lastIndexOf('/');
            String seg = slash >= 0 ? s.substring(slash + 1) : s;
            return Uri.decode(seg);
        } catch (Exception e) {
            return uri;
        }
    }

    private static String hostOf(String uri) {
        try {
            String rest = uri.substring("smb://".length());
            // Only an '@' BEFORE the first '/' is userinfo.
            int slash0 = rest.indexOf('/');
            int at = rest.indexOf('@');
            if (at >= 0 && (slash0 < 0 || at < slash0)) rest = rest.substring(at + 1);
            int slash = rest.indexOf('/');
            return slash >= 0 ? rest.substring(0, slash) : rest;
        } catch (Exception e) {
            return uri;
        }
    }

    private static String friendly(Exception e) {
        String m = e.getMessage();
        if (m == null) m = e.toString();
        String low = m.toLowerCase();
        if (low.contains("denied") || low.contains("logon") || low.contains("auth") || low.contains("STATUS_LOGON_FAILURE") || low.contains("access denied")) {
            return "Access denied — check the username and password for this server.";
        }
        if (low.contains("refused") || low.contains("timed out") || low.contains("timeout") || low.contains("unreachable") || low.contains("no route")) {
            return "Could not reach the server — check it is on and on the same Wi-Fi.";
        }
        return m.length() > 120 ? m.substring(0, 120) : m;
    }
}
