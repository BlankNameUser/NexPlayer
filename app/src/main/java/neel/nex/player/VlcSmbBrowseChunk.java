package neel.nex.player;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import org.videolan.libvlc.Dialog;
import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaList;
import org.videolan.libvlc.interfaces.IMedia;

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
/** Chunk of VlcSmb — split for size only; behavior identical to the
 *  original single file. See VlcSmb for the assembled class. */
abstract class VlcSmbBrowseChunk extends VlcSmbStateChunk {
    protected static final Dialog.Callbacks CALLBACKS = new Dialog.Callbacks() {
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

    protected static boolean isServerRoot(String uri) {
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
        // 5.3: a computer name becomes its IP for libVLC; the items
        // get the name back below. The login dialog sees the IP.
        final String askedUri = uri;
        uri = SmbHostResolver.ensureForVlc(uri);
        pendingHost = DataWipe.normalizeHost(uri);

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
                            String itemUri = SmbHostResolver.fromVlc(
                                    SmbClient.stripCredentials(u.toString()), askedUri);
                            int type = m.getType();
                            boolean isDir = type == IMedia.Type.Directory;
                            String name = m.getMeta(IMedia.Meta.Title);
                            if (name == null || name.isEmpty()) name = VlcSmb.lastSegment(itemUri);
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
                lastError = "Could not start browsing " + VlcSmb.hostOf(uri);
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
                lastError = "No answer from " + VlcSmb.hostOf(uri)
                        + " — check the server is on and on the same Wi-Fi.";
                return null;
            }
            return new ArrayList<>(collected);
        } catch (Exception e) {
            lastError = VlcSmb.friendly(e);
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
}
