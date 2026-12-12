package neel.nex.player;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;

import java.net.InetAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import jcifs.CIFSContext;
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
abstract class SmbNamesChunk extends SmbScanChunk {
    protected SmbNamesChunk(boolean preferSmb1, String signingMode,
                      android.content.Context appCtx) {
        super(preferSmb1, signingMode, appCtx);
    }
    protected String resolveName(String ip) {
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
    protected static String queryNbnsName(String ip) {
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
            // Accept only the reply we asked for: same source
            // address + port 137, matching transaction id, and a
            // response (QR) flag. Anything else is ignored and we
            // keep waiting until the socket timeout.
            int len = -1;
            while (true) {
                sock.receive(pkt);
                if (pkt.getPort() != 137) continue;
                if (pkt.getAddress() == null
                        || !addr.equals(pkt.getAddress())) continue;
                if (pkt.getLength() < 12) continue;
                int rtid = ((buf[0] & 0xff) << 8) | (buf[1] & 0xff);
                if (rtid != tid) continue;
                if ((buf[2] & 0x80) == 0) continue;
                len = pkt.getLength();
                break;
            }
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
    protected static int skipDnsName(byte[] buf, int pos, int len) {
        int p = pos;
        boolean jumped = false;
        int after = -1;
        int jumps = 0;
        while (p < len) {
            if (++jumps > 128) return -1; // compression-pointer loop guard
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

    protected String resolveNameToIp(String name) {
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

    protected void discoverMdns(Context ctx, final Map<String, SmbServer> found) {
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
}
