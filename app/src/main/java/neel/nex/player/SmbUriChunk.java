package neel.nex.player;

import android.util.Log;

import java.util.Properties;

import jcifs.CIFSContext;
import jcifs.config.PropertyConfiguration;
import jcifs.context.BaseContext;
import jcifs.context.SingletonContext;
import jcifs.smb.NtlmPasswordAuthenticator;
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
abstract class SmbUriChunk extends SmbFilesChunk {
    protected SmbUriChunk(boolean preferSmb1, String signingMode,
                      android.content.Context appCtx) {
        super(preferSmb1, signingMode, appCtx);
    }
    public static String decodeSmbPath(String smbUri) {
        if (smbUri == null || !smbUri.startsWith("smb://")) return smbUri;
        int slash = smbUri.indexOf('/', "smb://".length());
        if (slash < 0) return smbUri; // no path at all (server root)
        String head = smbUri.substring(0, slash + 1); // "smb://host/"
        String path = smbUri.substring(slash + 1);
        if (path.indexOf('%') < 0) return smbUri; // fast path: nothing to do
        try {
            byte[] bytes = path.getBytes("UTF-8");
            java.io.ByteArrayOutputStream out =
                    new java.io.ByteArrayOutputStream(bytes.length);
            for (int i = 0; i < bytes.length; i++) {
                int b = bytes[i] & 0xff;
                if (b == '%' && i + 2 < bytes.length) {
                    int hi = Character.digit((char) bytes[i + 1], 16);
                    int lo = Character.digit((char) bytes[i + 2], 16);
                    int v = (hi << 4) | lo;
                    // v3.4: an encoded '/' or '\' stays encoded — SMB
                    // names can never contain either, so decoding one
                    // could only invent a path separator that is not
                    // in the real path.
                    if (hi >= 0 && lo >= 0 && v != '/' && v != '\\') {
                        out.write(v);
                        i += 2;
                        continue;
                    }
                }
                out.write(b);
            }
            return head + new String(out.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return smbUri;
        }
    }

    /** v2.5.7 — one private JCIFS context for ONE parallel-copy
     *  worker (see FileCopier.tryParallelTransfer): the fix for the
     *  sustained ~10 MB/s ceiling.
     *
     *  WHY: jcifs-ng's transport pool hands EVERY caller on one
     *  CIFSContext the SAME SmbTransport for the same server
     *  (SmbTransportPoolImpl.getSmbTransport returns the existing
     *  connection unless nonPooled). So the 2.5.3 parallel engine's
     *  8 workers — all on the shared SingletonContext — funnelled
     *  through ONE TCP connection and ONE credit pool.
     *  SmbTransportImpl.sendrecv acquires SMB2 credits before
     *  sending; it asks the server for 512 (desiredCredits) but the
     *  server grants what it grants, and a small router SMB server
     *  grants very few (often 1). Each 64 KB of payload costs 1
     *  credit, and one request can never exceed 64 KB
     *  (maximumBufferSize = 0x10000, hardcoded in
     *  BaseConfiguration, no property raises it — the 2.5.1 lesson).
     *  So aggregate throughput was (granted credits) x 64 KB / RTT:
     *  ~1 credit x 64 KB / ~6.5 ms = ~10 MB/s sustained, exactly
     *  Neel's 9-12.5 MB/s, with 20 MB/s only as a transient peak
     *  when a couple more credits were briefly available. The 2.5.3
     *  comment's claim that parallel workers reach 40+ MB/s was
     *  wrong for exactly this reason: workers are not requests in
     *  flight when they all share one credit pool.
     *
     *  One context per worker = one transport pool per worker = one
     *  TCP connection, session and credit pool per worker, so 8
     *  workers genuinely put 8 requests in flight. The router and
     *  its USB disk demonstrably sustain 39 MB/s (other apps), so
     *  the ceiling was the single connection, not the hardware.
     *
     *  Built from the SAME SmbClient.defaultProperties() as the shared
     *  context — same minVersion for this client's "Prefer SMB 1"
     *  setting, same no-signing, same timeouts — so a worker never
     *  negotiates a different dialect than the browser (signing
     *  follows the copy decision for the mode — see SmbSigning).
     *  Same three
     *  attempts as buildContextInBackground
     *  (full properties, minimal properties, SingletonContext) —
     *  except the SingletonContext fallback is useless here (it
     *  would share the pool again), so it is skipped and null is
     *  returned instead: the caller falls that worker back to the
     *  shared context, never fails the whole copy. Must be called
     *  OFF the UI thread (context construction does a network
     *  lookup when laddr is unset) — the copy workers are
     *  background threads. The caller MUST close the context with
     *  closeWorkerContext() when the transfer ends (it holds an
     *  open TCP connection and session). Instance method since
     *  v3.4 (was static): the worker must use THIS client's
     *  preferSmb1 flag, not a fresh default. */
    public CIFSContext newWorkerContext() {
        // Copy workers follow the CURRENT mode (re-read from
        // Prefs): a mode change applies to the next copy even
        // when this client predates it. Copy signing, not browse
        // signing — Smart Signing copies unsigned.
        boolean signing = SmbSigning.copySigned(refreshSigningMode());
        CIFSContext c = null;
        try {
            c = new BaseContext(new PropertyConfiguration(
                    SmbClient.defaultProperties(preferSmb1, signing)));
        } catch (Throwable th) {
            Log.e(TAG, "Worker context start failed (full properties): " + th);
        }
        if (c == null) {
            try {
                c = new BaseContext(new PropertyConfiguration(
                        SmbClient.minimalProperties(preferSmb1, signing)));
            } catch (Throwable th) {
                Log.e(TAG, "Worker context start failed (minimal properties): " + th);
            }
        }
        if (c != null) {
            try {
                if (c.getUrlHandler() == null) {
                    Log.e(TAG, "Worker context unusable: getUrlHandler() returned null");
                    c = null;
                }
            } catch (Throwable th) {
                Log.e(TAG, "Worker context unusable: " + th);
                c = null;
            }
        }
        return c;
    }

    /** Open an SmbFile on a worker context (same decode + same
     *  credential rule as openFile: credentials via the context,
     *  never from the URL). Null ctx means "use the shared
     *  context" — the per-worker fallback. */
    public SmbFile openFileInContext(String smbUri, String user, String pass,
                                     CIFSContext workerCtx) throws Exception {
        CIFSContext ctx = workerCtx;
        if (ctx == null) return openFile(smbUri, user, pass);
        if (user != null && !user.isEmpty()) {
            ctx = ctx.withCredentials(new NtlmPasswordAuthenticator(
                    "", user, pass == null ? "" : pass));
        }
        return new SmbFile(decodeSmbPath(stripCredentials(smbUri)), ctx);
    }

    /** Release a worker context from newWorkerContext() (closes its
     *  transport pool — the TCP connection and session). Best
     *  effort, never throws. Null-safe. */
    public static void closeWorkerContext(CIFSContext workerCtx) {
        if (workerCtx == null) return;
        try { workerCtx.close(); } catch (Exception ignored) {}
    }

    protected static String ensureTrailingSlash(String u) {
        return u.endsWith("/") ? u : u + "/";
    }

    /** Strip any userinfo (user:pass@) already embedded in an smb:// URI.
     *  Only an '@' before the first '/' is userinfo — an '@' later in
     *  the path is part of a filename. */
    public static String stripCredentials(String smbUri) {
        if (smbUri == null || !smbUri.startsWith("smb://")) return smbUri;
        String rest = smbUri.substring("smb://".length());
        int at = userinfoAt(rest);
        return at >= 0 ? "smb://" + rest.substring(at + 1) : smbUri;
    }

    /** Build a playable smb:// URI.
     *
     * v9 AUTH — VLC's method, corrected: credentials ARE embedded in
     * the URL as userinfo, RFC 3986 percent-encoded (see
     * encodeUserinfo), AND passed as --smb-user/--smb-pwd options.
     * VLC's own access modules parse credentials from the URL
     * userinfo via vlc_UrlParse, which percent-decodes — and VLC
     * stores network servers as URIs WITH userinfo
     * (NetworkServerDialog.kt in the cloned vlc-android source).
     * The v5 claim that "libsmb2 doesn't percent-decode URL userinfo"
     * was WRONG — it was confounded by a mistyped password. The
     * router password contains ':' (encoded %3A), '%' (%25) and ')'
     * (%29); with proper encoding the password reaches the server
     * exactly as typed. Any userinfo already present is stripped
     * first, so this can never double-embed. The password is never
     * trimmed, split or altered — only percent-encoded.
     *
     * 5.2.1: a username containing '@' (a Microsoft account email,
     * user@domain on a NAS) is NOT embedded. libsmb2 splits the
     * decoded userinfo at the first '@' and takes the rest as the
     * server ("Invalid address ... Can not resolv"), so such logins
     * could never play. With no userinfo in the URI, VLC's credential
     * lookup falls back to --smb-user/--smb-pwd, which the players
     * always pass (and VlcSmb.parseTracks answers the login dialog).
     * Every other username keeps the v9 embedding unchanged. */
    public static String playUri(String smbUri, String user, String pass) {
        if (smbUri == null) return smbUri;
        String clean = stripCredentials(smbUri);
        if (user == null || user.isEmpty()) return clean;
        if (user.indexOf('@') >= 0) return clean;
        if (!clean.startsWith("smb://")) return clean;
        return "smb://" + encodeUserinfo(user) + ":" + encodeUserinfo(pass == null ? "" : pass)
                + "@" + clean.substring("smb://".length());
    }



    /** Extract "host" from smb://host/share/... (also strips user:pass@ if present). */
    public static String hostOf(String smbUri) {
        try {
            String rest = smbUri.substring("smb://".length());
            int at = userinfoAt(rest);
            if (at >= 0) rest = rest.substring(at + 1);
            int slash = rest.indexOf('/');
            return slash >= 0 ? rest.substring(0, slash) : rest;
        } catch (Exception e) { return ""; }
    }
}
