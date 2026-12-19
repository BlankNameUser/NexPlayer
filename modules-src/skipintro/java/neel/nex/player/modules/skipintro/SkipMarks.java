package neel.nex.player.modules.skipintro;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** The skip times saved for one folder (one show or season), plus the
 *  pure helpers around them: folder of a file URI, folder key, display
 *  name, JSON, and m:ss time text. Times are ms; -1 means unset. */
final class SkipMarks {
    /** Shortest intro that counts as marked. */
    static final long MIN_INTRO_MS = 5000;

    String name = "", folder = "";
    long startMs = -1, endMs = -1, creditsMs = -1;
    boolean auto = true;

    boolean introReady() {
        return startMs >= 0 && endMs >= startMs + MIN_INTRO_MS;
    }

    boolean creditsReady() {
        return creditsMs >= 0;
    }

    boolean isEmpty() {
        return startMs < 0 && endMs < 0 && creditsMs < 0;
    }

    /** "Intro 1:05–2:35 · Credits 21:40"; unset parts left out. */
    String summary() {
        StringBuilder b = new StringBuilder();
        if (startMs >= 0 || endMs >= 0) {
            b.append("Intro ").append(formatTime(startMs)).append('\u2013')
                    .append(formatTime(endMs));
        }
        if (creditsMs >= 0) {
            if (b.length() > 0) b.append(" \u00B7 ");
            b.append("Credits ").append(formatTime(creditsMs));
        }
        return b.length() == 0 ? "No times saved" : b.toString();
    }

    /** The folder of a (host-sanitized) file URI: everything before the
     *  last "/". "" when there is none past the scheme's "://", and for
     *  content:// URIs (no real folder). */
    static String folderOf(String uri) {
        if (uri == null) return "";
        // "Open with" files: a content:// path is a provider id, not a
        // folder, so unrelated videos would share one marker set.
        if (uri.regionMatches(true, 0, "content:", 0, 8)) return "";
        String u = uri;
        int cut = u.indexOf('?');
        int hash = u.indexOf('#');
        if (hash >= 0 && (cut < 0 || hash < cut)) cut = hash;
        if (cut >= 0) u = u.substring(0, cut);
        if (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        int slash = u.lastIndexOf('/');
        if (slash < 0) return "";
        int scheme = u.indexOf("://");
        if (scheme >= 0 && slash < scheme + 3) return "";
        return u.substring(0, slash);
    }

    /** Last segment of the folder, URL-decoded ("+" kept). */
    static String displayName(String folder) {
        if (folder == null || folder.isEmpty()) return "Unknown folder";
        String seg = folder.substring(folder.lastIndexOf('/') + 1);
        if (seg.isEmpty()) return "Unknown folder";
        try {
            return java.net.URLDecoder.decode(seg.replace("+", "%2B"), "UTF-8");
        } catch (Exception e) {
            return seg;
        }
    }

    /** Lowercase hex SHA-256 of the folder string: the storage key. */
    static String key(String folder) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256")
                    .digest((folder == null ? "" : folder).getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder(64);
            for (byte x : d) b.append(String.format("%02x", x & 0xff));
            return b.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    String toJson() {
        try {
            JSONObject o = new JSONObject();
            o.put("name", name == null ? "" : name);
            o.put("folder", folder == null ? "" : folder);
            o.put("start", startMs);
            o.put("end", endMs);
            o.put("credits", creditsMs);
            o.put("auto", auto);
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    /** null for null/blank/non-JSON text or a missing folder. */
    static SkipMarks fromJson(String s) {
        if (s == null || s.trim().isEmpty()) return null;
        try {
            JSONObject o = new JSONObject(s);
            String folder = o.optString("folder", "");
            if (folder.isEmpty()) return null;
            SkipMarks m = new SkipMarks();
            m.folder = folder;
            m.name = o.optString("name", "");
            m.startMs = o.optLong("start", -1);
            m.endMs = o.optLong("end", -1);
            m.creditsMs = o.optLong("credits", -1);
            m.auto = o.optBoolean("auto", true);
            return m;
        } catch (Exception e) {
            return null;
        }
    }

    /** m:ss under an hour, h:mm:ss from an hour; "—" when unset. */
    static String formatTime(long ms) {
        if (ms < 0) return "\u2014";
        long t = ms / 1000;
        long h = t / 3600, mi = (t % 3600) / 60, s = t % 60;
        if (h > 0) return String.format(java.util.Locale.US, "%d:%02d:%02d", h, mi, s);
        return String.format(java.util.Locale.US, "%d:%02d", mi, s);
    }

    /** ss, m:ss or h:mm:ss; parts after a colon must be under 60.
     *  -1 when blank or invalid. */
    static long parseTime(String s) {
        if (s == null) return -1;
        String t = s.trim();
        if (t.isEmpty() || !t.matches("\\d{1,6}(:\\d{1,2}){0,2}")) return -1;
        String[] p = t.split(":");
        long total = 0;
        for (int i = 0; i < p.length; i++) {
            long v = Long.parseLong(p[i]);
            if (i > 0 && v >= 60) return -1;
            total = total * 60 + v;
        }
        return total * 1000;
    }
}
