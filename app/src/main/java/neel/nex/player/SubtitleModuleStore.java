package neel.nex.player;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/** Subtitle Downloader module (test, pre-built): private storage,
 *  path-centric index, sealed API credentials. Downloads live in
 *  files/subtitle_module/<path-key>/ and are remembered for the
 *  exact video path (folder + file, credentials stripped). */
final class SubtitleModuleStore {
    private static final String PREFS = "subtitle_module";
    private static final String K_API = "api_key_sealed";
    private static final String K_USER = "username";
    private static final String K_PASS = "password_sealed";
    private static final String K_LANG = "language";
    private static final String K_INDEX = "downloads_json";
    private static final String K_TOKEN = "token_sealed";

    static final class Entry {
        String pathKey = "", videoTitle = "", folder = "", fileName = "";
        String localPath = "", language = "", release = "";
        long downloadedAt = 0; boolean selected = false;
    }

    private final Context ctx;
    private final SharedPreferences sp;

    SubtitleModuleStore(Context c) {
        ctx = c.getApplicationContext();
        sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    boolean moduleEnabled() { return new Prefs(ctx).modulesTabShown(); }

    String apiKey() { return SecretStore.reveal(sp.getString(K_API, "")); }
    String username() { return sp.getString(K_USER, ""); }
    String password() { return SecretStore.reveal(sp.getString(K_PASS, "")); }
    String language() { String v = sp.getString(K_LANG, "en"); return v == null || v.isEmpty() ? "en" : v; }
    String token() { return SecretStore.reveal(sp.getString(K_TOKEN, "")); }

    /** Returns false if sealing failed (never store plaintext). */
    boolean saveSettings(String api, String user, String pass, String lang) {
        String sealedApi = SecretStore.seal(api == null ? "" : api.trim());
        String sealedPass = SecretStore.seal(pass == null ? "" : pass);
        if (sealedApi == null || sealedPass == null) return false;
        sp.edit().putString(K_API, sealedApi)
                .putString(K_USER, user == null ? "" : user.trim())
                .putString(K_PASS, sealedPass)
                .putString(K_LANG, lang == null || lang.isEmpty() ? "en" : lang)
                .remove(K_TOKEN).apply();
        return true;
    }

    void saveToken(String t) {
        String s = SecretStore.seal(t == null ? "" : t);
        if (s != null) sp.edit().putString(K_TOKEN, s).apply();
    }
    void clearToken() { sp.edit().remove(K_TOKEN).apply(); }

    /** Modules toggle OFF: every module effect/setting removed.
     *  Downloaded files are kept on disk (never silently deleted)
     *  but become inert: no player button, no auto-attach, no
     *  settings, selection cleared. Management Clean all deletes. */
    static void onModulesDisabled(Context c) {
        SharedPreferences p = c.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        // Keep only the download index so files stay manageable
        // after re-enable; wipe credentials, language, token and
        // every selected flag (the playback effect).
        try {
            JSONArray a = new JSONArray(p.getString(K_INDEX, "[]"));
            for (int i = 0; i < a.length(); i++) a.getJSONObject(i).put("selected", false);
            p.edit().clear().putString(K_INDEX, a.toString()).apply();
        } catch (Exception e) {
            p.edit().clear().apply();
        }
    }

    static String pathKey(String folderUri, String playUri) {
        String clean = SmbClient.stripCredentials(playUri == null ? "" : playUri);
        String folder = SmbClient.stripCredentials(folderUri == null ? "" : folderUri);
        return sha256(folder + "\n" + clean);
    }

    static String sha256(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256")
                    .digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (byte x : d) b.append(String.format("%02x", x));
            return b.toString();
        } catch (Exception e) { return Integer.toHexString(s.hashCode()); }
    }

    File dirFor(String pathKey) {
        File d = new File(new File(ctx.getFilesDir(), "subtitle_module"), pathKey);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    synchronized List<Entry> entries() {
        List<Entry> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp.getString(K_INDEX, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Entry e = new Entry();
                e.pathKey = o.optString("pathKey"); e.videoTitle = o.optString("videoTitle");
                e.folder = o.optString("folder"); e.fileName = o.optString("fileName");
                e.localPath = o.optString("localPath"); e.language = o.optString("language");
                e.release = o.optString("release"); e.downloadedAt = o.optLong("downloadedAt");
                e.selected = o.optBoolean("selected");
                if (new File(e.localPath).isFile()) out.add(e);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private synchronized void writeIndex(List<Entry> list) {
        JSONArray a = new JSONArray();
        try {
            for (Entry e : list) {
                JSONObject o = new JSONObject();
                o.put("pathKey", e.pathKey); o.put("videoTitle", e.videoTitle);
                o.put("folder", e.folder); o.put("fileName", e.fileName);
                o.put("localPath", e.localPath); o.put("language", e.language);
                o.put("release", e.release); o.put("downloadedAt", e.downloadedAt);
                o.put("selected", e.selected);
                a.put(o);
            }
        } catch (Exception ignored) {}
        sp.edit().putString(K_INDEX, a.toString()).apply();
    }

    synchronized Entry addDownload(String pathKey, String videoTitle, String folder,
                                   String fileName, File local, String lang, String release) {
        List<Entry> list = entries();
        Entry found = null;
        for (Entry e : list) {
            if (e.pathKey.equals(pathKey)) e.selected = false;
            if (e.localPath.equals(local.getAbsolutePath())) found = e;
        }
        if (found == null) { found = new Entry(); list.add(found); }
        found.pathKey = pathKey; found.videoTitle = videoTitle; found.folder = folder;
        found.fileName = fileName; found.localPath = local.getAbsolutePath();
        found.language = lang; found.release = release;
        found.downloadedAt = System.currentTimeMillis(); found.selected = true;
        writeIndex(list);
        return found;
    }

    synchronized List<Entry> forPath(String pathKey) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries()) if (e.pathKey.equals(pathKey)) out.add(e);
        return out;
    }

    synchronized int deleteEntries(List<Entry> victims) {
        List<Entry> list = entries(); int n = 0;
        for (Entry v : victims) {
            try { if (new File(v.localPath).delete()) n++; } catch (Exception ignored) {}
            list.removeIf(e -> e.localPath.equals(v.localPath));
        }
        writeIndex(list);
        return n;
    }

    synchronized int cleanAll() {
        List<Entry> list = entries();
        int n = deleteEntries(new ArrayList<>(list));
        try {
            File root = new File(ctx.getFilesDir(), "subtitle_module");
            deleteTree(root);
        } catch (Exception ignored) {}
        writeIndex(new ArrayList<>());
        return n;
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    long totalBytes() {
        long t = 0;
        for (Entry e : entries()) t += new File(e.localPath).length();
        return t;
    }
}
