package neel.nex.player;

import android.content.Context;

import org.json.JSONObject;

/**
 * v1.3 (TV only) — per-folder subtitle track memory.
 *
 * When the user manually picks a subtitle track in an episode, that
 * track's NAME is remembered for the episode's folder, so the next
 * episodes in the SAME folder auto-select the same-named track.
 * Nothing is hardcoded: the folder is whatever folder URI the player
 * was opened from at runtime, and the track is whatever name the user
 * picked (any language, any label).
 * Stored as one JSON object in Prefs (same approach as HistoryStore):
 * folder URI -> track name. Folders are independent by construction —
 * each folder URI is its own key.
 *
 * Sentinel VALUE_OFF means the user picked "Disable track": the next
 * episodes in that folder start with subtitles off. A stored name that
 * no longer exists in an episode (e.g. the later episodes only go up
 * to a different track) simply does not match — the player falls back
 * to the preferred-language default for that episode, and whatever
 * the user picks then becomes the new preference for the folder.
 */
public class FolderSubtitlePrefs {
    /** Stored value meaning "subtitles disabled" for this folder. */
    public static final String VALUE_OFF = "__disabled__";

    /** One lock for every instance (see HistoryStore.LOCK). */
    private static final Object LOCK = new Object();

    private final Prefs prefs;

    public FolderSubtitlePrefs(Context ctx) { prefs = new Prefs(ctx); }

    private JSONObject load() {
        String raw = prefs.folderSubtitleJson();
        if (raw == null) raw = "{}";
        try {
            return new JSONObject(raw);
        } catch (Exception e) {
            // Main string unreadable — fall back to the backup (the
            // last known-good store), restored as main, instead of
            // wiping every folder pick. Same rule as TrackPrefs.
            try {
                String bak = prefs.folderSubtitleJsonBak();
                JSONObject o = new JSONObject(bak);
                prefs.setFolderSubtitleJson(bak);
                return o;
            } catch (Exception e2) {
                return new JSONObject();
            }
        }
    }

    private JSONObject loadTs() {
        try {
            return new JSONObject(prefs.folderSubtitleJsonTs());
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private void save(JSONObject o) { save(o, loadTs()); }

    private void save(JSONObject o, JSONObject ts) {
        // Cap at 1,000 entries, oldest first by the sidecar
        // use-times; the sidecar is pruned with the store (no
        // stamp survives for a key that is gone). The main/backup
        // format (folder URI -> track name) is unchanged.
        JsonBackupChunk.pruneObjectByTimestamp(
                o, ts, JsonBackupChunk.MAX_ENTRIES);
        // Back up the last known-good store BEFORE overwriting it,
        // only if it still parses as a JSON object — a corrupt
        // main must not overwrite a good backup. With hidden-folder
        // privacy on, hidden keys are stripped from the backup
        // copy as well, so they cannot resurface from it.
        String candidate = JsonBackupChunk.backupCandidateObject(
                prefs.folderSubtitleJson());
        if (candidate != null) {
            if (prefs.hiddenFoldersPrivate()) {
                try {
                    candidate = stripHidden(
                            new JSONObject(candidate)).toString();
                } catch (Exception e) {
                    candidate = "{}";
                }
            }
            prefs.setFolderSubtitleJsonBak(candidate);
        }
        prefs.setFolderSubtitleJsonTs(ts.toString());
        prefs.setFolderSubtitleJson(o.toString());
    }

    /** KeyMigrator only: deep copy + whole-store write through
     *  save(), so the backup holds for a rename/move rewrite. */
    JSONObject loadCopy() {
        synchronized (LOCK) {
            try { return new JSONObject(load().toString()); }
            catch (Exception e) { return new JSONObject(); }
        }
    }

    void replaceAll(JSONObject o) {
        synchronized (LOCK) { if (o != null) save(stripHidden(o)); }
    }

    /** 4.5.2: with hidden-folder privacy on, hidden keys never enter
     *  the store — not by playback, not by mark-watched, not by a
     *  rename/move rewrite landing in a dot folder. */
    private boolean recordBlocked(String key) {
        return prefs.hiddenFoldersPrivate() && HiddenPaths.isHidden(key);
    }

    private JSONObject stripHidden(JSONObject o) {
        if (!prefs.hiddenFoldersPrivate() || o == null) return o;
        java.util.List<String> drop = new java.util.ArrayList<>();
        java.util.Iterator<String> it = o.keys();
        while (it.hasNext()) { String k = it.next(); if (HiddenPaths.isHidden(k)) drop.add(k); }
        for (String k : drop) o.remove(k);
        return o;
    }

    /** Stored track name for this folder, VALUE_OFF, or null if the
     *  user never picked a subtitle track in this folder. */
    public String get(String folderUri) {
        synchronized (LOCK) {
        if (folderUri == null || folderUri.isEmpty()) return null;
        try {
            return load().optString(folderUri, null);
        } catch (Exception e) {
            return null;
        }
            }
    }

    /** Remember a track name (or VALUE_OFF) for this folder. */
    public void set(String folderUri, String trackName) {
        synchronized (LOCK) {
        if (folderUri == null || folderUri.isEmpty() || recordBlocked(folderUri)) return;
        if (trackName == null) return;
        try {
            JSONObject all = load();
            all.put(folderUri, trackName);
            JSONObject ts = loadTs();
            JsonBackupChunk.touchTimestamp(
                    ts, folderUri, System.currentTimeMillis());
            save(all, ts);
        } catch (Exception e) { NexLog.survived("save folder subtitle choice", e); }
            }
    }

    /** 4.5.0: drop every entry whose key matches (forget-a-server
     *  total wipe, see DataWipe) in one load/save through save(),
     *  so locking and the backup-before-overwrite hold exactly as
     *  for a track pick. The backup is scrubbed of the same keys
     *  afterwards — save() backs up the pre-purge string, and a
     *  purged entry must never resurrect from that copy.
     *  Returns entries removed. */
    public int purgeMatching(DataWipe.KeyMatcher matcher) {
        synchronized (LOCK) {
            if (matcher == null) return 0;
            try {
                JSONObject all = load();
                int removed = removeMatching(all, matcher);
                save(all);
                prefs.setFolderSubtitleJsonBak(scrubBackup(prefs.folderSubtitleJsonBak(), matcher));
                // Scrub the sidecar use-times of the same keys
                // (save() already pruned stamps for keys no longer
                // in the store; this also covers a stamp whose key
                // only existed there). This is the forget-a-server
                // and hidden-folder-privacy path, so no purged URI
                // may linger in any copy.
                JSONObject ts = loadTs();
                JsonBackupChunk.removeObjectKeys(ts, matcher);
                prefs.setFolderSubtitleJsonTs(ts.toString());
                return removed;
            } catch (Exception e) {
                NexLog.survived("purge folder subtitle prefs", e);
                return 0;
            }
        }
    }

    private static int removeMatching(JSONObject all, DataWipe.KeyMatcher matcher) {
        java.util.List<String> drop = new java.util.ArrayList<>();
        java.util.Iterator<String> it = all.keys();
        while (it.hasNext()) {
            String k = it.next();
            if (matcher.matches(k)) drop.add(k);
        }
        for (String k : drop) all.remove(k);
        return drop.size();
    }

    private static String scrubBackup(String bak, DataWipe.KeyMatcher matcher) {
        try {
            JSONObject o = new JSONObject(bak == null ? "{}" : bak);
            removeMatching(o, matcher);
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

}
