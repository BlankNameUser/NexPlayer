package neel.nex.player;

import android.util.Log;

import java.net.InetAddress;
import java.util.Set;
import java.util.concurrent.CountDownLatch;

import jcifs.CIFSContext;
import jcifs.context.SingletonContext;
import jcifs.smb.SmbFile;

/**
 * SMB browsing: libVLC (VlcSmb) ONLY — v14 mirrors VLC Android's own
 * browsing path (MediaBrowser: ParseNetwork | DoInteract, sub-items
 * via MediaList events, credentials via the native login dialog).
 * The multi-engine chain of v1–v13 (JCIFS browsing, url+opts domain
 * loops, parallel probes, whole-chain deadlines) is DELETED: every
 * attempt in it returned "empty share list" because the parse
 * never used DoInteract, so the native login dialog was never
 * raised and the directory was never enumerated. JCIFS remains
 * ONLY for discovery (scan / NetBIOS names) and for opening single
 * files for thumbnails (openFile) — never for listing shares or
 * folders. Discovery (scanServers / scanServersQuick) is unchanged.
 *
 * v1 root causes (diagnosed from the code, 2026-12-06):
 *  1. Scan used ONLY NetBIOS browsing (SmbFile("smb://").listFiles()).
 *     Modern routers / Android networks do not answer NetBIOS browse
 *     requests, so the scan always returned empty even though the home router
 *     and a Windows PC are on the LAN. v2 scans the Wi-Fi subnet for port 445
 *     instead, plus mDNS (_smb._tcp) and NetBIOS as supplements, and
 *     always probes the known router the router's address first.
 *  2. Opening a server (smb://host/ with no share) called listFiles()
 *     on the server root. Its entries are SHARES (type TYPE_SHARE):
 *     isDirectory() is false for a share and length() throws, so the
 *     per-item catch silently skipped EVERY share and the folder showed
 *     "Nothing here yet". v2 treats shares as directories, never calls
 *     length() on them, and never silently drops an entry.
 *  3. Share listing in setup was tried with EMPTY credentials even
 *     though the router needs a fixed user/pass, and every failure was
 *     swallowed (empty list, no error). v2 asks for credentials first
 *     when none are saved, tries saved credentials, and records a
 *     human-readable lastError() instead of failing silently.
 */
/** Chunk of SmbClient — split for size only; behavior identical to the
 *  original single file. See SmbClient for the assembled class. */
abstract class SmbStateChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract String resolveNameToIp(String name);
    protected SmbStateChunk(boolean preferSmb1, String signingMode,
                              android.content.Context appCtx) {
        this.preferSmb1 = preferSmb1;
        this.signingMode = SmbSigning.normalize(signingMode);
        this.appCtx = appCtx;
    }

    /** One SMB server found on the LAN. Connect by address (IP), not name. */
    public static class SmbServer {
        public final String name;    // NetBIOS / mDNS name, may equal address
        public final String address; // IP (or name if no IP is known)
        public SmbServer(String name, String address) {
            // A server-supplied name is display/cache data only:
            // strip path separators, cache delimiters and bidi
            // controls so it can never become a path segment or
            // break the "name|address" cache format.
            this.address = sanitizeServerField(address);
            String n = sanitizeServerField(name);
            this.name = n.isEmpty() ? this.address : n;
        }
        private static String sanitizeServerField(String s) {
            if (s == null) return "";
            return SecUtil.sanitizeDisplay(s)
                    .replace('/', ' ').replace('\\', ' ')
                    .replace('|', ' ').trim();
        }
        public String display() {
            return !name.equals(address) ? name + " (" + address + ")" : address;
        }
    }

    protected static final String TAG = "SmbClient";

    /** v1.7: the JCIFS context is built on a BACKGROUND thread (see
     *  the constructor) — it must never be final-and-built-here,
     *  because construction performs a network lookup
     *  (InetAddress.getLocalHost()) that Android refuses on the UI
     *  thread with NetworkOnMainThreadException. Volatile: the
     *  builder thread publishes it, every other thread reads it. */
    protected volatile CIFSContext baseCtx;
    /** v1.7: counted down when the background construction finished
     *  (success or failure) — callers wait on this, bounded, and
     *  never on the UI thread. */
    protected final CountDownLatch contextReady = new CountDownLatch(1);
    /** v1.7: how long a background caller waits for the context to
     *  finish starting (10 s). Construction itself is fast once it
     *  is off the main thread — a local lookup, no server round
     *  trip — so a caller that waited the full 10 s is looking at
     *  a genuinely stuck start, not a slow network. */
    protected static final long CONTEXT_WAIT_MS = 10_000;

    /** v1.6: the exact exception that stopped the JCIFS context from
     *  starting, if it never started. The v1.5 diagnostics video
     *  proved the root cause of the APK-install failure: EVERY JCIFS
     *  call NPE'd on `CIFSContext.getUrlHandler()` because this
     *  context was null — the old constructor swallowed the
     *  construction exception with `catch (Exception e) { c = null; }`
     *  and nothing ever said why. That swallow is gone: the failure
     *  is stored here, Log.e'd at construction time, and shown in
     *  the APK diagnostics as "JCIFS context failed to start: ...".
     *  Empty when the context started fine. Never a password. */
    protected volatile String contextStartError = "";
    /** v1.6: which construction attempt produced the live context:
     *  "full properties", "minimal properties", or
     *  "SingletonContext default". "none" when it never started. */
    protected volatile String contextStartSource = "none";
    public String contextStartError() { return contextStartError; }
    public boolean jcifsStarted() { return baseCtx != null; }
    /** v1.7: one line per construction attempt ("full properties:
     *  android.os.NetworkOnMainThreadException") — the SHORT form
     *  for the on-screen diagnostics. The full exception text
     *  (frames + cause) stays in contextStartError for the
     *  Downloads diagnostics file. */
    protected volatile String contextStartSummary = "";
    /** v1.7: is the background construction still running? */
    public boolean contextStarting() { return contextReady.getCount() > 0; }
    /** v1.7: the one JCIFS-context line for the diagnostics:
     *  started (which attempt) / still starting / failed (short
     *  per-attempt summaries). Short by design — the dialog must
     *  fit a TV screen; the full text lives in the file. */
    public String contextStateLine() {
        if (baseCtx != null) return "JCIFS context: started (" + contextStartSource + ")";
        if (contextStarting()) return "JCIFS context: still starting…";
        return "JCIFS context failed to start: " + contextStartSummary;
    }

    /** v1.6: "Class: message" + first stack frames + cause, for an
     *  exception that must be shown on the TV, not swallowed. */
    protected static String describeThrowable(Throwable t) {
        String m = t.getMessage();
        StringBuilder b = new StringBuilder();
        b.append(t.getClass().getName()).append(m == null ? "" : ": " + m);
        StackTraceElement[] st = t.getStackTrace();
        if (st != null) {
            int n = Math.min(st.length, 4);
            for (int i = 0; i < n; i++) b.append("\n    at ").append(st[i].toString());
        }
        Throwable cause = t.getCause();
        if (cause != null && cause != t) {
            String cm = cause.getMessage();
            b.append("\n  caused by: ").append(cause.getClass().getName())
                    .append(cm == null ? "" : ": " + cm);
        }
        return b.toString();
    }

    /** v1.5: last .apk merge (JCIFS folder listing) outcome, for the
     *  on-screen APK diagnostics. lastApkMergeError is "" when the
     *  last merge worked; lastApkMergeInfo describes the success. */
    public String lastApkMergeError = "";
    public String lastApkMergeInfo = "";

    /** v1.5: the JCIFS config in effect, for the on-screen APK
     *  diagnostics — must match the properties set in the
     *  constructor below. Takes the "Prefer SMB 1" flag because
     *  the floor (SMB202 vs SMB1) and the SMB signing mode shape it. */
    public static String jcifsConfigSummary(boolean preferSmb1, String signingMode) {
        String mode = SmbSigning.normalize(signingMode);
        boolean browse = SmbSigning.jcifsSigned(mode);
        boolean copy = SmbSigning.copySigned(mode);
        return "min " + (preferSmb1 ? "SMB1" : "SMB202") + ", max SMB311, responseTimeout 3000ms, "
                + "soTimeout 3000ms, signing mode " + mode + " (" + SmbSigning.label(mode) + "), "
                + "signingPreferred " + browse + ", ipcSigningEnforced " + browse + ", "
                + "copy signing " + copy + ", useExtendedSecurity true, "
                + "disablePlainTextPasswords true, laddr = device LAN IP, "
                + "context built on a background thread";
    }

    /** v1.5: resolve a NetBIOS/DNS host name to an IP via the JCIFS
     *  name service. Returns the host itself when it already is an
     *  IP address, null when it cannot be resolved. */
    public String resolveHostToIp(String host) {
        if (host == null || host.isEmpty()) return null;
        if (host.matches("\\d+\\.\\d+\\.\\d+\\.\\d+")) return host;
        return resolveNameToIp(host);
    }
    protected volatile String lastError = "";
    /** Engine of the last successful listing: "smb1" (libdsm) or "smb2"
     *  (libsmb2), decided by the Prefer SMB 1 setting — v14 has only
     *  one engine, so there is no "jcifs" any more (see lastGuest()
     *  for whether it was anonymous). */
    protected volatile String lastEngine = "";
    /** True if the last successful listing was anonymous/guest. */
    protected volatile boolean lastGuest = false;
    /** Per-attempt diagnostics for the last listShares/listFiles call,
     *  e.g. "creds: OK (1 shares)". Shown to the user as "Why did it
     *  fail?" detail (Details button). */
    protected volatile String lastDiagnostics = "";
    /** SMB domain of the last successful listing — always "" in v14:
     *  VLC passes no --smb-domain; the native dialog handles the
     *  realm (libdsm defaults it to the server's NetBIOS name). Kept
     *  so BrowserActivity's EXTRA_SMB_DOMAIN handoff still compiles;
     *  PlayerActivity only adds --smb-domain when it is non-empty. */
    protected volatile String lastDomain = "";
    /** Prefer SMB1 (libdsm, --smb-force-v1), like stock VLC. Default
     *  false since v3.4 (SMB2/3 default); true is the escape hatch
     *  for SMB1-only servers. Also decides the JCIFS minVersion
     *  (SMB202 when false, SMB1 when true). */
    protected final boolean preferSmb1;
    /** SMB signing mode this client was built with (SmbSigning).
     *  Volatile: copy workers refresh it from Prefs so a mode
     *  change applies to the next copy even from a browser that
     *  was opened before the change. */
    protected volatile String signingMode;
    /** Application context for re-reading Prefs, or null for the
     *  no-arg client (which then keeps its construction mode). */
    protected final android.content.Context appCtx;
    public String signingMode() { return signingMode; }
    /** Re-read the signing mode from Prefs (next-connection
     *  semantics for copy workers). No-op without a Context. */
    public String refreshSigningMode() {
        if (appCtx != null) {
            try { signingMode = new Prefs(appCtx).smbSigningMode(); }
            catch (Exception ignored) {}
        }
        return signingMode;
    }

    /** Live progress for SMB browsing. Posted from the
     *  background thread — activities must hop to the UI thread. */
    public interface ProgressListener { void onProgress(String step); }
    protected volatile ProgressListener progressListener;
    public void setProgressListener(ProgressListener l) { progressListener = l; }
    protected void progress(String step) {
        ProgressListener l = progressListener;
        if (l != null) { try { l.onProgress(step); } catch (Exception ignored) {} }
    }
    /** v11: true when the last browse actually got an answer from the
     *  server (an item arrived, the parse completed, a dialog was
     *  shown, or a native error was raised). Decides reachability. */
    protected volatile boolean lastReachable = false;
    /** v11: true when the last failure means "credentials were never
     *  tried / the server answered but listed nothing" — the UI must
     *  offer the sign-in dialog instead of dead-ending. */
    protected volatile boolean lastNeedsCredentials = false;
    public boolean lastNeedsCredentials() { return lastNeedsCredentials; }
    /** v13: true when any attempt in the last operation hit a NATIVE
     *  error proving the credentials were rejected (logon failure /
     *  wrong password / no such user / access denied from the native
     *  layer). ONLY this may delete a saved login — a folder that
     *  merely failed to list ("share not found", "empty", timeout)
     *  must never wipe saved credentials. */
    protected volatile boolean lastProvenAuthFailure = false;
    public boolean lastProvenAuthFailure() { return lastProvenAuthFailure; }
    /** v2.5.6: true when the last share listing failed because the
     *  server answered but enumerated no shares AND no share name is
     *  saved for it — the UI must offer a share-name field instead
     *  of dead-ending. Set only by the direct-share step below. */
    protected volatile boolean lastNeedsShareName = false;
    public boolean lastNeedsShareName() { return lastNeedsShareName; }
    /** v14: NO per-attempt timeouts, NO whole-chain deadlines.
     *  VLC waits indefinitely on a browse (parseAsync timeout 0)
     *  and ends it on the EndReached event; the only bound is
     *  VlcSmb.BROWSE_WATCHDOG_MS (30 s) for a parse that truly
     *  never ends. The v13 deadlines STARVED the direct-share
     *  probe ("probe skipped (time limit reached)") — the one
     *  path that mattered never ran. Deleted, not raised. */

    public String lastError() { return lastError; }
    public String lastEngine() { return lastEngine; }
    public boolean lastGuest() { return lastGuest; }
    public String lastDiagnostics() { return lastDiagnostics; }
    public String lastDomain() { return lastDomain; }
}
