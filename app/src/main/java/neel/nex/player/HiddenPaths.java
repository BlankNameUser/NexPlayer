package neel.nex.player;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 4.5.2 — hidden (dot) path detection for the "Keep hidden folders
 * private" setting. Pure string work, no filesystem access: a path
 * is hidden when any path segment starts with a dot (".hidden",
 * ".thumbs", a dot share, a dot file). "." and ".." navigation
 * segments are not hidden folders. Scheme and authority (host,
 * credentials, content provider) never count; percent-encoded
 * segments are decoded for detection only, so "%2Ehidden" and
 * ".hidden%20name" are seen for what they are. Query and fragment
 * are ignored. No .nomedia filesystem checks — dot segments only.
 */
final class HiddenPaths {
    private HiddenPaths() {}

    static boolean isHidden(String uri) {
        if (uri == null) return false;
        String s = uri.trim();
        if (s.isEmpty()) return false;
        int hash = s.indexOf('#');
        if (hash >= 0) s = s.substring(0, hash);
        int query = s.indexOf('?');
        if (query >= 0) s = s.substring(0, query);

        String path = s;
        int scheme = s.indexOf("://");
        if (scheme >= 0) {
            String rest = s.substring(scheme + 3);
            int slash = rest.indexOf('/');
            if (slash < 0) return false; // authority only, no path
            path = rest.substring(slash + 1);
        } else if (s.startsWith("file:")) {
            path = s.substring(5);
        }
        // Windows-style separators never occur in stored keys, but a
        // stray backslash must not hide a dot segment either.
        path = path.replace('\\', '/');
        for (String raw : path.split("/")) {
            if (raw.isEmpty()) continue;
            // Decode, then re-split: "%2e.hidden", "a%2f.hidden"
            // and "%252ehidden"-style encodings must not smuggle
            // a dot segment past the check.
            String seg = percentDecode(percentDecode(raw));
            for (String sub : seg.replace('\\', '/').split("/")) {
                if (sub.startsWith(".") && !sub.equals(".") && !sub.equals("..")) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Items with hidden paths removed (order preserved). */
    static List<MediaItem> filterOut(List<MediaItem> items) {
        List<MediaItem> out = new ArrayList<>();
        if (items == null) return out;
        for (MediaItem it : items) {
            if (it != null && !isHidden(it.uri)) out.add(it);
        }
        return out;
    }

    /** UTF-8 percent-decoding for detection only. A bare or invalid
     *  "%" stays literal; "+" is a literal plus in a path segment,
     *  never a space. */
    private static String percentDecode(String s) {
        if (s.indexOf('%') < 0) return s;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(s.length());
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()) {
                int hi = Character.digit(s.charAt(i + 1), 16);
                int lo = Character.digit(s.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    bytes.write((hi << 4) + lo);
                    i += 3;
                    continue;
                }
            }
            byte[] b = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
            bytes.write(b, 0, b.length);
            i++;
        }
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }
}
