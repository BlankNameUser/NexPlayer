package neel.nex.player;

import android.content.Context;
import android.util.Log;

import java.net.InetAddress;
import java.util.Properties;

import jcifs.CIFSContext;
import jcifs.config.PropertyConfiguration;
import jcifs.context.BaseContext;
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
public class SmbClient  extends SmbUriChunk {
    public SmbClient() {
        // H1: never force SMB1 without the user's toggle. Callers
        // with a Context must use SmbClient(Context) so the
        // Prefer SMB 1 setting AND the SMB signing mode are
        // honoured. No Context = no Prefs to read, so the mode
        // is the default (Smart Signing: signed browse/login,
        // fast unsigned copy) — derived from SmbSigning, never
        // a hardcoded signing literal.
        this(false, SmbSigning.DEFAULT, null);
    }

    /** Prefer-SMB1 + SMB signing mode come from Prefs when a
     *  Context is available; the application context is kept so
     *  copy workers can re-read the mode for the next copy. */
    public SmbClient(Context ctx) {
        this(readPreferSmb1(ctx), readSigningMode(ctx),
                ctx == null ? null : ctx.getApplicationContext());
    }

    /** 5.3: a computer name's IPv4 address (NetBIOS through jcifs,
     *  then DNS), or null. Network: off the main thread only. */
    String ipv4ForName(String name) {
        String ip = resolveNameToIp(name);
        if (ip != null && ip.indexOf(':') < 0) return ip;
        try {
            for (java.net.InetAddress a : java.net.InetAddress.getAllByName(name)) {
                if (a instanceof java.net.Inet4Address) return a.getHostAddress();
            }
        } catch (Exception ignored) {
            // unknown name
        }
        return null;
    }

    protected static boolean readPreferSmb1(Context ctx) {
        try { return new Prefs(ctx).preferSmb1(); } catch (Exception e) { return false; }
    }

    protected static String readSigningMode(Context ctx) {
        try { return new Prefs(ctx).smbSigningMode(); }
        catch (Exception e) { return SmbSigning.DEFAULT; }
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
     *  still negotiates up to SMB3.11 either way.
     *  signing is THIS context's signing decision, already
     *  resolved from the mode by the caller (SmbSigning):
     *  the base/browse context passes jcifsSigned(mode), a copy
     *  worker passes copySigned(mode) — so Smart Signing keeps
     *  browse/login signed while bulk copy stays unsigned, and
     *  Sign Off / Sign On are uniform everywhere. */
    protected static Properties defaultProperties(boolean preferSmb1, boolean signing) {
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
        // Signing follows the Settings mode (see SmbSigning):
        // preferred + IPC-enforced together, on or off as one
        // decision — never one without the other.
        p.setProperty("jcifs.smb.client.signingPreferred", String.valueOf(signing));
        p.setProperty("jcifs.smb.client.ipcSigningEnforced", String.valueOf(signing));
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

    /** The fallback property set (full set rejected): same
     *  hardening, same dialect floor, same signing decision —
     *  only the timeouts/buffers/laddr extras are dropped. One
     *  method for the base context AND copy workers so the
     *  fallback can never drift from the mode. */
    protected static Properties minimalProperties(boolean preferSmb1, boolean signing) {
        Properties minimal = new Properties();
        minimal.setProperty("jcifs.smb.client.minVersion", preferSmb1 ? "SMB1" : "SMB202");
        minimal.setProperty("jcifs.smb.client.maxVersion", "SMB311");
        minimal.setProperty("jcifs.smb.client.disablePlainTextPasswords", "true");
        minimal.setProperty("jcifs.smb.client.signingPreferred", String.valueOf(signing));
        minimal.setProperty("jcifs.smb.client.ipcSigningEnforced", String.valueOf(signing));
        minimal.setProperty("jcifs.smb.client.useExtendedSecurity", "true");
        String lanIp = localLanIpv4();
        if (lanIp != null) {
            minimal.setProperty("jcifs.netbios.laddr", lanIp);
            minimal.setProperty("jcifs.smb.client.laddr", lanIp);
        }
        return minimal;
    }

    protected SmbClient(boolean preferSmb1, String signingMode, Context appCtx) {
        super(preferSmb1, signingMode, appCtx);
        // 5.3: libVLC can't look up Windows computer names; the
        // resolver asks jcifs (NetBIOS), then DNS (SmbHostResolver).
        SmbHostResolver.lookup = this::ipv4ForName;
        final Properties props = defaultProperties(preferSmb1,
                SmbSigning.jcifsSigned(this.signingMode));
        NexLog.note("smb signing mode=" + this.signingMode
                + " (" + SmbSigning.label(this.signingMode) + ")"
                + " jcifsBrowseSigning=" + SmbSigning.jcifsSigned(this.signingMode)
                + " copySigning=" + SmbSigning.copySigned(this.signingMode));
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
        //      "Prefer SMB 1" toggle is on — timeouts, mode signing);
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
    protected void buildContextInBackground(Properties p) {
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
                // Fallback keeps the same hardening + the same
                // mode signing decision as the full set.
                c = new BaseContext(new PropertyConfiguration(
                        minimalProperties(preferSmb1,
                                SmbSigning.jcifsSigned(signingMode))));
                contextStartSource = "minimal properties";
            } catch (Throwable th) {
                if (startErr.length() > 0) startErr.append("\n");
                startErr.append("minimal properties: ").append(describeThrowable(th));
                if (startSum.length() > 0) startSum.append(" | ");
                startSum.append("minimal properties: ").append(firstLine(describeThrowable(th)));
                Log.e(TAG, "JCIFS context start failed (minimal properties): " + describeThrowable(th));
            }
        }
        // No SingletonContext fallback: its defaults lack the
        // hardening above (plaintext passwords, dialect floor).
        // Failing closed is honest; browsing via libVLC still works.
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
    protected static String firstLine(String s) {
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
    protected static String localLanIpv4() {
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
}
