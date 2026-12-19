package neel.nex.player.modules.updates;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** GitHub latest-release check (no auth). Ported from the 5.0 app's
 *  UpdateChecker. HTTPS only; an APK asset is only taken from an
 *  https:// download URL. */
final class UpdateCheck {
    private UpdateCheck() {}
    static final String API =
            "https://api.github.com/repos/BlankNameUser/NexPlayer/releases/latest";
    static final String RELEASES_PAGE =
            "https://github.com/BlankNameUser/NexPlayer/releases/latest";
    private static final String UA = "NexPlayer-Updates/1.0.1";

    static final class Result {
        boolean ok;
        String tag;
        String releaseUrl;
        String changelog;
        String apkName;
        String apkUrl;
        long apkSize;
    }

    /** Synchronous; call off the UI thread. */
    static Result fetch(String versionName) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(API).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent", UA + " (NexPlayer " + versionName + ")");
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) return new Result();
            return parse(readAll(conn.getInputStream()));
        } catch (Exception | Error e) {
            return new Result();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Release JSON to a Result. ok = a tag was present. */
    static Result parse(String json) {
        Result r = new Result();
        try {
            JSONObject o = new JSONObject(json);
            String tag = o.optString("tag_name", "");
            r.tag = tag.trim();
            r.releaseUrl = o.optString("html_url", "");
            r.changelog = o.optString("body", "");
            JSONArray assets = o.optJSONArray("assets");
            int best = Integer.MIN_VALUE;
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a == null) continue;
                    String name = a.optString("name", "");
                    String url = a.optString("browser_download_url", "");
                    if (!name.toLowerCase(Locale.US).endsWith(".apk")) continue;
                    if (!url.startsWith("https://")) continue;
                    int score = apkAssetScore(name, r.tag);
                    if (score > best) {
                        best = score;
                        r.apkName = name;
                        r.apkUrl = url;
                        r.apkSize = Math.max(0, a.optLong("size", 0));
                    }
                }
            }
            r.ok = !r.tag.isEmpty();
        } catch (Exception e) {
            r.ok = false;
        }
        return r;
    }

    private static String readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0 && out.size() < 2 * 1024 * 1024) out.write(buf, 0, n);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    /** Numeric compare: "v4.2" > "4.1.0", "4.10" > "4.9". Leading v
     *  stripped, missing parts are 0, a non-numeric suffix is ignored. */
    static int compareVersions(String a, String b) {
        int[] pa = versionParts(a);
        int[] pb = versionParts(b);
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int x = i < pa.length ? pa[i] : 0;
            int y = i < pb.length ? pb[i] : 0;
            if (x != y) return x < y ? -1 : 1;
        }
        return 0;
    }

    private static int[] versionParts(String v) {
        if (v == null) return new int[0];
        String s = v.trim();
        if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1);
        String[] raw = s.split("[.\\-_+]");
        int[] parts = new int[raw.length];
        for (int i = 0; i < raw.length; i++) {
            int value = 0;
            for (int j = 0; j < raw[i].length() && j < 9; j++) {
                char c = raw[i].charAt(j);
                if (c < '0' || c > '9') break;
                value = value * 10 + (c - '0');
            }
            parts[i] = value;
        }
        return parts;
    }

    /** Prefer the phone APK when a release carries several. */
    private static int apkAssetScore(String name, String tag) {
        String n = name.toLowerCase(Locale.US);
        int score = 0;
        if (tag != null) {
            String v = tag.trim().toLowerCase(Locale.US);
            if (v.startsWith("v")) v = v.substring(1);
            if (!v.isEmpty() && n.contains(v)) score += 4;
        }
        if (n.contains("phone")) score += 2;
        if (n.contains("nexplayer")) score += 1;
        if (n.contains("tv")) score -= 3;
        return score;
    }

    /** Release notes as plain text: markdown markers removed, list
     *  structure kept, length capped. */
    static String cleanChangelog(String body) {
        if (body == null) return "";
        String s = body.replace("\r\n", "\n").replace('\r', '\n');
        if (s.length() > 20000) s = s.substring(0, 20000);
        s = s.replaceAll("!\\[[^\\]]*\\]\\([^)]*\\)", "");
        s = s.replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1");
        s = s.replaceAll("<[^>]+>", "");
        StringBuilder out = new StringBuilder();
        for (String line : s.split("\n", -1)) {
            String t = line.trim();
            if (t.matches("(-{3,}|\\*{3,}|_{3,})")) continue;
            t = t.replaceAll("^#{1,6}\\s*", "");
            t = t.replaceAll("^>\\s?", "");
            t = t.replaceAll("^[-*+]\\s+\\[[ xX]\\]\\s+", "\u2022 ");
            t = t.replaceAll("^[-*+]\\s+", "\u2022 ");
            t = t.replace("**", "").replace("__", "").replace("`", "");
            out.append(t).append("\n");
        }
        return out.toString().replaceAll("\n{3,}", "\n\n").trim();
    }

    /** A file name safe for files/updates: no path parts, ends in .apk. */
    static String safeFileName(String name) {
        String n = name == null ? "" : name.trim();
        n = n.replaceAll("[^A-Za-z0-9._-]", "_");
        if (n.isEmpty() || n.matches("\\.+")) n = "NexPlayer.apk";
        if (n.length() > 100) n = n.substring(n.length() - 100);
        if (!n.toLowerCase(Locale.US).endsWith(".apk")) n += ".apk";
        return n;
    }

    static String formatSize(long bytes) {
        if (bytes >= 1024L * 1024L) return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        if (bytes >= 1024L) return String.format(Locale.US, "%.0f KB", bytes / 1024.0);
        return bytes + " B";
    }
}
