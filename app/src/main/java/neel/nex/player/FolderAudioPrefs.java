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

    private final Prefs prefs;

    public FolderAudioPrefs(Context ctx) { prefs = new Prefs(ctx); }

    private JSONObject load() {
        String raw = prefs.folderAudioJson();
        if (raw == null) raw = "{}";
        try {
            return new JSONObject(raw);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private void save(JSONObject o) {
        prefs.setFolderAudioJson(o.toString());
    }

    /** Stored track name for this folder, VALUE_OFF, or null if the
     *  user never picked an audio track in this folder. */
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
        } catch (Exception e) { NexLog.survived("save folder audio choice", e); }
    }
}
