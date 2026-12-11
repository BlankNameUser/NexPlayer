package neel.nex.player;

import android.content.Context;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 4.1: when a file or folder is renamed or moved, everything NexPlayer
 * remembers about it moves with it: resume position + watched state
 * (HistoryStore), per-file audio/subtitle picks (TrackPrefs), the
 * per-folder audio/subtitle memory (FolderAudioPrefs /
 * FolderSubtitlePrefs) and favourites.
 *
 * All of those are keyed by the credentials-stripped URI (a local
 * path, or smb://host/share/path). A FILE moves its one exact key; a
 * FOLDER moves its own key and every key underneath it. Keys are
 * compared without a trailing slash, so "smb://h/s/TV" and
 * "smb://h/s/TV/" are the same folder.
 *
 * Runs on the UI thread after the file operation succeeded; it only
 * rewrites small JSON strings in SharedPreferences.
 */
final class KeyMigrator {
    private KeyMigrator() {}

    static void move(Context ctx, String oldUri, String newUri, boolean isFolder) {
        if (ctx == null || oldUri == null || newUri == null) return;
        String from = norm(oldUri), to = norm(newUri);
        if (from.isEmpty() || to.isEmpty() || from.equals(to)) return;
        Prefs p = new Prefs(ctx);
        try {
            p.setHistoryJson(rekey(p.historyJson(), from, to, isFolder));
            p.setTrackPrefsJson(rekey(p.trackPrefsJson(), from, to, isFolder));
            if (isFolder) {
                p.setFolderAudioJson(rekey(p.folderAudioJson(), from, to, true));
                p.setFolderSubtitleJson(rekey(p.folderSubtitleJson(), from, to, true));
            }
            List<String> favs = p.favorites();
            List<String> out = new ArrayList<>();
            boolean changed = false;
            for (String entry : favs) {
                String uri = Prefs.favoriteUri(entry);
                String moved = map(uri, from, to, true);
                if (moved != null) {
                    int bar = entry.indexOf('|');
                    String title = bar >= 0 ? entry.substring(0, bar) : "";
                    // A renamed favourite folder shows its new name.
                    if (norm(uri).equals(from)) title = lastSegment(to);
                    out.add(title + "|" + moved);
                    changed = true;
                } else {
                    out.add(entry);
                }
            }
            if (changed) p.setFavorites(out);
        } catch (Exception e) {
            NexLog.survived("move remembered keys", e);
        }
    }

    private static String rekey(String raw, String from, String to, boolean isFolder) throws Exception {
        JSONObject in = new JSONObject(raw == null || raw.isEmpty() ? "{}" : raw);
        JSONObject out = new JSONObject();
        Iterator<String> it = in.keys();
        while (it.hasNext()) {
            String k = it.next();
            String moved = map(k, from, to, isFolder);
            out.put(moved != null ? moved : k, in.get(k));
        }
        return out.toString();
    }

    /** New key for k, or null when k is not affected. Keeps k's own
     *  trailing slash style. */
    private static String map(String k, String from, String to, boolean isFolder) {
        if (k == null) return null;
        String nk = norm(k);
        String slash = k.endsWith("/") ? "/" : "";
        if (nk.equals(from)) return to + slash;
        if (isFolder && nk.startsWith(from + "/")) return to + nk.substring(from.length()) + slash;
        return null;
    }

    static String norm(String uri) {
        String u = uri.startsWith("smb://") ? SmbClient.stripCredentials(uri) : uri;
        while (u.length() > 1 && u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u;
    }

    private static String lastSegment(String u) {
        int i = u.lastIndexOf('/');
        String s = i >= 0 ? u.substring(i + 1) : u;
        try { return java.net.URLDecoder.decode(s, "UTF-8"); } catch (Exception e) { return s; }
    }
}
