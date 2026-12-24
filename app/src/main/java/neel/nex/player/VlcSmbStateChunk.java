package neel.nex.player;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.videolan.libvlc.Dialog;
import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaList;

import java.io.File;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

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
 *  3. ONE INSTANCE, VlcSmbBrowseChunk.CALLBACKS ONCE. VLC keeps ONE LibVLC instance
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
abstract class VlcSmbStateChunk {
    protected static volatile String lastError = "";
    /** Last native error text (Dialog.ErrorMessage) from the most
     *  recent browse() call, "" when the native layer reported
     *  nothing. This is the only working native error channel. */
    protected static volatile String lastNativeDiagnosis = "";
    /** True when the most recent browse() actually got an answer from
     *  the server (an item arrived, the parse completed, a dialog was
     *  shown, or a native error was raised) — the reachability
     *  evidence SmbClient uses for its final error. */
    protected static volatile boolean lastReachedServer = false;
    /** True when the native layer raised its own login dialog during
     *  the most recent browse() attempt. */
    protected static volatile boolean lastDialogShown = false;
    /** Error text the native layer surfaced through a Dialog.ErrorMessage. */
    protected static volatile String lastDialogError = "";

    public static String lastError() { return lastError; }
    public static String lastNativeDiagnosis() { return lastNativeDiagnosis; }
    public static boolean lastReachedServer() { return lastReachedServer; }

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
    protected static final int PARSED_GRACE_MS = 1500;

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

    protected static LibVLC browseLib = null;
    protected static String browseLibKey = null;

    /** 5.4.13 cast-load exclusivity (CastLibVlcGate): while
     *  a cast load is starting, lib() refuses to create the
     *  browse instance, so no second LibVLC overlaps the
     *  sout start. In-flight browses already holding the
     *  instance are unaffected (release waits for them). */
    protected static volatile boolean castExclusive = false;

    /** Release the static browse instance for Cast,
     *  sequenced against every user of it: browse() holds
     *  VlcSmbBrowseChunk's lock, parseTracks() holds
     *  VlcSmb's, lib() holds this class's. Acquiring them
     *  in that nesting order (VlcSmb -> browse -> state)
     *  cannot deadlock: a holder of an inner lock never
     *  waits on an outer one. Blocks until any in-flight
     *  browse/parse finishes — call off the main thread.
     *  The next browse recreates the instance; the SMB
     *  login survives in the keystore file. */
    public static void releaseBrowseLibForCast(boolean exclusive) {
        // 5.4.14: shared instance is never released for cast.
    }

    public static void clearCastExclusive() {
        castExclusive = false;
    }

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
    protected static ArrayList<String> buildBrowseOptions(Context ctx) {
        ArrayList<String> options = new ArrayList<>();
        options.add("--network-caching=" + browseCachingMs(ctx));
        options.add("--no-video-title-show");
        options.add("--avcodec-hw=any");
        options.add("--aout=audiotrack");
        try {
            if (new Prefs(ctx).verboseLogs()) options.add("-v");
        } catch (Exception ignored) {}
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
    protected static ArrayList<String> buildMinimalBrowseOptions(Context ctx) {
        ArrayList<String> options = new ArrayList<>();
        options.add("--network-caching=3000");
        options.add("--no-video-title-show");
        options.add("--avcodec-hw=any");
        options.add("--aout=audiotrack");
        if (forceV1(ctx)) options.add("--smb-force-v1");
        return options;
    }

    /** Message from the last failed LibVLC creation (full set, then minimal). */
    protected static volatile String lastCreateError = null;

    /** One LibVLC creation attempt; null on failure (message saved). */
    protected static LibVLC tryCreateLib(Context ctx, ArrayList<String> options) {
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
    protected static void setCallbacksOnMain(final LibVLC lib) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            try { Dialog.setCallbacks(lib, VlcSmbBrowseChunk.CALLBACKS); } catch (Exception ignored) {}
            return;
        }
        final CountDownLatch latch = new CountDownLatch(1);
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override public void run() {
                try { Dialog.setCallbacks(lib, VlcSmbBrowseChunk.CALLBACKS); } catch (Exception ignored) {}
                latch.countDown();
            }
        });
        try { latch.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
    }

    protected static synchronized LibVLC lib(Context ctx) {
        // 5.4.14: shared VLC-model instance (browse/DLNA/cast).
        try {
            LibVLC shared = SharedLibVlc.get(ctx);
            if (browseLib != shared) {
                browseLib = shared;
                browseLibKey = "shared";
                setCallbacksOnMain(shared);
            }
            return shared;
        } catch (Exception e) {
            lastError = "VLC engine failed to start: " + e.getMessage();
            return null;
        }
        // Legacy per-key instance below is unreachable; kept
        // only until the next cleanup pass.
        /* if (castExclusive) {
            // Cast load window: no overlapping instance.
            // Callers fail gracefully (browse/parse null).
            lastError = "Casting is starting";
            return null;
        }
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
        return browseLib; */
    }

    // -------------------------------------------- native login dialog
    //
    // The credentials for the browse currently running. Set by
    // browse() before parsing; read by the dialog callback (which
    // runs on the main thread, like VLC's own VlcLoginDialog OK
    // button). browse() is synchronized, so one browse runs at a
    // time and these are never shared between browses.
    protected static volatile String pendingUser = "";
    protected static volatile String pendingPass = "";
    /** 4.5.0: normalised host the pending credentials belong to,
     *  so forgetting that host mid-browse can drop them (and only
     *  them) before the native dialog is answered. */
    protected static volatile String pendingHost = "";
    /** The native dialog has been answered once in this browse. The
     *  native modules re-raise the dialog after a denial (smb2.c /
     *  dsm access.c retry loop); answering the same credentials again
     *  would loop forever, so the second display is dismissed and
     *  the parse fails fast with a real auth error. */
    protected static volatile boolean dialogAnswered = false;

    /** The single dialog callback set, registered once on the browsing
     *  instance — VLC's DialogDelegate shape, with our sign-in dialog's
     *  credentials as the answer instead of a UI prompt. */
}
