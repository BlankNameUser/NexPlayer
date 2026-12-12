package neel.nex.player;

import android.content.Context;
import android.net.DhcpInfo;
import android.net.wifi.WifiManager;
import android.os.Looper;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.util.Log;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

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
public class SmbClient {

    /** One SMB server found on the LAN. Connect by address (IP), not name. */
    public static class SmbServer {
        public final String name;    // NetBIOS / mDNS name, may equal address
        public final String address; // IP (or name if no IP is known)
        public SmbServer(String name, String address) {
            this.name = (name == null || name.isEmpty()) ? address : name;
            this.address = address;
        }
        public String display() {
            return !name.equals(address) ? name + " (" + address + ")" : address;
        }
    }

    private static final String TAG = "SmbClient";

    /** v1.7: the JCIFS context is built on a BACKGROUND thread (see
     *  the constructor) — it must never be final-and-built-here,
     *  because construction performs a network lookup
     *  (InetAddress.getLocalHost()) that Android refuses on the UI
     *  thread with NetworkOnMainThreadException. Volatile: the
     *  builder thread publishes it, every other thread reads it. */
    private volatile CIFSContext baseCtx;
    /** v1.7: counted down when the background construction finished
     *  (success or failure) — callers wait on this, bounded, and
     *  never on the UI thread. */
    private final CountDownLatch contextReady = new CountDownLatch(1);
    /** v1.7: how long a background caller waits for the context to
     *  finish starting (10 s). Construction itself is fast once it
     *  is off the main thread — a local lookup, no server round
     *  trip — so a caller that waited the full 10 s is looking at
     *  a genuinely stuck start, not a slow network. */
    private static final long CONTEXT_WAIT_MS = 10_000;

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
    private volatile String contextStartError = "";
    /** v1.6: which construction attempt produced the live context:
     *  "full properties", "minimal properties", or
     *  "SingletonContext default". "none" when it never started. */
    private volatile String contextStartSource = "none";
    public String contextStartError() { return contextStartError; }
    public String contextStartSource() { return contextStartSource; }
    public boolean jcifsStarted() { return baseCtx != null; }
    /** v1.7: one line per construction attempt ("full properties:
     *  android.os.NetworkOnMainThreadException") — the SHORT form
     *  for the on-screen diagnostics. The full exception text
     *  (frames + cause) stays in contextStartError for the
     *  Downloads diagnostics file. */
    private volatile String contextStartSummary = "";
    public String contextStartSummary() { return contextStartSummary; }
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
    private static String describeThrowable(Throwable t) {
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
     *  the floor (SMB202 vs SMB1) depends on it; signing is off
     *  since v3.4. */
    public static String jcifsConfigSummary(boolean preferSmb1) {
        return "min " + (preferSmb1 ? "SMB1" : "SMB202") + ", max SMB311, responseTimeout 3000ms, "
                + "soTimeout 3000ms, signingPreferred false, "
                + "ipcSigningEnforced false, useExtendedSecurity true, "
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
    private volatile String lastError = "";
    /** Engine of the last successful listing: "smb1" (libdsm) or "smb2"
     *  (libsmb2), decided by the Prefer SMB 1 setting — v14 has only
     *  one engine, so there is no "jcifs" any more (see lastGuest()
     *  for whether it was anonymous). */
    private volatile String lastEngine = "";
    /** True if the last successful listing was anonymous/guest. */
    private volatile boolean lastGuest = false;
    /** Per-attempt diagnostics for the last listShares/listFiles call,
     *  e.g. "creds: OK (1 shares)". Shown to the user as "Why did it
     *  fail?" detail (Details button). */
    private volatile String lastDiagnostics = "";
    /** SMB domain of the last successful listing — always "" in v14:
     *  VLC passes no --smb-domain; the native dialog handles the
     *  realm (libdsm defaults it to the server's NetBIOS name). Kept
     *  so BrowserActivity's EXTRA_SMB_DOMAIN handoff still compiles;
     *  PlayerActivity only adds --smb-domain when it is non-empty. */
    private volatile String lastDomain = "";
    /** Prefer SMB1 (libdsm, --smb-force-v1), like stock VLC. Default
     *  false since v3.4 (SMB2/3 default); true is the escape hatch
     *  for SMB1-only servers. Also decides the JCIFS minVersion
     *  (SMB202 when false, SMB1 when true). */
    private final boolean preferSmb1;

    /** Live progress for SMB browsing. Posted from the
     *  background thread — activities must hop to the UI thread. */
    public interface ProgressListener { void onProgress(String step); }
    private volatile ProgressListener progressListener;
    public void setProgressListener(ProgressListener l) { progressListener = l; }
    private void progress(String step) {
        ProgressListener l = progressListener;
        if (l != null) { try { l.onProgress(step); } catch (Exception ignored) {} }
    }
    /** v11: true when the last browse actually got an answer from the
     *  server (an item arrived, the parse completed, a dialog was
     *  shown, or a native error was raised). Decides reachability. */
    private volatile boolean lastReachable = false;
    public boolean lastReachable() { return lastReachable; }
    /** v11: true when the last failure means "credentials were never
     *  tried / the server answered but listed nothing" — the UI must
     *  offer the sign-in dialog instead of dead-ending. */
    private volatile boolean lastNeedsCredentials = false;
    public boolean lastNeedsCredentials() { return lastNeedsCredentials; }
    /** v13: true when any attempt in the last operation hit a NATIVE
     *  error proving the credentials were rejected (logon failure /
     *  wrong password / no such user / access denied from the native
     *  layer). ONLY this may delete a saved login — a folder that
     *  merely failed to list ("share not found", "empty", timeout)
     *  must never wipe saved credentials. */
    private volatile boolean lastProvenAuthFailure = false;
    public boolean lastProvenAuthFailure() { return lastProvenAuthFailure; }
    /** v2.5.6: true when the last share listing failed because the
     *  server answered but enumerated no shares AND no share name is
     *  saved for it — the UI must offer a share-name field instead
     *  of dead-ending. Set only by the direct-share step below. */
    private volatile boolean lastNeedsShareName = false;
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

    public SmbClient() {
        this(true);
    }

    /** Prefer-SMB1 + caching come from Prefs when a Context is available. */
    public SmbClient(Context ctx) {
        this(readPreferSmb1(ctx));
    }

    private static boolean readPreferSmb1(Context ctx) {
        try { return new Prefs(ctx).preferSmb1(); } catch (Exception e) { return false; }
    }

    /** v2.5.7: THE property set every JCIFS context in this app is
     *  built from — the shared base context AND each parallel-copy
     *  worker context (see newWorkerContext). One method so the two
     *  can never drift apart: same versions, same signing, same
     *  timeouts, same 65535 buffers. Returns a fresh Properties
     *  each call (callers may add to it, never share it).
     *  preferSmb1 is the "Prefer SMB 1" setting: true keeps the
     *  old SMB1 floor (escape hatch for SMB1-only servers), false
     *  (the v3.4 default) raises the floor to SMB202 — the server
     *  still negotiates up to SMB3.11 either way. */
    private static Properties defaultProperties(boolean preferSmb1) {
        Properties p = new Properties();
        // v3.4: minVersion SMB202 by default (was SMB1 since v15).
        // The v15 floor was set because the home router was
        // believed to negotiate SMB1 only — nmap on 10 Dec 2026
        // proved it offers every dialect up to SMB 3.1.1, so the
        // SMB1 floor was never needed for it. SMB202 is the floor
        // unless the user explicitly turns "Prefer SMB 1" back on,
        // in which case minVersion is SMB1 again (old servers).
        // jcifs-ng 2.1.10 still ships the SMB1 transport
        // (jcifs/internal/smb1/), so SMB1 is a valid minVersion
        // here; the max stays SMB3.11, so a server that offers
        // SMB2/3 still negotiates up.
        p.setProperty("jcifs.smb.client.minVersion", preferSmb1 ? "SMB1" : "SMB202");
        p.setProperty("jcifs.smb.client.maxVersion", "SMB311");
        // v3.4: signing OFF (was signingPreferred true). Signing
        // costs CPU on the server for every 64 KB packet, and the
        // home router's Samba does not require it (server signing
        // = default/auto, not mandatory). Turning it off removes
        // several ms from every request's round-trip — part of
        // the speed gap to other apps (28 vs 39 MB/s upload).
        // Trade-off: no protection against tampering on the LAN;
        // acceptable at home. If a server ever requires signing,
        // the connection fails honestly and the user is told.
        p.setProperty("jcifs.smb.client.signingPreferred", "false");
        p.setProperty("jcifs.smb.client.ipcSigningEnforced", "false");
        p.setProperty("jcifs.smb.client.useExtendedSecurity", "true");
        // v3.4: NEVER send a password in plain text, even if a
        // server asks for it — a fake server on the Wi-Fi could ask
        // just to collect it. Real servers use NTLM.
        p.setProperty("jcifs.smb.client.disablePlainTextPasswords", "true");
        // v12: 5 s (was 10 s) — a LAN server that does not answer
        // negotiate in 5 s is not going to answer in 10 s either, and
        // every JCIFS domain retry multiplies the wait.
        p.setProperty("jcifs.smb.client.responseTimeout", "3000");
        p.setProperty("jcifs.smb.client.soTimeout", "3000");
        // v2.5.3: the v2.5.1 "uncap" is REVERTED — it broke copying.
        // v2.5.1 raised rcv/snd/transaction_buf_size to 262144 on
        // the theory that jcifs' 64 KB defaults capped throughput.
        // What actually happened, proven by Neel's screenshot
        // ("Request size 261632 exceeds allowable size 65536",
        // command=SMB2_WRITE): the negotiate step computes the
        // per-request size as min(transactionBufferSize - overhead,
        // min(sendBufferSize, serverMaxWriteSize)) — with the raised
        // values that came out as 261632 — but the transport enforces
        // a SEPARATE hard ceiling, maximumBufferSize = 0x10000
        // (65536), hardcoded in jcifs-ng's BaseConfiguration with NO
        // property to raise it (SmbTransportImpl.sendrecv throws
        // when a single message exceeds it). The two caps disagreed,
        // so EVERY SMB write failed. The defaults (65535) keep the
        // negotiated per-request size under that ceiling, as in v2.5.
        // Speed is recovered a different way: FileCopier now sends
        // several requests in flight at once (parallel chunked
        // transfer), which is how other SMB apps reach 40+ MB/s
        // against a 64 KB per-request limit. Never raise these
        // properties again without also checking maximumBufferSize.
        p.setProperty("jcifs.smb.client.rcv_buf_size", "65535");
        p.setProperty("jcifs.smb.client.snd_buf_size", "65535");
        p.setProperty("jcifs.smb.client.transaction_buf_size", "65535");
        // v1.7: `jcifs.netbios.laddr` (and `jcifs.smb.client.laddr`,
        // read by Config.getLocalHost) are set to this device's own
        // LAN IPv4 address, enumerated from NetworkInterface — a
        // local call, no DNS, no network I/O — so the getLocalHost()
        // lookup (which Android refuses on the main thread) is never
        // reached even if construction ever runs on another thread.
        // No IP is ever hardcoded.
        String lanIp = localLanIpv4();
        if (lanIp != null) {
            p.setProperty("jcifs.netbios.laddr", lanIp);
            p.setProperty("jcifs.smb.client.laddr", lanIp);
        }
        return p;
    }

    private SmbClient(boolean preferSmb1) {
        this.preferSmb1 = preferSmb1;
        final Properties props = defaultProperties(preferSmb1);
        // v1.7: construction runs on a BACKGROUND thread — this is
        // the fix for the failure the v1.6 diagnostics video proved.
        // The constructor itself must do NO network work and return
        // immediately: BrowserActivity / SmbSetupActivity /
        // ThumbnailLoader all build this client in a field
        // initializer, i.e. on the UI thread during activity
        // creation. JCIFS context construction performs a network
        // lookup — `InetAddress.getLocalHost()`, called from
        // NameServiceClientImpl.initCache() (invoked by
        // `new BaseContext(...)` via `new NameServiceClientImpl(this)`)
        // whenever `jcifs.netbios.laddr` is unset — and Android
        // throws NetworkOnMainThreadException for ANY network
        // operation on the main thread. That is why all three v1.6
        // attempts failed identically on the TV while the same code
        // constructs fine on a desktop JVM (no such rule there).
        // Attempts, in order:
        //   1. full property set (SMB202 min — or SMB1 min when the
        //      "Prefer SMB 1" toggle is on — timeouts, no signing);
        //   2. minimal/default properties;
        //   3. jcifs-ng's standard default context.
        // Throwable is caught deliberately: JCIFS is a best-effort
        // subsystem (thumbnails + APK download) and a failed context
        // must never crash the app — BrowserActivity builds this
        // client at field init with no try/catch. Every failure is
        // recorded (class + message + frames) and Log.e'd.
        // v1.6's retry logic is unchanged, only MOVED: it used to
        // run here, on the calling thread; now it runs in
        // buildContextInBackground, on a daemon worker thread.
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    buildContextInBackground(props);
                } finally {
                    contextReady.countDown();
                }
            }
        }, "jcifs-context");
        t.setDaemon(true);
        t.start();
    }

    /** v1.7: the v1.6 three-attempt construction, now running on the
     *  background worker thread started by the constructor. Never
     *  call this on the UI thread — it performs a network lookup
     *  (InetAddress.getLocalHost()) that Android refuses there. */
    private void buildContextInBackground(Properties p) {
        CIFSContext c = null;
        StringBuilder startErr = new StringBuilder();
        StringBuilder startSum = new StringBuilder();
        try {
            c = new BaseContext(new PropertyConfiguration(p));
            contextStartSource = "full properties";
        } catch (Throwable th) {
            startErr.append("full properties: ").append(describeThrowable(th));
            startSum.append("full properties: ").append(firstLine(describeThrowable(th)));
            Log.e(TAG, "JCIFS context start failed (full properties): " + describeThrowable(th));
        }
        if (c == null) {
            try {
                Properties minimal = new Properties();
                String lanIp = localLanIpv4();
                if (lanIp != null) {
                    minimal.setProperty("jcifs.netbios.laddr", lanIp);
                    minimal.setProperty("jcifs.smb.client.laddr", lanIp);
                }
                c = new BaseContext(new PropertyConfiguration(minimal));
                contextStartSource = "minimal properties";
            } catch (Throwable th) {
                if (startErr.length() > 0) startErr.append("\n");
                startErr.append("minimal properties: ").append(describeThrowable(th));
                if (startSum.length() > 0) startSum.append(" | ");
                startSum.append("minimal properties: ").append(firstLine(describeThrowable(th)));
                Log.e(TAG, "JCIFS context start failed (minimal properties): " + describeThrowable(th));
            }
        }
        if (c == null) {
            try {
                c = SingletonContext.getInstance();
                contextStartSource = "SingletonContext default";
            } catch (Throwable th) {
                if (startErr.length() > 0) startErr.append("\n");
                startErr.append("SingletonContext: ").append(describeThrowable(th));
                if (startSum.length() > 0) startSum.append(" | ");
                startSum.append("SingletonContext: ").append(firstLine(describeThrowable(th)));
                Log.e(TAG, "JCIFS context start failed (SingletonContext): " + describeThrowable(th));
            }
        }
        contextStartSummary = startSum.toString();
        if (c == null) {
            contextStartSource = "none";
            contextStartError = startErr.toString();
            Log.e(TAG, "JCIFS context could not be started at all: " + contextStartError);
        } else {
            // The context must be able to hand out a URL handler —
            // that is exactly what NPE'd on the TV when it was null.
            try {
                if (c.getUrlHandler() == null) {
                    throw new IllegalStateException("CIFSContext.getUrlHandler() returned null");
                }
            } catch (Throwable th) {
                contextStartError = "context started (" + contextStartSource
                        + ") but unusable: " + describeThrowable(th);
                contextStartSummary = "unusable (" + contextStartSource + "): "
                        + firstLine(describeThrowable(th));
                Log.e(TAG, "JCIFS context unusable: " + contextStartError);
                c = null;
                contextStartSource = "none";
            }
        }
        baseCtx = c;
    }

    /** v1.7: first line of a multi-line error description — the
     *  short form for the on-screen diagnostics. */
    private static String firstLine(String s) {
        if (s == null) return "";
        int nl = s.indexOf('\n');
        return nl < 0 ? s : s.substring(0, nl);
    }

    /** v1.7: this device's own LAN IPv4 address (e.g. 192.168.10.x),
     *  or null when none can be found. Enumerates NetworkInterface
     *  locally — no DNS lookup, no network I/O — so it is safe to
     *  call anywhere, including the UI thread. Used only to pin
     *  jcifs' local address (laddr) so its construction never needs
     *  InetAddress.getLocalHost(). Never hardcoded, never logged. */
    private static String localLanIpv4() {
        try {
            java.util.Enumeration<java.net.NetworkInterface> ifs =
                    java.net.NetworkInterface.getNetworkInterfaces();
            if (ifs == null) return null;
            while (ifs.hasMoreElements()) {
                java.net.NetworkInterface ni = ifs.nextElement();
                try {
                    if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
                } catch (Exception ignored) { continue; }
                java.util.Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a == null || a.isLoopbackAddress()) continue;
                    byte[] b = a.getAddress();
                    if (b != null && b.length == 4) return a.getHostAddress();
                }
            }
        } catch (Exception e) { NexLog.survived("read network interfaces", e); }
        return null;
    }

    /** v1.7: the live JCIFS context, waiting for the background
     *  construction to finish (bounded). Returns null when the
     *  context never started. NEVER waits on the UI thread — a
     *  main-thread caller gets whatever is ready right now (null
     *  while it is still starting), so this can never ANR the app.
     *  Every JCIFS use already runs on a background thread
     *  (browse / stat / download / scan / thumbnails), so the wait
     *  only ever happens there. */
    private CIFSContext awaitContext() {
        CIFSContext c = baseCtx;
        if (c != null) return c;
        if (Looper.myLooper() == Looper.getMainLooper()) return null;
        try {
            contextReady.await(CONTEXT_WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return baseCtx;
    }

    private CIFSContext ctxFor(String user, String pass) {
        return ctxForDomain("", user, pass);
    }

    private CIFSContext ctxForDomain(String domain, String user, String pass) {
        // v1.7: waits (bounded, off the UI thread) for the background
        // construction — a caller must never get a half-started null.
        CIFSContext base = awaitContext();
        if (base == null) return null;
        if (user != null && !user.isEmpty()) {
            return base.withCredentials(new NtlmPasswordAuthenticator(domain == null ? "" : domain, user, pass == null ? "" : pass));
        }
        return base;
    }

    /** A host name the server itself emits, or null. Only printable ASCII
     *  letters/digits/space/dash/underscore/dot are allowed — anything else
     *  (control bytes, 0xFF, replacement chars) means the bytes were
     *  mis-parsed and the name must be discarded, never shown. */
    public static String sanitizeHostName(String raw) {
        if (raw == null) return null;
        // Reject outright if ANY byte is non-printable ASCII: a real
        // NetBIOS name is pure printable ASCII + space padding. Stripping
        // bad bytes would "clean" a misaligned window into a fake name
        // (e.g. "OUP" + suffix bytes -> "OUPLAP"); reject it instead.
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c < 0x20 || c > 0x7e) return null;
        }
        String t = raw.trim();
        // Collapse internal whitespace, drop trailing/leading dots.
        t = t.replaceAll("\s+", " ").trim();
        if (t.length() < 2 || t.length() > 15) return null;
        if (!t.matches("[A-Za-z0-9][A-Za-z0-9 ._-]*")) return null;
        // Must contain at least one letter — a name of only digits/punct is not a hostname.
        if (!t.matches(".*[A-Za-z].*")) return null;
        return t;
    }

    // ------------------------------------------------- URI userinfo (v9)

    /** RFC 3986 percent-encode for URI userinfo — VLC's credential
     *  path. Encodes every byte except unreserved A-Za-z0-9-._~ — in
     *  particular ':' -> %3A, '%' -> %25, ')' -> %29, '@' -> %40,
     *  '/' -> %2F, '?' -> %3F, '#' -> %23, '+' -> %2B, ' ' -> %20.
     *  NEVER use java.net.URLEncoder here: it is form-encoding
     *  (space -> '+'), which is wrong for URIs. The value is never
     *  trimmed, split or altered — only percent-encoded, byte by byte
     *  over UTF-8. The FIRST ':' separating user from pass is added by
     *  playUri itself, so a ':' inside the password is %3A and can
     *  never be mistaken for the separator. */
    public static String encodeUserinfo(String s) {
        if (s == null) return "";
        try {
            byte[] bytes = s.getBytes("UTF-8");
            StringBuilder out = new StringBuilder(bytes.length);
            for (byte b : bytes) {
                int v = b & 0xff;
                boolean unreserved = (v >= 'A' && v <= 'Z') || (v >= 'a' && v <= 'z')
                        || (v >= '0' && v <= '9') || v == '-' || v == '.' || v == '_' || v == '~';
                if (unreserved) {
                    out.append((char) v);
                } else {
                    out.append('%');
                    out.append("0123456789ABCDEF".charAt((v >> 4) & 0xf));
                    out.append("0123456789ABCDEF".charAt(v & 0xf));
                }
            }
            return out.toString();
        } catch (Exception e) {
            return s;
        }
    }

    /** Percent-decode a URI userinfo component: ONLY %XX sequences
     *  are decoded. URLDecoder.decode is WRONG here — it turns '+'
     *  into a space, which would corrupt a password containing '+'. */
    public static String decodeUserinfo(String s) {
        if (s == null) return "";
        try {
            byte[] bytes = s.getBytes("UTF-8");
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(bytes.length);
            for (int i = 0; i < bytes.length; i++) {
                int b = bytes[i] & 0xff;
                if (b == '%' && i + 2 < bytes.length) {
                    int hi = Character.digit((char) bytes[i + 1], 16);
                    int lo = Character.digit((char) bytes[i + 2], 16);
                    if (hi >= 0 && lo >= 0) {
                        out.write((hi << 4) | lo);
                        i += 2;
                        continue;
                    }
                }
                out.write(b);
            }
            return new String(out.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    /** Index of the userinfo '@' in the part after "smb://", or -1.
     *  Only an '@' BEFORE the first '/' is userinfo — an '@' later in
     *  the path is part of a filename and must never be treated as a
     *  credential separator (the old lastIndexOf('@') did exactly
     *  that to filenames containing '@'). */
    private static int userinfoAt(String rest) {
        int slash = rest.indexOf('/');
        int at = rest.indexOf('@');
        if (at >= 0 && (slash < 0 || at < slash)) return at;
        return -1;
    }

    // ---------------------------------------------------------------- scan

    /** Discover SMB servers on the LAN (NetBIOS browse). May return empty on some networks. */
    public List<String> listServers() {
        List<String> out = new ArrayList<>();
        // v1.7: waits (bounded, off the UI thread) for the background
        // construction instead of returning empty while it starts.
        CIFSContext ctx = awaitContext();
        if (ctx == null) return out;
        try {
            SmbFile root = new SmbFile("smb://", ctx);
            SmbFile[] files = root.listFiles();
            if (files != null) {
                for (SmbFile f : files) {
                    String name = f.getName().replace("/", "");
                    if (!name.isEmpty()) out.add(name);
                }
            }
        } catch (Exception ignored) {
            // NetBIOS browsing is often blocked; manual entry still works.
        }
        return out;
    }

    /**
     * Real server discovery, the way stock VLC finds the home router/a Windows PC:
     *  - scan the phone's Wi-Fi subnet for port 445 (SMB), 48 threads;
     *  - the Wi-Fi gateway first (the gateway IS the router on any network);
     *  - mDNS _smb._tcp discovery as a supplement;
     *  - NetBIOS browse as a supplement (names only, resolved if possible).
     * Returns servers with a display name when one is known, else the IP.
     * v2.5.6: no fixed router address anywhere — the gateway comes from
     * this network's own DHCP info, and the sort is the shared
     * compareServers() (last-used first, then alphabetical).
     */
    public List<SmbServer> scanServers(Context ctx) {
        final Map<String, SmbServer> found = Collections.synchronizedMap(new HashMap<String, SmbServer>());
        String subnetBase = wifiSubnetBase(ctx);
        final List<String> candidates = new ArrayList<>();
        // The gateway first — it is the router on whatever network this is.
        String gateway = gatewayIp(ctx);
        if (gateway != null) candidates.add(gateway);
        if (subnetBase != null) {
            for (int i = 1; i <= 254; i++) {
                String ip = subnetBase + i;
                if (!candidates.contains(ip)) candidates.add(ip);
            }
        }

        // 1) Port-445 sweep.
        // v1.0 FINAL: 16 probe threads, was 48. Each thread holds a
        // socket + a full thread stack; 48 of them at once is pure
        // overhead on a 2 GB TV for a 300 ms probe. Worst case is
        // unchanged in practice: 254 hosts x 300 ms / 16 threads is
        // ~4.8 s, inside the 12 s awaitTermination below (a host that
        // refuses answers in milliseconds, not 300 ms). Same hosts
        // probed, same timeout, same result — only the thread count.
        ExecutorService pool = Executors.newFixedThreadPool(16);
        for (final String ip : candidates) {
            pool.execute(new Runnable() {
                @Override public void run() {
                    if (isSmbPortOpen(ip, 300)) {
                        found.put(ip, new SmbServer(resolveName(ip), ip));
                    }
                }
            });
        }
        pool.shutdown();
        try { pool.awaitTermination(12, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}

        // 2) mDNS _smb._tcp (runs in parallel, ~4 s).
        try { discoverMdns(ctx, found); } catch (Exception e) { NexLog.survived("mDNS discovery", e); }

        // 3) NetBIOS browse supplement (names only).
        for (String name : listServers()) {
            boolean known = false;
            for (SmbServer s : found.values()) {
                if (s.name.equalsIgnoreCase(name)) { known = true; break; }
            }
            if (!known) {
                String ip = resolveNameToIp(name);
                found.put(ip != null ? ip : name, new SmbServer(name, ip != null ? ip : name));
            }
        }

        List<SmbServer> out = new ArrayList<>(found.values());
        final String preferred = new Prefs(ctx).preferredServer();
        Collections.sort(out, new Comparator<SmbServer>() {
            @Override public int compare(SmbServer a, SmbServer b) {
                return compareServers(a, b, preferred);
            }
        });
        return out;
    }

    /** ONE shared server sort, used by scanServers(), cacheServers()
     *  and scanServersQuick() — v2.5.6: the three copies each pinned a
     *  hardcoded router address to the top. Now: the last-used server
     *  first (remembered from real use in Prefs), then alphabetical
     *  by name. No address is written in code anywhere. */
    private static int compareServers(SmbServer a, SmbServer b, String preferred) {
        if (preferred != null && !preferred.isEmpty()) {
            if (a.address.equals(preferred)) return -1;
            if (b.address.equals(preferred)) return 1;
        }
        return a.name.compareToIgnoreCase(b.name);
    }

    // ------------------------------------------- fast discovery (v10)
    //
    // The user's complaint about v9: "smb search is flawless [in VLC],
    // but this one scan's, and takes hell lotta time." He also asked
    // whether an SMB package is even in the app. YES — there are TWO
    // SMB stacks in the app (JCIFS-ng 2.1.10 + libVLC's built-in
    // libsmb2/libdsm); nothing is missing. The slowness is the scan
    // DESIGN: a full /24 port-445 sweep (254 hosts) + 4 s mDNS wait +
    // 800 ms settle + NetBIOS browse, every time, blocking the list
    // until it all finishes (~10–12 s). Stock VLC instead listens for
    // server announcements (mDNS/NetBIOS) and shows servers as they
    // arrive — known servers appear instantly. v10 copies that shape:
    //  (a) remembered servers are shown IMMEDIATELY (cached in Prefs);
    //  (b) known hosts (the Wi-Fi gateway + cached IPs) are
    //      fast-probed in parallel (<1 s);
    //  (c) the full sweep + mDNS run in the BACKGROUND and merge new
    //      servers in as they are found, instead of blocking the list.

    /** Servers remembered from earlier scans ("name|ip" in Prefs). */
    public static List<SmbServer> cachedServers(Context ctx) {
        List<SmbServer> out = new ArrayList<>();
        try {
            for (String e : new Prefs(ctx).cachedServers()) {
                String[] p = e.split("\\|", -1);
                if (p.length >= 2 && !p[1].isEmpty()) out.add(new SmbServer(p[0], p[1]));
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** Remember servers for instant display next time (max 10, last-used first). */
    public static void cacheServers(Context ctx, List<SmbServer> servers) {
        try {
            Set<String> set = new HashSet<>();
            List<SmbServer> sorted = new ArrayList<>(servers);
            final String preferred = new Prefs(ctx).preferredServer();
            Collections.sort(sorted, new Comparator<SmbServer>() {
                @Override public int compare(SmbServer a, SmbServer b) {
                    return compareServers(a, b, preferred);
                }
            });
            for (SmbServer s : sorted) {
                if (set.size() >= 10) break;
                set.add(s.name + "|" + s.address);
            }
            new Prefs(ctx).setCachedServers(set);
        } catch (Exception ignored) {}
    }

    /** Phase 1 of discovery: cached servers + a fast parallel probe of
     *  the known hosts only (the Wi-Fi gateway first, then every
     *  cached IP). Target: under 1 second to show known servers. The
     *  full sweep (scanServers) still runs afterwards in the background
     *  and merges anything new. v2.5.6: the gateway comes from this
     *  network's DHCP info — no fixed address is probed. */
    public List<SmbServer> scanServersQuick(Context ctx) {
        final Map<String, SmbServer> found = Collections.synchronizedMap(new HashMap<String, SmbServer>());
        List<String> hosts = new ArrayList<>();
        String gateway = gatewayIp(ctx);
        if (gateway != null) hosts.add(gateway);
        for (SmbServer s : cachedServers(ctx)) {
            if (!hosts.contains(s.address)) hosts.add(s.address);
        }
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(hosts.size(), 8));
        for (final String ip : hosts) {
            pool.execute(new Runnable() {
                @Override public void run() {
                    if (isSmbPortOpen(ip, 300)) {
                        found.put(ip, new SmbServer(resolveName(ip), ip));
                    }
                }
            });
        }
        pool.shutdown();
        try { pool.awaitTermination(2, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        // Any cached server that did not answer the fast probe is still
        // shown (marked by its cached name) — it may just be asleep or
        // slow; the background full scan will confirm or drop it.
        for (SmbServer s : cachedServers(ctx)) {
            if (!found.containsKey(s.address)) found.put(s.address, s);
        }
        List<SmbServer> out = new ArrayList<>(found.values());
        final String preferred = new Prefs(ctx).preferredServer();
        Collections.sort(out, new Comparator<SmbServer>() {
            @Override public int compare(SmbServer a, SmbServer b) {
                return compareServers(a, b, preferred);
            }
        });
        return out;
    }

    private static boolean isSmbPortOpen(String ip, int timeoutMs) {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(ip, 445), timeoutMs);
            return true;
        } catch (Exception ignored) {
            return false;
        } finally {
            try { s.close(); } catch (Exception ignored) {}
        }
    }

    /** "the router's subnet " for the current Wi-Fi network, or null if unknown. */
    private static String wifiSubnetBase(Context ctx) {
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null) return null;
            DhcpInfo d = wm.getDhcpInfo();
            if (d == null || d.ipAddress == 0) return null;
            int ip = d.ipAddress;
            // Assume /24 (the home default and almost every home router).
            return (ip & 0xff) + "." + ((ip >> 8) & 0xff) + "." + ((ip >> 16) & 0xff) + ".";
        } catch (Exception ignored) {
            return null;
        }
    }

    /** The Wi-Fi gateway for the current network — the router on
     *  whatever network this is, discovered from this network's own
     *  DHCP info. v2.5.6: this replaces the hardcoded router address
     *  that every scan used to probe first. */
    private static String gatewayIp(Context ctx) {
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null) return null;
            DhcpInfo d = wm.getDhcpInfo();
            if (d == null || d.gateway == 0) return null;
            int g = d.gateway;
            return (g & 0xff) + "." + ((g >> 8) & 0xff) + "." + ((g >> 16) & 0xff) + "." + ((g >> 24) & 0xff);
        } catch (Exception ignored) {
            return null;
        }
    }

    /** NBNS (NetBIOS name service) results, cached per IP for the session. */
    private static final Map<String, String> NAME_CACHE = Collections.synchronizedMap(new HashMap<String, String>());

    /** 4.5.0: drop cached display names for these hosts (forget a
     *  server, see DataWipe) — by address key and by cached name,
     *  so the forgotten server is not even labelled from cache.
     *  Discovery itself is untouched; a fresh scan re-resolves. */
    public static void purgeCachedNames(java.util.Set<String> normalizedHosts) {
        if (normalizedHosts == null || normalizedHosts.isEmpty()) return;
        synchronized (NAME_CACHE) {
            java.util.Iterator<java.util.Map.Entry<String, String>> it =
                    NAME_CACHE.entrySet().iterator();
            while (it.hasNext()) {
                java.util.Map.Entry<String, String> e = it.next();
                if (normalizedHosts.contains(DataWipe.normalizeHost(e.getKey()))
                        || normalizedHosts.contains(DataWipe.normalizeHost(e.getValue()))) {
                    it.remove();
                }
            }
        }
    }

    /** 4.5.0: Settings > Clear cache — every cached display name. */
    public static void clearCachedNames() {
        NAME_CACHE.clear();
    }

    /**
     * Best-effort display name for an IP — the name the server itself
     * emits. Order: NBNS node-status query (what Windows/Samba answer
     * with — this is how stock VLC shows a Windows PC / the home router), then reverse
     * DNS, then the IP itself. Never returns a bare IP when a name is
     * available. v2.5.6: the hardcoded "TR3000" label for one address
     * is gone — a name is only ever discovered, never invented.
     *
     * v3: v2's resolveName() only labelled the router's address as "Router" and
     * relied on JCIFS getByName(ip), which does a plain DNS lookup and
     * returns the IP itself on a home LAN — so the router's address09 showed
     * as a bare IP even though the a Windows PC emits its hostname.
     */
    private String resolveName(String ip) {
        String cached = NAME_CACHE.get(ip);
        if (cached != null) return cached;
        String name = sanitizeHostName(queryNbnsName(ip));
        if (name == null || name.equals(ip)) {
            try {
                String rev = InetAddress.getByName(ip).getHostName();
                name = sanitizeHostName(rev);
                if (rev != null && name == null && !rev.equals(ip)) {
                    // Reverse DNS gave an FQDN like laptop.local — take the short host part.
                    String shortName = rev.split("\\.")[0];
                    name = sanitizeHostName(shortName);
                }
            } catch (Exception ignored) {}
        }
        if (name == null || name.isEmpty()) name = ip;
        NAME_CACHE.put(ip, name);
        return name;
    }

    /** Display name for a host (IP or name) — NBNS first, cached. Used by the Local Network list too. */
    public static String displayNameFor(String host) {
        if (host == null || host.isEmpty()) return host;
        String cached = NAME_CACHE.get(host);
        if (cached != null) return cached;
        String name = sanitizeHostName(queryNbnsName(host));
        if (name == null) {
            try {
                String rev = InetAddress.getByName(host).getHostName();
                if (rev != null && !rev.equals(host)) name = sanitizeHostName(rev.split("\\.")[0]);
            } catch (Exception ignored) {}
        }
        if (name == null || name.isEmpty()) name = host;
        NAME_CACHE.put(host, name);
        return name;
    }

    /**
     * NetBIOS Node Status request (UDP 137) — asks the host itself for
     * the names it owns. Windows (a Windows PC) and Samba (the home router) both
     * answer this, which is why stock VLC can show their hostnames.
     * Returns the workstation name (suffix 0x00, unique), or null.
     *
     * v4 root cause (garbled "OUP" + replacement-char in v3): the old
     * parser assumed the NBSTAT answer always started at byte 50 and
     * RDATA at byte 62. If the answer name is not a 2-byte compression
     * pointer (or the response carries extra records) those offsets are
     * wrong by a few bytes, so the 15-byte "name" window lands in the
     * middle of the WORKGROUP name — "WORKGROUP" read 6 bytes in is
     * "OUP" — plus suffix/flag bytes that render as the black-diamond
     * replacement glyph. This parser walks the DNS structure properly:
     * header -> question (label-walked, never assumed) -> each answer
     * RR (name skipped via labels/pointer, type/class/TTL/rdlen read
     * from the RR itself) -> NBSTAT RDATA only when type == 0x21.
     * Every candidate name is sanitized; a bad one is discarded.
     */
    private static String queryNbnsName(String ip) {
        java.net.DatagramSocket sock = null;
        try {
            sock = new java.net.DatagramSocket();
            sock.setSoTimeout(700);
            byte[] req = new byte[50];
            int tid = (int) (Math.random() * 0xffff);
            req[0] = (byte) ((tid >> 8) & 0xff);
            req[1] = (byte) (tid & 0xff);
            req[2] = 0x00; req[3] = 0x00;
            req[4] = 0x00; req[5] = 0x01;
            req[6] = 0x00; req[7] = 0x00;
            req[8] = 0x00; req[9] = 0x00;
            req[10] = 0x00; req[11] = 0x00;
            String enc = "CKAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
            for (int i = 0; i < 32; i++) req[13 + i] = (byte) enc.charAt(i);
            req[12] = 32;
            req[45] = 0x00;
            req[46] = 0x00; req[47] = 0x21;
            req[48] = 0x00; req[49] = 0x01;
            InetAddress addr = InetAddress.getByName(ip);
            sock.send(new java.net.DatagramPacket(req, req.length, addr, 137));
            byte[] buf = new byte[1024];
            java.net.DatagramPacket pkt = new java.net.DatagramPacket(buf, buf.length);
            sock.receive(pkt);
            int len = pkt.getLength();
            if (len < 12) return null;
            int qd = ((buf[4] & 0xff) << 8) | (buf[5] & 0xff);
            int an = ((buf[6] & 0xff) << 8) | (buf[7] & 0xff);
            int pos = 12;
            // Skip question section by walking labels (never assume 50).
            for (int q = 0; q < qd; q++) {
                pos = skipDnsName(buf, pos, len);
                if (pos < 0 || pos + 4 > len) return null;
                pos += 4; // QTYPE + QCLASS
            }
            String fallback = null;
            for (int a = 0; a < an; a++) {
                pos = skipDnsName(buf, pos, len);
                if (pos < 0 || pos + 10 > len) return null;
                int type = ((buf[pos] & 0xff) << 8) | (buf[pos + 1] & 0xff);
                int rdlen = ((buf[pos + 8] & 0xff) << 8) | (buf[pos + 9] & 0xff);
                pos += 10;
                if (pos + rdlen > len) return null;
                if (type == 0x21 && rdlen >= 1) {
                    int count = buf[pos] & 0xff;
                    int data = pos + 1;
                    for (int i = 0; i < count; i++) {
                        int off = data + i * 18;
                        if (off + 18 > pos + rdlen) break;
                        // Name bytes are plain ASCII, space-padded to 15.
                        String raw = new String(buf, off, 15, "US-ASCII");
                        String n = sanitizeHostName(raw);
                        int suffix = buf[off + 15] & 0xff;
                        int flags = ((buf[off + 16] & 0xff) << 8) | (buf[off + 17] & 0xff);
                        boolean isGroup = (flags & 0x8000) != 0;
                        if (n == null || n.equals("*")) continue;
                        if (suffix == 0x00 && !isGroup) return n;
                        if (fallback == null && !isGroup && suffix == 0x20) fallback = n;
                        if (fallback == null && !isGroup) fallback = n;
                    }
                    return fallback;
                }
                pos += rdlen;
            }
            return fallback;
        } catch (Exception ignored) {
            return null;
        } finally {
            if (sock != null) { try { sock.close(); } catch (Exception ignored) {} }
        }
    }

    /** Skip one DNS name (labels and/or compression pointer) starting at pos; returns the offset just past it, or -1. */
    private static int skipDnsName(byte[] buf, int pos, int len) {
        int p = pos;
        boolean jumped = false;
        int after = -1;
        while (p < len) {
            int l = buf[p] & 0xff;
            if (l == 0) { return jumped ? after : p + 1; }
            if ((l & 0xc0) == 0xc0) {
                if (p + 1 >= len) return -1;
                if (!jumped) after = p + 2;
                jumped = true;
                p = ((l & 0x3f) << 8) | (buf[p + 1] & 0xff);
                continue;
            }
            p += 1 + l;
        }
        return -1;
    }

    private String resolveNameToIp(String name) {
        try {
            // v1.7: waits (bounded, off the UI thread) for the
            // background construction instead of giving up while it
            // is still starting.
            CIFSContext ctx = awaitContext();
            if (ctx != null) {
                jcifs.Address a = ctx.getNameServiceClient().getByName(name);
                if (a != null) return a.getHostAddress();
            }
        } catch (Exception e) { NexLog.survived("resolve server name", e); }
        return null;
    }

    private void discoverMdns(Context ctx, final Map<String, SmbServer> found) {
        try {
            final NsdManager nsd = (NsdManager) ctx.getSystemService(Context.NSD_SERVICE);
            if (nsd == null) return;
            final CountDownLatch done = new CountDownLatch(1);
            final NsdManager.DiscoveryListener listener = new NsdManager.DiscoveryListener() {
                @Override public void onDiscoveryStarted(String t) {}
                @Override public void onDiscoveryStopped(String t) { done.countDown(); }
                @Override public void onStartDiscoveryFailed(String t, int e) { done.countDown(); }
                @Override public void onStopDiscoveryFailed(String t, int e) { done.countDown(); }
                @Override public void onServiceFound(NsdServiceInfo service) {
                    try { nsd.resolveService(service, new NsdManager.ResolveListener() {
                        @Override public void onResolveFailed(NsdServiceInfo s, int e) {}
                        @Override public void onServiceResolved(NsdServiceInfo s) {
                            try {
                                if (s.getHost() != null) {
                                    String ip = s.getHost().getHostAddress();
                                    String name = sanitizeHostName(s.getServiceName());
                                    if (ip != null) found.put(ip, new SmbServer(name != null ? name : ip, ip));
                                }
                            } catch (Exception e) { NexLog.survived("resolve mDNS service", e); }
                        }
                    }); } catch (Exception e) { NexLog.survived("start mDNS resolve", e); }
                }
                @Override public void onServiceLost(NsdServiceInfo service) {}
            };
            nsd.discoverServices("_smb._tcp", NsdManager.PROTOCOL_DNS_SD, listener);
            try { done.await(4, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
            try { nsd.stopServiceDiscovery(listener); } catch (Exception ignored) {}
            // v3: resolve callbacks are async — stopping discovery does
            // not wait for them. Give pending resolves a moment to land
            // before scanServers() returns, or their names are lost.
            try { Thread.sleep(800); } catch (InterruptedException ignored) {}
        } catch (Exception e) { NexLog.survived("mDNS discovery", e); }
    }

    // ------------------------------------------------------------- shares

    /**
     * List shares on one server, e.g. smb://the router's address/ — v14, VLC's way:
     *  (1) ONE browse of the bare server root (VlcSmb.browse —
     *      ParseNetwork | DoInteract, sub-items via MediaList events,
     *      credentials via the native login dialog). Guest first when
     *      no credentials were supplied; the dialog is dismissed and
     *      the UI offers sign-in instead of dead-ending.
     *  (2) If the server ANSWERED but enumerated zero shares, open
     *      the known share directly (the USB share first) with the same
     *      single browse call — a first-class step, never a probe a
     *      deadline can skip. Needed when the server's srvsvc share
     *      enumeration is missing (both libsmb2's smb2_share_enum_async
     *      and libdsm's smb_share_get_list need srvsvc).
     * Records which engine/mode succeeded (lastEngine()/lastGuest()),
     * and a per-attempt diagnostics string (lastDiagnostics()).
     * Returns an empty list on failure — check lastError().
     */
    /** v12 safety net: the whole share-listing chain runs behind a
     *  try/catch — an unexpected exception (including a native libVLC
     *  fault surfacing as a Java error) becomes an error message, never
     *  an app crash ("NexPlayer keeps stopping"). */
    public List<String> listShares(Context ctx, String host, String user, String pass) {
        try {
            List<String> shares = listSharesInner(ctx, host, user, pass);
            // v2.5.6: a server whose shares listed is usable — remember
            // it as the last-used server so discovery sorts it first.
            // Remembered from real use, never written in code.
            if (shares != null && !shares.isEmpty()) {
                try { new Prefs(ctx).setPreferredServer(host); } catch (Exception ignored) {}
            }
            return shares;
        } catch (Throwable t) {
            lastError = "Something went wrong while listing shares — please try again.";
            lastDiagnostics = "unexpected error: " + String.valueOf(t.getMessage());
            lastNeedsCredentials = false;
            lastNeedsShareName = false;
            return new ArrayList<>();
        }
    }

    private List<String> listSharesInner(Context ctx, String host, String user, String pass) {
        lastError = "";
        lastEngine = "";
        lastGuest = false;
        lastDomain = "";
        lastReachable = false;
        lastNeedsCredentials = false;
        lastProvenAuthFailure = false;
        lastNeedsShareName = false;
        StringBuilder diag = new StringBuilder();
        boolean haveCreds = user != null && !user.isEmpty();
        if (haveCreds) diagAppend(diag, "password fingerprint: " + fingerprint(pass));

        // v14 — ONE browse, VLC's way. Bare smb://host/ URL, no
        // userinfo, no --smb-user/--smb-pwd, no domain variants: the
        // native login dialog is the credential path, answered from
        // the credentials above (or dismissed for a guest attempt).
        // No JCIFS, no probe, no deadline: the parse either completes
        // (EndReached) with the shares, or it fails with a native
        // error — and that answer is final.
        progress(haveCreds ? "Signing in to " + host + "\u2026" : "Trying guest\u2026");
        List<MediaItem> items = VlcSmb.browse(ctx, "smb://" + host + "/", user, pass);
        noteBrowse();
        if (items != null && !VlcSmb.diagnosisIsAuthFailure(VlcSmb.lastNativeDiagnosis())) {
            List<String> shares = itemsToShareNames(items);
            if (shares != null && !shares.isEmpty()) {
                diagAppend(diag, (haveCreds ? "creds" : "guest") + ": OK (" + shares.size() + " shares)");
                return finishShares(shares, diag, engine(), !haveCreds, "");
            }
            // The server ANSWERED but enumerated zero shares. That is
            // not "Access denied" — it is a server whose srvsvc share
            // enumeration is missing (both libsmb2's
            // smb2_share_enum_async and libdsm's smb_share_get_list
            // need srvsvc). Fall through to the direct-share open.
            diagAppend(diag, (haveCreds ? "creds" : "guest")
                    + ": server answered, no shares listed (share enumeration not supported?)");
        } else {
            diagAppend(diag, (haveCreds ? "creds" : "guest") + ": " + browseFailureText());
        }
        if (!haveCreds) {
            // Guest could not list anything. The UI must offer the
            // sign-in dialog instead of dead-ending (v11 fix 1).
            lastNeedsCredentials = true;
            lastDiagnostics = diag.toString();
            lastError = lastReachable
                    ? "Connected to " + host + ", but the server did not list any shares \u2014 sign in to continue."
                    : "Could not reach the server \u2014 check it is on and on the same Wi-Fi.";
            return new ArrayList<>();
        }
        // v14 — DIRECT SHARE, first-class. Same single browse call,
        // same credentials, same engine — smb://host/<share>/ needs no
        // enumeration at all, so it opens even when the server's
        // srvsvc listing is missing. It is a normal step of the flow,
        // never a probe that a deadline can skip.
        // v2.5.6: the share name is the one the USER saved for this
        // server (typed once, remembered in Prefs) — never a hardcoded
        // guess. No saved name: the UI must offer a share-name field
        // (see lastNeedsShareName), and this step simply does not run.
        String savedShare = null;
        try { savedShare = new Prefs(ctx).shareFor(host); } catch (Exception ignored) {}
        if (savedShare != null && !savedShare.isEmpty()) {
            progress("Opening " + savedShare + " directly\u2026");
            List<MediaItem> direct = VlcSmb.browse(ctx, "smb://" + host + "/" + savedShare + "/", user, pass);
            noteBrowse();
            if (direct != null && !direct.isEmpty()
                    && !VlcSmb.diagnosisIsAuthFailure(VlcSmb.lastNativeDiagnosis())) {
                diagAppend(diag, "direct " + savedShare + ": OK (" + direct.size() + " items)");
                List<String> one = new ArrayList<>();
                one.add(savedShare);
                return finishShares(one, diag, engine(), false, "");
            }
            diagAppend(diag, "direct " + savedShare + ": " + browseFailureText());
        } else {
            lastNeedsShareName = true;
            diagAppend(diag, "no saved share name for this server");
        }
        lastDiagnostics = diag.toString();
        if (lastProvenAuthFailure) {
            lastError = "Access denied \u2014 the username or password was rejected by this server.";
        } else if (lastReachable) {
            lastError = lastNeedsShareName
                    ? "Connected to " + host + ", but no shares were found \u2014 type the share name to open it."
                    : "Connected to " + host + ", but no shares were found.";
        } else {
            lastError = "Could not reach the server \u2014 check it is on and on the same Wi-Fi.";
        }
        return new ArrayList<>();
    }

    /** Engine that listed the last folder ("smb1"/"smb2") — the player
     *  needs it for EXTRA_SMB_FORCE_V1. v14: the engine is decided by
     *  the Prefer SMB 1 setting, not by which attempt won, because
     *  there is only one attempt now. */
    private String engine() {
        return preferSmb1 ? "smb1" : "smb2";
    }

    /** One-line description of the last VlcSmb.browse() outcome for
     *  the diagnostics (Details button). */
    private static String browseFailureText() {
        String err = VlcSmb.lastError();
        String diag = VlcSmb.lastNativeDiagnosis();
        String base = (err == null || err.isEmpty()) ? "no shares listed" : err;
        return diag == null || diag.isEmpty() ? base : base + " [error: " + diag + "]";
    }

    /** Fold the last VlcSmb.browse() outcome into this client's
     *  reachability / proven-auth-failure state. */
    private void noteBrowse() {
        if (VlcSmb.lastReachedServer()) lastReachable = true;
        if (VlcSmb.diagnosisIsAuthFailure(VlcSmb.lastNativeDiagnosis())) {
            lastProvenAuthFailure = true;
        }
    }

    /** Success path for listShares: record engine + domain +
     *  diagnostics, clear the error. */
    private List<String> finishShares(List<String> shares, StringBuilder diag,
                                      String engine, boolean guest, String domain) {
        lastEngine = engine;
        lastGuest = guest;
        lastDomain = domain == null ? "" : domain;
        lastDiagnostics = diag.toString();
        lastError = "";
        return shares;
    }

    private static List<String> itemsToShareNames(List<MediaItem> items) {
        if (items == null) return null;
        List<String> out = new ArrayList<>();
        for (MediaItem it : items) if (it.isDirectory) out.add(it.name);
        return out;
    }

    private static void diagAppend(StringBuilder diag, String entry) {
        if (diag.length() > 0) diag.append("; ");
        diag.append(entry);
    }

    /** " [error: <native ErrorMessage text>]" or "" — the
     *  Dialog.ErrorMessage text is the only working native error
     *  channel (the --logfile channel is dead and removed from
     *  VlcSmb). Appended only when there IS an error to show. */
    private static String nativeErrSuffix() {
        String d = VlcSmb.lastNativeDiagnosis();
        return (d == null || d.isEmpty()) ? "" : " [error: " + d + "]";
    }

    /** Masked password fingerprint for the diagnostics: enough to
     *  prove the password was not truncated or double-encoded on its
     *  way to the server. v3.4: the LENGTH plus the first 4 hex
     *  digits of its SHA-256 — it used to show the first and last
     *  characters, and this text is shown on screen and can be
     *  copied to the clipboard. */
    public static String fingerprint(String pass) {
        if (pass == null || pass.isEmpty()) return "no password";
        String hash = "????";
        try {
            byte[] d = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(pass.getBytes("UTF-8"));
            hash = String.format(java.util.Locale.US, "%02x%02x", d[0] & 0xff, d[1] & 0xff);
        } catch (Exception ignored) {}
        return "len=" + pass.length() + " sha256=" + hash + "…";
    }

    // -------------------------------------------------------------- files

    /** List a folder on a share, or a server's shares if the URI is a server root.
     *  v14 — ONE VlcSmb.browse() call (VLC's way), no engine chain:
     *  a completed parse returns the items (an empty list is a
     *  genuinely empty folder — completion is signalled by the
     *  EndReached event, not by the item count); null means the
     *  parse never completed. A native auth error is reported as
     *  Access denied; anything else is a short error with the full
     *  diagnostics behind Details. */
    /** v12 safety net — see listShares: never let an unexpected
     *  exception escape the listing chain as a crash. */
    public List<MediaItem> listFiles(Context ctx, String smbUri, String user, String pass) {
        try {
            return listFilesInner(ctx, smbUri, user, pass);
        } catch (Throwable t) {
            lastError = "Something went wrong while listing this folder — please try again.";
            lastDiagnostics = "unexpected error: " + String.valueOf(t.getMessage());
            return new ArrayList<MediaItem>();
        }
    }

    private List<MediaItem> listFilesInner(Context ctx, String smbUri, String user, String pass) {
        lastError = "";
        lastEngine = "";
        lastGuest = false;
        lastDomain = "";
        lastReachable = false;
        lastNeedsCredentials = false;
        lastProvenAuthFailure = false;
        StringBuilder diag = new StringBuilder();
        if (isServerRoot(smbUri)) {
            List<String> shares = listShares(ctx, hostOf(smbUri), user, pass);
            // listShares already recorded engine + domain + diagnostics.
            List<MediaItem> out = new ArrayList<>();
            for (String s : shares) {
                out.add(new MediaItem(s, "smb://" + hostOf(smbUri) + "/" + s + "/", true, true, 0));
            }
            return out;
        }
        boolean haveCreds = user != null && !user.isEmpty();
        String cleanUri = stripCredentials(smbUri);
        // v14 — ONE browse, VLC's way (see listSharesInner). No
        // dialog-first / url+opts / JCIFS chain, no deadlines: the
        // parse completes (EndReached) or it fails, and that answer
        // is final. A completed parse with zero items IS a genuinely
        // empty folder — completion is signalled by the event, not by
        // the item count.
        progress("Opening " + shareOf(smbUri) + "\u2026");
        List<MediaItem> items = VlcSmb.browse(ctx, cleanUri, user, pass);
        noteBrowse();
        if (items != null && !VlcSmb.diagnosisIsAuthFailure(VlcSmb.lastNativeDiagnosis())) {
            diagAppend(diag, "browse: OK (" + items.size() + " items)");
            // v15 fix 4: a browse that COMPLETES with zero items while
            // we have NO credentials is not proof the folder is empty
            // — the server lists its shares to guests but will not show
            // a share's contents without a login (v14: tap the USB share as
            // guest -> "Nothing here yet", never asked). Mark it "needs
            // credentials" so the UI auto-offers sign-in instead of
            // dead-ending. With real credentials, zero items IS a
            // genuinely empty folder and must never prompt.
            if (items.isEmpty() && !haveCreds && !isServerRoot(smbUri)) {
                lastNeedsCredentials = true;
            }
            // v1.2: guarantee .apk files are visible. libVLC's browse
            // returns every entry it sees, but that is not a promise
            // about non-media files — so merge in any .apk the JCIFS
            // listing of the same folder sees (dedup by name). JCIFS
            // is the same client the thumbnail downloader already
            // uses (openFile), SMB1 included. A failed JCIFS listing
            // just skips the merge — the VLC result stands.
            items = mergeApkEntries(items, smbUri, user, pass);
            return finishFiles(items, diag, engine(), !haveCreds, "");
        }
        diagAppend(diag, "browse: " + browseFailureText());
        lastDiagnostics = diag.toString();
        if (lastProvenAuthFailure) {
            lastNeedsCredentials = !haveCreds;
            lastError = "Access denied \u2014 the username or password was rejected by this server.";
        } else if (lastReachable) {
            lastNeedsCredentials = !haveCreds;
            lastError = "Could not list this folder \u2014 the server answered but listed nothing.";
        } else {
            lastError = "Could not list this folder \u2014 check the server is on and on the same Wi-Fi.";
        }
        return new ArrayList<MediaItem>();
    }

    /** v1.2: merge .apk files from a JCIFS listing of the same folder
     *  into a libVLC browse result. Only .apk files — no other
     *  non-media type is added, so the library does not fill up with
     *  text files and images. An APK the VLC browse already returned
     *  keeps its entry, but gains the real file size (VLC reports 0);
     *  an APK only JCIFS saw is added with its JCIFS URL (already
     *  encoded, so it downloads the same way). Never throws. */
    private List<MediaItem> mergeApkEntries(List<MediaItem> items, String smbUri,
                                            String user, String pass) {
        // v1.5: record the outcome — the diagnostics dialog shows
        // whether JCIFS could even list this folder, and why not.
        lastApkMergeError = "";
        lastApkMergeInfo = "";
        try {
            SmbFile dir = openFile(ensureTrailingSlash(stripCredentials(smbUri)), user, pass);
            SmbFile[] files = dir.listFiles();
            if (files == null) {
                lastApkMergeError = "listFiles() returned null";
                return items;
            }
            lastApkMergeInfo = "OK (" + files.length + " entries listed)";
            java.util.Map<String, MediaItem> byName = new java.util.HashMap<>();
            for (MediaItem m : items) {
                byName.put(m.name.toLowerCase(java.util.Locale.US), m);
            }
            List<MediaItem> out = new ArrayList<>(items);
            for (SmbFile f : files) {
                String n;
                try {
                    if (f.isDirectory()) continue;
                    n = f.getName();
                } catch (Exception e) { continue; }
                if (n == null) continue;
                try { n = java.net.URLDecoder.decode(n.replace("+", "%2B"), "UTF-8"); } catch (Exception ignored) {}
                if (!n.toLowerCase(java.util.Locale.US).endsWith(".apk")) continue;
                long len = -1;
                try { len = f.length(); } catch (Exception ignored) {}
                MediaItem existing = byName.get(n.toLowerCase(java.util.Locale.US));
                if (existing == null) {
                    String itemUri;
                    try { itemUri = stripCredentials(f.getURL().toString()); }
                    catch (Exception e) {
                        itemUri = ensureTrailingSlash(stripCredentials(smbUri)) + n;
                    }
                    out.add(new MediaItem(n, itemUri, false, true, len > 0 ? len : 0));
                } else if (existing.isApk() && existing.size <= 0 && len > 0) {
                    int idx = out.indexOf(existing);
                    out.set(idx, new MediaItem(existing.name, existing.uri, false, true, len));
                }
            }
            return out;
        } catch (Throwable t) {
            // v1.5: was silently swallowed — this is the "folder
            // listing via JCIFS also failed" line in the diagnostics.
            String m = t.getMessage();
            lastApkMergeError = t.getClass().getSimpleName()
                    + (m == null ? "" : ": " + m);
            return items;
        }
    }

    /** Success path for listFiles: record engine + domain + diagnostics, clear the error. */
    private List<MediaItem> finishFiles(List<MediaItem> items, StringBuilder diag,
                                        String engine, boolean guest, String domain) {
        lastEngine = engine;
        lastGuest = guest;
        lastDomain = domain == null ? "" : domain;
        lastDiagnostics = diag.toString();
        lastError = "";
        return items;
    }

    /** Share segment of smb://host/share/... ("" for a server root). */
    private static String shareOf(String smbUri) {
        try {
            String rest = stripCredentials(smbUri).substring("smb://".length());
            int slash = rest.indexOf('/');
            if (slash < 0) return "";
            String after = rest.substring(slash + 1);
            int slash2 = after.indexOf('/');
            return slash2 >= 0 ? after.substring(0, slash2) : after;
        } catch (Exception e) {
            return "";
        }
    }

    /** Server root (smb://host/ with no share segment)? Public so
     *  BrowserActivity can tell a server-root listing from a folder
     *  listing when it offers sign-in. */
    public static boolean isServerRoot(String smbUri) {
        if (smbUri == null || !smbUri.startsWith("smb://")) return false;
        String rest = smbUri.substring("smb://".length());
        int slash = rest.indexOf('/');
        // "host" or "host/" — no share segment after the host.
        return slash < 0 || slash == rest.length() - 1;
    }

    public SmbFile openFile(String smbUri, String user, String pass) throws Exception {
        CIFSContext ctx = ctxFor(user, pass);
        if (ctx == null) {
            // v1.6: never pass a null context into `new SmbFile(...)`
            // — that is the NPE the v1.5 diagnostics video proved
            // ("getUrlHandler() on a null object reference"). Fail
            // with the real construction cause instead, so the
            // diagnostics can name it.
            // v1.7: short per-attempt summary here — this message
            // lands in the on-screen diagnostics (one line), while
            // the full exception text stays in contextStartError
            // for the Downloads diagnostics file.
            throw new java.io.IOException("JCIFS context could not be started"
                    + (contextStartSummary.isEmpty() ? "" : ": " + contextStartSummary));
        }
        // v9: JCIFS gets credentials via the context, never from the
        // URL — strip any userinfo first (a percent-encoded password
        // in the URL would confuse JCIFS's own URL parsing).
        // v2.5.7: ALSO percent-decode the path before handing it to
        // JCIFS — see decodeSmbPath. Without it, every file or
        // folder with a space in its name fails with
        // OBJECT_NAME_NOT_FOUND (the server is asked for a file
        // literally named "4K%20Wallpaper...").
        return new SmbFile(decodeSmbPath(stripCredentials(smbUri)), ctx);
    }

    /** v2.5.7 — percent-decode the PATH of an smb:// URI (RFC 3986
     *  %XX sequences only, UTF-8 bytes): the fix for the watched /
     *  "Up next" delete and copy failures, and for the old
     *  already-known SMB audio copy/delete bug — all the same root
     *  cause, proven against jcifs-ng 2.1.10 itself:
     *
     *  libVLC browse URIs are percent-encoded ("4K%20Wallpaper
     *  1080p60.mp4", "Bleach%20TYBW%20S04/"), and so is every URI
     *  built from one (the copy picker's destination folder URI).
     *  jcifs-ng NEVER percent-decodes the URL path:
     *  SmbResourceLocatorImpl.canonicalizePath() copies
     *  url.getPath() verbatim into the UNC path, so JCIFS asked the
     *  server for a file literally named "4K%20Wallpaper..." and a
     *  folder literally named "Bleach%20TYBW%20S04" — neither
     *  exists, so the server answers NT_STATUS_OBJECT_NAME_NOT_FOUND
     *  (0xC0000034, file) or NT_STATUS_OBJECT_PATH_NOT_FOUND
     *  (0xC000003A, folder). Verified with the real jar:
     *  new SmbFile("smb://h/sda1/4K%20Wallpaper.mp4").getUncPath()
     *  is "\4K%20Wallpaper.mp4", while the raw-space form gives the
     *  real "\4K Wallpaper.mp4".
     *
     *  Why it LOOKED like history: the files Neel had just played
     *  (the wallpaper video, songs, the E10 episode) happened to be
     *  the ones with spaces in their names; the unwatched files that
     *  worked were spaceless names, or folder copies — which build
     *  every path from raw `name` strings (FolderTree) and so never
     *  carried an escape. History itself is never consulted by the
     *  delete/copy engine (FileCopier has no HistoryStore reference
     *  at all) and the adapter never mutates a URI — the badge was a
     *  red herring. After this fix, a watched file and an unwatched
     *  file take the exact same code path with the exact same URI.
     *
     *  Only the PATH is decoded (the part after "smb://host/") —
     *  never the host (an IPv6 zone id is "%25"-encoded there) and
     *  never userinfo (already stripped by the caller). Only %XX
     *  sequences are decoded, byte by byte over UTF-8 — NEVER
     *  java.net.URLDecoder, which would turn a literal '+' in a
     *  filename into a space. A '%' that is not a valid %XX escape
     *  is left literally, so a filename that genuinely contains a
     *  bare '%' still works. One documented edge case remains: a
     *  filename that literally contains a "%XX" hex pair (e.g. a
     *  file really named "50%20off.mp4") cannot be told apart from
     *  an encoded space at this layer and decodes to a space — such
     *  names are vanishingly rare, and every real media file with a
     *  space in it was broken without this fix.
     *
     *  This is the SINGLE choke point: every JCIFS operation in the
     *  app goes through openFile (delete, copy source and
     *  destination, APK install/download, thumbnail listing,
     *  FolderTree walks, free-space checks), so one decode here
     *  fixes them all. History keys, browse URIs and play URIs are
     *  deliberately NOT decoded — libVLC wants the encoded form,
     *  and the history key must stay byte-identical to what the
     *  player saved, or the Watched/Resume/Up-next badges break. */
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
     *  Built from the SAME defaultProperties() as the shared
     *  context — same minVersion for this client's "Prefer SMB 1"
     *  setting, same no-signing, same timeouts — so a worker never
     *  negotiates a different dialect than the browser. Same three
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
        CIFSContext c = null;
        try {
            c = new BaseContext(new PropertyConfiguration(defaultProperties(preferSmb1)));
        } catch (Throwable th) {
            Log.e(TAG, "Worker context start failed (full properties): " + th);
        }
        if (c == null) {
            try {
                Properties minimal = new Properties();
                String lanIp = localLanIpv4();
                if (lanIp != null) {
                    minimal.setProperty("jcifs.netbios.laddr", lanIp);
                    minimal.setProperty("jcifs.smb.client.laddr", lanIp);
                }
                c = new BaseContext(new PropertyConfiguration(minimal));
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

    private static String ensureTrailingSlash(String u) {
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
     * trimmed, split or altered — only percent-encoded. */
    public static String playUri(String smbUri, String user, String pass) {
        if (smbUri == null) return smbUri;
        String clean = stripCredentials(smbUri);
        if (user == null || user.isEmpty()) return clean;
        if (!clean.startsWith("smb://")) return clean;
        return "smb://" + encodeUserinfo(user) + ":" + encodeUserinfo(pass == null ? "" : pass)
                + "@" + clean.substring("smb://".length());
    }

    /** Extract "user" from an smb://user:pass@host/... URI, or "".
     *  Split on the FIRST ':' only — the password's own ':' is %3A
     *  after encoding, so the first colon is always the separator. */
    public static String userOf(String smbUri) {
        try {
            String rest = smbUri.substring("smb://".length());
            int at = userinfoAt(rest);
            if (at < 0) return "";
            String info = rest.substring(0, at);
            int colon = info.indexOf(':');
            return colon >= 0 ? decodeUserinfo(info.substring(0, colon)) : decodeUserinfo(info);
        } catch (Exception e) { return ""; }
    }

    /** Extract "pass" from an smb://user:pass@host/... URI, or "".
     *  Percent-decoded with decodeUserinfo — NOT URLDecoder (which
     *  would turn '+' into a space). */
    public static String passOf(String smbUri) {
        try {
            String rest = smbUri.substring("smb://".length());
            int at = userinfoAt(rest);
            if (at < 0) return "";
            String info = rest.substring(0, at);
            int colon = info.indexOf(':');
            return colon >= 0 ? decodeUserinfo(info.substring(colon + 1)) : "";
        } catch (Exception e) { return ""; }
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
