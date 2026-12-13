package neel.nex.player;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Update check against the GitHub latest-release API (no auth),
 *  shared by the manual About check and the 4.5.3 daily check.
 *  A successful daily check records the local day and, when a newer
 *  release exists, the waiting update for the red dot and dialog.
 *  A failed check (no internet, GitHub unreachable) records
 *  nothing, so the next launch the same day retries — postponed,
 *  never an error dialog for the background check. */
final class UpdateChecker {
    static final String LATEST_RELEASE_API =
            "https://api.github.com/repos/BlankNameUser/NexPlayer/releases/latest";
    static final String RELEASES_PAGE =
            "https://github.com/BlankNameUser/NexPlayer/releases/latest";

    static final class Result {
        boolean ok;
        String tag;
        String releaseUrl;
        String changelog;
        String apkName;
        String apkUrl;
        long apkSize;
    }

    /** One daily fetch at a time (Home can be recreated while a
     *  slow check is still running). */
    private static final java.util.concurrent.atomic.AtomicBoolean DAILY_IN_FLIGHT =
            new java.util.concurrent.atomic.AtomicBoolean();

    private UpdateChecker() {}

    static String currentVersion(Context ctx) {
        String v = BuildConfig.VERSION_NAME;
        if (v == null || v.isEmpty()) {
            try {
                v = ctx.getPackageManager()
                        .getPackageInfo(ctx.getPackageName(), 0).versionName;
            } catch (Exception ignored) {}
        }
        return v == null ? "" : v;
    }

    /** True when a stored waiting update is newer than installed. */
    static boolean updateWaiting(Context ctx) {
        String tag = new Prefs(ctx).updateTag();
        return !tag.isEmpty()
                && compareVersions(tag, currentVersion(ctx)) > 0;
    }

    /** First-launch-of-the-day check. Safe to call on every launch:
     *  a day already checked successfully is skipped, and failure
     *  leaves the day unmarked so a later launch retries. */
    static void maybeDailyCheck(final Context ctx) {
        final Context app = ctx.getApplicationContext();
        final String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US)
                .format(new Date());
        Prefs prefs = new Prefs(app);
        if (today.equals(prefs.updateCheckDay())) {
            // Installed version caught up (e.g. just updated): the
            // red dot clears even without a fresh check.
            if (!prefs.updateTag().isEmpty() && !updateWaiting(app)) {
                prefs.clearUpdateAvailable();
            }
            return;
        }
        if (!DAILY_IN_FLIGHT.compareAndSet(false, true)) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Result r = fetch(currentVersion(app));
                    if (!r.ok) return; // postponed to a later launch
                    Prefs p = new Prefs(app);
                    p.setUpdateCheckDay(today);
                    if (compareVersions(r.tag, currentVersion(app)) > 0) {
                        p.saveUpdateAvailable(r.tag, r.releaseUrl, r.changelog,
                                r.apkName, r.apkUrl, r.apkSize);
                    } else {
                        p.clearUpdateAvailable();
                    }
                } finally {
                    DAILY_IN_FLIGHT.set(false);
                }
            }
        }, "daily-update-check").start();
    }

    /** Synchronous fetch; call off the UI thread. */
    static Result fetch(String versionName) {
        Result r = new Result();
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(LATEST_RELEASE_API).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent", "NexPlayer/" + versionName);
            if (conn.getResponseCode() == HttpURLConnection.HTTP_OK) {
                JSONObject json = new JSONObject(readAll(conn.getInputStream()));
                String tag = json.optString("tag_name", null);
                r.tag = tag == null ? null : tag.trim();
                r.releaseUrl = json.optString("html_url", null);
                r.changelog = json.optString("body", null);
                JSONArray assets = json.optJSONArray("assets");
                int bestScore = -1;
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.optJSONObject(i);
                        if (a == null) continue;
                        String name = a.optString("name", "");
                        String url = a.optString("browser_download_url", "");
                        if (!name.toLowerCase(Locale.US).endsWith(".apk")) continue;
                        if (!url.startsWith("https://")) continue;
                        int score = apkAssetScore(name, r.tag);
                        if (score > bestScore) {
                            bestScore = score;
                            r.apkName = name;
                            r.apkUrl = url;
                            r.apkSize = a.optLong("size", 0);
                        }
                    }
                }
                r.ok = r.tag != null && !r.tag.isEmpty();
            }
        } catch (Exception ignored) {
            r.ok = false;
        } finally {
            if (conn != null) conn.disconnect();
        }
        return r;
    }

    private static String readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0 && out.size() < 2 * 1024 * 1024) {
            out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    /** Numeric version compare: "v4.2" &gt; "4.1.0", "4.10" &gt; "4.9".
     *  Leading v stripped, missing parts count as 0, any non-numeric
     *  suffix on a part (e.g. "-beta") is ignored. */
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
            for (int j = 0; j < raw[i].length(); j++) {
                char c = raw[i].charAt(j);
                if (c < '0' || c > '9') break;
                value = value * 10 + (c - '0');
            }
            parts[i] = value;
        }
        return parts;
    }

    /** Prefer the phone APK when a release carries several assets. */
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

    /** Release notes as clean plain text: markdown markers removed,
     *  line breaks and list structure kept, length capped. */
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

    static String safeFileName(String name) {
        String n = name == null ? "NexPlayer.apk" : name.trim();
        n = n.replace('/', '_').replace('\\', '_');
        if (n.isEmpty() || n.equals(".") || n.equals("..")) n = "NexPlayer.apk";
        if (!n.toLowerCase(Locale.US).endsWith(".apk")) n += ".apk";
        return n;
    }

    static String formatSize(long bytes) {
        if (bytes >= 1024L * 1024L) {
            return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        }
        if (bytes >= 1024L) {
            return String.format(Locale.US, "%.0f KB", bytes / 1024.0);
        }
        return bytes + " B";
    }
}
