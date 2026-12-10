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

    private final Prefs prefs;

    public FolderSubtitlePrefs(Context ctx) { prefs = new Prefs(ctx); }

    private JSONObject load() {
        String raw = prefs.folderSubtitleJson();
        if (raw == null) raw = "{}";
        try {
            return new JSONObject(raw);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private void save(JSONObject o) {
        prefs.setFolderSubtitleJson(o.toString());
    }

    /** Stored track name for this folder, VALUE_OFF, or null if the
     *  user never picked a subtitle track in this folder. */
    public synchronized String get(String folderUri) {
        if (folderUri == null || folderUri.isEmpty()) return null;
        try {
            return load().optString(folderUri, null);
        } catch (Exception e) {
            return null;
        }
    }

    /** Remember a track name (or VALUE_OFF) for this folder. */
    public synchronized void set(String folderUri, String trackName) {
        if (folderUri == null || folderUri.isEmpty()) return;
        if (trackName == null) return;
        try {
            JSONObject all = load();
            all.put(folderUri, trackName);
            save(all);
        } catch (Exception e) { NexLog.survived("save folder subtitle choice", e); }
    }
}
