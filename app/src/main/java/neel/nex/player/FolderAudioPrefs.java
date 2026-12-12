package neel.nex.player;

import android.content.Context;

import org.json.JSONObject;

/**
 * v4.0.3 — per-folder audio track memory, the mirror of
 * FolderSubtitlePrefs (which has done the same for subtitles
 * since v1.3).
 *
 * The bug it fixes: subtitles carried forward across a whole
 * folder (pick Japanese subtitles on episode 1 and episode 2
 * in the same folder auto-selects them too) but audio did NOT
 * — audio memory was per-FILE only (see TrackPrefs, v4.0.2),
 * so the next episode in the same folder reverted to the
 * global preferred-language default instead of the audio track
 * the user had just picked. Now picking an audio track in an
 * episode remembers that track's NAME for the episode's folder,
 * so the next episodes in the SAME folder auto-select the
 * same-named audio track — exactly like subtitles already do.
 * Stored as one JSON object in Prefs (same approach as
 * HistoryStore / FolderSubtitlePrefs): folder URI -> track
 * name. Folders are independent by construction — each folder
 * URI is its own key.
 *
 * Sentinel VALUE_OFF means the user picked "Disable track": the next
 * episodes in that folder start with audio off. A stored name that
 * no longer exists in an episode (e.g. the later episodes only
 * have a different audio track) simply does not match — the player
 * falls back to the preferred-language default for that episode,
 * and whatever the user picks then becomes the new preference
 * for the folder.
 */
public class FolderAudioPrefs {
    /** Stored value meaning "audio disabled" for this folder. */
    public static final String VALUE_OFF = "__disabled__";

    /** One lock for every instance (see HistoryStore.LOCK). */
    private static final Object LOCK = new Object();

    private final Prefs prefs;

    public FolderAudioPrefs(Context ctx) { prefs = new Prefs(ctx); }

    private JSONObject load() {
        String raw = prefs.folderAudioJson();
        if (raw == null) raw = "{}";
        try {
            return new JSONObject(raw);
        } catch (Exception e) {
            // Main string unreadable — fall back to the backup (the
            // last known-good store), restored as main, instead of
            // wiping every folder pick. Same rule as TrackPrefs.
            try {
                String bak = prefs.folderAudioJsonBak();
                JSONObject o = new JSONObject(bak);
                prefs.setFolderAudioJson(bak);
                return o;
            } catch (Exception e2) {
                return new JSONObject();
            }
        }
    }

    private void save(JSONObject o) {
        // Back up the last known-good store BEFORE overwriting it.
        String raw = prefs.folderAudioJson();
        if (raw != null && !raw.isEmpty()) prefs.setFolderAudioJsonBak(raw);
        prefs.setFolderAudioJson(o.toString());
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
        synchronized (LOCK) { if (o != null) save(o); }
    }

    /** Stored track name for this folder, VALUE_OFF, or null if the
     *  user never picked an audio track in this folder. */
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
        if (folderUri == null || folderUri.isEmpty()) return;
        if (trackName == null) return;
        try {
            JSONObject all = load();
            all.put(folderUri, trackName);
            save(all);
        } catch (Exception e) { NexLog.survived("save folder audio choice", e); }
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
                prefs.setFolderAudioJsonBak(scrubBackup(prefs.folderAudioJsonBak(), matcher));
                return removed;
            } catch (Exception e) {
                NexLog.survived("purge folder audio prefs", e);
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
