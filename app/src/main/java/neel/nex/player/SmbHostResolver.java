package neel.nex.player;

import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/** 5.3: libVLC's SMB code (libsmb2 / libdsm) can't look up Windows
 *  computer names on Android ("Can not resolv into IPv4/v6"), so a
 *  server added by name never lists or plays. The host looks the name
 *  up itself (NetBIOS through jcifs, then DNS) and swaps it for the
 *  IPv4 address only where an smb:// address is handed to libVLC; what
 *  libVLC returns is swapped back, so history, saved logins and Forget
 *  stay keyed by the name. Only private LAN answers are used. */
final class SmbHostResolver {
    interface Lookup { String ipv4For(String name); }

    /** Set by SmbClient (jcifs NetBIOS + DNS); null = cache only. */
    static volatile Lookup lookup;

    private static final ConcurrentHashMap<String, String> CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Boolean> MISSES = new ConcurrentHashMap<>();

    private SmbHostResolver() {}

    static void remember(String name, String ip) {
        if (name == null || ip == null || !isPrivateV4(ip)) return;
        CACHE.put(name.toLowerCase(Locale.ROOT), ip);
        MISSES.remove(name.toLowerCase(Locale.ROOT));
    }

    static void clear() {
        CACHE.clear();
        MISSES.clear();
    }

    /** host or host:port or [v6]: an address, not a name. */
    static boolean isIpLiteral(String host) {
        if (host == null || host.isEmpty()) return false;
        if (host.startsWith("[")) return true;
        String h = host;
        int colon = h.indexOf(':');
        if (colon >= 0) h = h.substring(0, colon);
        return h.matches("\\d{1,3}(\\.\\d{1,3}){3}");
    }

    static boolean isPrivateV4(String ip) {
        if (ip == null || !ip.matches("\\d{1,3}(\\.\\d{1,3}){3}")) return false;
        String[] p = ip.split("\\.");
        int a = Integer.parseInt(p[0]), b = Integer.parseInt(p[1]);
        return a == 10 || (a == 172 && b >= 16 && b <= 31) || (a == 192 && b == 168)
                || (a == 169 && b == 254);
    }

    /** [start, end) of the host (without port) in an smb:// address, or null. */
    private static int[] hostSpan(String uri) {
        if (uri == null || !uri.regionMatches(true, 0, "smb://", 0, 6)) return null;
        int start = 6;
        int slash = uri.indexOf('/', start);
        int authEnd = slash < 0 ? uri.length() : slash;
        int at = uri.lastIndexOf('@', authEnd - 1);
        if (at >= start) start = at + 1;
        if (start < uri.length() && uri.charAt(start) == '[') return null; // IPv6 literal
        int end = start;
        while (end < authEnd && uri.charAt(end) != ':') end++;
        return end > start ? new int[]{start, end} : null;
    }

    /** The address with a known name swapped for its IP; else as given.
     *  No network: safe on the main thread. */
    static String toVlc(String uri) {
        int[] s = hostSpan(uri);
        if (s == null) return uri;
        String host = uri.substring(s[0], s[1]);
        if (isIpLiteral(host)) return uri;
        String ip = CACHE.get(host.toLowerCase(Locale.ROOT));
        return ip == null ? uri : uri.substring(0, s[0]) + ip + uri.substring(s[1]);
    }

    /** Like toVlc, but looks an unknown name up first (network: call
     *  off the main thread). A failed name is not asked again this
     *  session until a lookup succeeds. */
    static String ensureForVlc(String uri) {
        int[] s = hostSpan(uri);
        if (s == null) return uri;
        String host = uri.substring(s[0], s[1]);
        String key = host.toLowerCase(Locale.ROOT);
        Lookup l = lookup;
        if (!isIpLiteral(host) && !CACHE.containsKey(key) && !MISSES.containsKey(key) && l != null) {
            String ip = null;
            try { ip = l.ipv4For(host); } catch (Throwable ignored) { /* stays a name */ }
            if (ip != null && isPrivateV4(ip)) remember(host, ip);
            else MISSES.put(key, Boolean.TRUE);
        }
        return toVlc(uri);
    }

    /** An address libVLC returned for a request made as {@code asked}:
     *  if that request's name was swapped for this IP, put the name back. */
    static String fromVlc(String returned, String asked) {
        int[] a = hostSpan(asked), r = hostSpan(returned);
        if (a == null || r == null) return returned;
        String name = asked.substring(a[0], a[1]);
        if (isIpLiteral(name)) return returned;
        String ip = CACHE.get(name.toLowerCase(Locale.ROOT));
        String got = returned.substring(r[0], r[1]);
        if (ip == null || !ip.equals(got)) return returned;
        return returned.substring(0, r[0]) + name + returned.substring(r[1]);
    }
}
