package neel.nex.player;

import android.content.Context;
import android.net.DhcpInfo;
import android.net.wifi.WifiManager;
import android.os.Looper;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import jcifs.CIFSContext;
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
abstract class SmbScanChunk extends SmbStateChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void discoverMdns(Context ctx, final Map<String, SmbServer> found);
    protected abstract String resolveName(String ip);
    protected abstract String resolveNameToIp(String name);
    protected SmbScanChunk(boolean preferSmb1, String signingMode,
                      android.content.Context appCtx) {
        super(preferSmb1, signingMode, appCtx);
    }
    protected CIFSContext awaitContext() {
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

    protected CIFSContext ctxFor(String user, String pass) {
        return ctxForDomain("", user, pass);
    }

    protected CIFSContext ctxForDomain(String domain, String user, String pass) {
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
    protected static int userinfoAt(String rest) {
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
    protected static int compareServers(SmbServer a, SmbServer b, String preferred) {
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

    protected static boolean isSmbPortOpen(String ip, int timeoutMs) {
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
    protected static String wifiSubnetBase(Context ctx) {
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
    protected static String gatewayIp(Context ctx) {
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
    protected static final Map<String, String> NAME_CACHE = Collections.synchronizedMap(new HashMap<String, String>());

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
}
