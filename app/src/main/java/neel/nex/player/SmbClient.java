package neel.nex.player;

import android.content.Context;
import android.net.DhcpInfo;
import android.net.wifi.WifiManager;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;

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
 *     requests, so the scan always returned empty even though TR3000
 *     and LAPTOP are on the LAN. v2 scans the Wi-Fi subnet for port 445
 *     instead, plus mDNS (_smb._tcp) and NetBIOS as supplements, and
 *     always probes the known router 192.168.10.1 first.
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

    private final CIFSContext baseCtx;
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
    /** Prefer SMB1 (libdsm, --smb-force-v1), like stock VLC. Default true. */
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
        try { return new Prefs(ctx).preferSmb1(); } catch (Exception e) { return true; }
    }

    private SmbClient(boolean preferSmb1) {
        this.preferSmb1 = preferSmb1;
        Properties p = new Properties();
        // v15: minVersion SMB1 (was SMB202). The Cudy TR3000
        // negotiates SMB1 — stock VLC needs --smb-force-v1 and shows
        // "SMBv1 authentication required" — so a JCIFS client that
        // refuses anything below SMB2.02 cannot even connect, and
        // every SMB thumbnail (openFile) failed before reading a byte.
        // jcifs-ng 2.1.10 still ships the SMB1 transport
        // (jcifs/internal/smb1/), so SMB1 is a valid minVersion here;
        // the max stays SMB3.11, so a server that offers SMB2/3 still
        // negotiates up.
        p.setProperty("jcifs.smb.client.minVersion", "SMB1");
        p.setProperty("jcifs.smb.client.maxVersion", "SMB311");
        // Let the server negotiate signing like stock VLC does; do not
        // force it off, and do not require IPC$ signing for enumeration.
        p.setProperty("jcifs.smb.client.signingPreferred", "true");
        p.setProperty("jcifs.smb.client.ipcSigningEnforced", "false");
        p.setProperty("jcifs.smb.client.useExtendedSecurity", "true");
        p.setProperty("jcifs.smb.client.disablePlainTextPasswords", "false");
        // v12: 5 s (was 10 s) — a LAN server that does not answer
        // negotiate in 5 s is not going to answer in 10 s either, and
        // every JCIFS domain retry multiplies the wait.
        p.setProperty("jcifs.smb.client.responseTimeout", "3000");
        p.setProperty("jcifs.smb.client.soTimeout", "3000");
        CIFSContext c;
        try {
            c = new BaseContext(new PropertyConfiguration(p));
        } catch (Exception e) {
            c = null;
        }
        baseCtx = c;
    }

    private CIFSContext ctxFor(String user, String pass) {
        return ctxForDomain("", user, pass);
    }

    private CIFSContext ctxForDomain(String domain, String user, String pass) {
        if (baseCtx == null) return null;
        if (user != null && !user.isEmpty()) {
            return baseCtx.withCredentials(new NtlmPasswordAuthenticator(domain == null ? "" : domain, user, pass == null ? "" : pass));
        }
        return baseCtx;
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
        if (baseCtx == null) return out;
        try {
            SmbFile root = new SmbFile("smb://", baseCtx);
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
     * Real server discovery, the way stock VLC finds TR3000/LAPTOP:
     *  - scan the phone's Wi-Fi subnet for port 445 (SMB), 48 threads;
     *  - always probe the known router 192.168.10.1 first;
     *  - mDNS _smb._tcp discovery as a supplement;
     *  - NetBIOS browse as a supplement (names only, resolved if possible).
     * Returns servers with a display name when one is known, else the IP.
     */
    public List<SmbServer> scanServers(Context ctx) {
        final Map<String, SmbServer> found = Collections.synchronizedMap(new HashMap<String, SmbServer>());
        String subnetBase = wifiSubnetBase(ctx);
        final List<String> candidates = new ArrayList<>();
        // Known router first — Neel's Cudy TR3000 at 192.168.10.1.
        candidates.add("192.168.10.1");
        if (subnetBase != null) {
            for (int i = 1; i <= 254; i++) {
                String ip = subnetBase + i;
                if (!candidates.contains(ip)) candidates.add(ip);
            }
        }

        // 1) Port-445 sweep.
        ExecutorService pool = Executors.newFixedThreadPool(48);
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
        try { discoverMdns(ctx, found); } catch (Exception ignored) {}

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
        Collections.sort(out, new Comparator<SmbServer>() {
            @Override public int compare(SmbServer a, SmbServer b) {
                // Router first, then alphabetical.
                if (a.address.equals("192.168.10.1")) return -1;
                if (b.address.equals("192.168.10.1")) return 1;
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        return out;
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
    //  (b) known hosts (the router 192.168.10.1 + cached IPs) are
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

    /** Remember servers for instant display next time (max 10, router first). */
    public static void cacheServers(Context ctx, List<SmbServer> servers) {
        try {
            Set<String> set = new HashSet<>();
            List<SmbServer> sorted = new ArrayList<>(servers);
            Collections.sort(sorted, new Comparator<SmbServer>() {
                @Override public int compare(SmbServer a, SmbServer b) {
                    if (a.address.equals("192.168.10.1")) return -1;
                    if (b.address.equals("192.168.10.1")) return 1;
                    return a.name.compareToIgnoreCase(b.name);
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
     *  the known hosts only (the router 192.168.10.1 first, then every
     *  cached IP). Target: under 1 second to show known servers. The
     *  full sweep (scanServers) still runs afterwards in the background
     *  and merges anything new. */
    public List<SmbServer> scanServersQuick(Context ctx) {
        final Map<String, SmbServer> found = Collections.synchronizedMap(new HashMap<String, SmbServer>());
        List<String> hosts = new ArrayList<>();
        hosts.add("192.168.10.1");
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
        Collections.sort(out, new Comparator<SmbServer>() {
            @Override public int compare(SmbServer a, SmbServer b) {
                if (a.address.equals("192.168.10.1")) return -1;
                if (b.address.equals("192.168.10.1")) return 1;
                return a.name.compareToIgnoreCase(b.name);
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

    /** "192.168.10." for the current Wi-Fi network, or null if unknown. */
    private static String wifiSubnetBase(Context ctx) {
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null) return null;
            DhcpInfo d = wm.getDhcpInfo();
            if (d == null || d.ipAddress == 0) return null;
            int ip = d.ipAddress;
            // Assume /24 (the Cudy default and almost every home router).
            return (ip & 0xff) + "." + ((ip >> 8) & 0xff) + "." + ((ip >> 16) & 0xff) + ".";
        } catch (Exception ignored) {
            return null;
        }
    }

    /** NBNS (NetBIOS name service) results, cached per IP for the session. */
    private static final Map<String, String> NAME_CACHE = Collections.synchronizedMap(new HashMap<String, String>());

    /**
     * Best-effort display name for an IP — the name the server itself
     * emits. Order: NBNS node-status query (what Windows/Samba answer
     * with — this is how stock VLC shows LAPTOP / TR3000), then reverse
     * DNS, then the known-router label. Never returns a bare IP when a
     * name is available.
     *
     * v3: v2's resolveName() only labelled 192.168.10.1 as "Router" and
     * relied on JCIFS getByName(ip), which does a plain DNS lookup and
     * returns the IP itself on a home LAN — so 192.168.10.109 showed
     * as a bare IP even though the LAPTOP emits its hostname.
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
        if ((name == null || name.equals(ip)) && "192.168.10.1".equals(ip)) name = "TR3000";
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
     * the names it owns. Windows (LAPTOP) and Samba (Cudy TR3000) both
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
            if (baseCtx != null) {
                jcifs.Address a = baseCtx.getNameServiceClient().getByName(name);
                if (a != null) return a.getHostAddress();
            }
        } catch (Exception ignored) {}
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
                            } catch (Exception ignored) {}
                        }
                    }); } catch (Exception ignored) {}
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
        } catch (Exception ignored) {}
    }

    // ------------------------------------------------------------- shares

    /**
     * List shares on one server, e.g. smb://192.168.10.1/ — v14, VLC's way:
     *  (1) ONE browse of the bare server root (VlcSmb.browse —
     *      ParseNetwork | DoInteract, sub-items via MediaList events,
     *      credentials via the native login dialog). Guest first when
     *      no credentials were supplied; the dialog is dismissed and
     *      the UI offers sign-in instead of dead-ending.
     *  (2) If the server ANSWERED but enumerated zero shares, open
     *      the known share directly (sda1 first) with the same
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
            return listSharesInner(ctx, host, user, pass);
        } catch (Throwable t) {
            lastError = "Something went wrong while listing shares — please try again.";
            lastDiagnostics = "unexpected error: " + String.valueOf(t.getMessage());
            lastNeedsCredentials = false;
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
        // same credentials, same engine — smb://host/sda1/ needs no
        // enumeration at all, so it opens even when the server's
        // srvsvc listing is missing. It is a normal step of the flow,
        // never a probe that a deadline can skip.
        for (String share : DIRECT_SHARE_CANDIDATES) {
            progress("Opening " + share + " directly\u2026");
            List<MediaItem> direct = VlcSmb.browse(ctx, "smb://" + host + "/" + share + "/", user, pass);
            noteBrowse();
            if (direct != null && !direct.isEmpty()
                    && !VlcSmb.diagnosisIsAuthFailure(VlcSmb.lastNativeDiagnosis())) {
                diagAppend(diag, "direct " + share + ": OK (" + direct.size() + " items)");
                List<String> one = new ArrayList<>();
                one.add(share);
                return finishShares(one, diag, engine(), false, "");
            }
            diagAppend(diag, "direct " + share + ": " + browseFailureText());
            if (VlcSmb.diagnosisIsAuthFailure(VlcSmb.lastNativeDiagnosis())) {
                // Wrong credentials — the other share names would fail
                // the same way.
                break;
            }
        }
        lastDiagnostics = diag.toString();
        if (lastProvenAuthFailure) {
            lastError = "Access denied \u2014 the username or password was rejected by this server.";
        } else if (lastReachable) {
            lastError = "Connected to " + host + ", but no shares were found.";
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

    /** Masked password fingerprint for the diagnostics (v10): the LENGTH
     *  plus the first and last characters ONLY — enough to prove the
     *  password was not truncated or double-encoded on its way to the
     *  server, without ever writing the password value anywhere. The
     *  diagnostics are shown to the user himself (his own password), and
     *  the middle stays hidden. */
    public static String fingerprint(String pass) {
        if (pass == null || pass.isEmpty()) return "no password";
        int len = pass.length();
        return "len=" + len + " first='" + pass.charAt(0)
                + "' last='" + pass.charAt(len - 1) + "'";
    }

    /** Direct-share candidates for the v14 listShares fallback.
     *  "sda1" is the share the Cudy TR3000 exposes (seen in stock
     *  VLC). These are opened with the same single VlcSmb.browse()
     *  call as the server root — not a probe, not another engine. */
    private static final String[] DIRECT_SHARE_CANDIDATES = {
            "sda1", "sda", "USB"
    };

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
            // a share's contents without a login (v14: tap sda1 as
            // guest -> "Nothing here yet", never asked). Mark it "needs
            // credentials" so the UI auto-offers sign-in instead of
            // dead-ending. With real credentials, zero items IS a
            // genuinely empty folder and must never prompt.
            if (items.isEmpty() && !haveCreds && !isServerRoot(smbUri)) {
                lastNeedsCredentials = true;
            }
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
        // v9: JCIFS gets credentials via the context, never from the
        // URL — strip any userinfo first (a percent-encoded password
        // in the URL would confuse JCIFS's own URL parsing).
        return new SmbFile(stripCredentials(smbUri), ctx);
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
