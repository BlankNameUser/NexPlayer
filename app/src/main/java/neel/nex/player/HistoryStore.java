package neel.nex.player;

import android.content.Context;

import org.json.JSONObject;

import java.util.List;

/**
 * Watch history + resume, stored as JSON in Prefs.
 * Resume rule (spec): remember the last stopped second, UNLESS the stop was
 * inside the last 3 minutes of the video — then the video counts as finished.
 */
public class HistoryStore {
    private static final long FINISH_TAIL_MS = 3L * 60 * 1000;

    private final Prefs prefs;

    public HistoryStore(Context ctx) { prefs = new Prefs(ctx); }

    private JSONObject load() {
        try { return new JSONObject(prefs.historyJson()); } catch (Exception e) { return new JSONObject(); }
    }

    private void save(JSONObject o) { prefs.setHistoryJson(o.toString()); }

    /** Save a playback position. Marks watched if inside the last 3 minutes. */
    public synchronized void savePosition(String uri, long positionMs, long durationMs) {
        if (uri == null || durationMs <= 0 || positionMs < 0) return;
        try {
            JSONObject all = load();
            JSONObject e = new JSONObject();
            e.put("pos", positionMs);
            e.put("dur", durationMs);
            e.put("watched", positionMs >= durationMs - FINISH_TAIL_MS);
            e.put("updated", System.currentTimeMillis());
            all.put(uri, e);
            save(all);
        } catch (Exception ignored) {}
    }

    /** Resume position in ms, or -1 if none / finished. */
    public synchronized long resumePosition(String uri) {
        try {
            JSONObject e = load().optJSONObject(uri);
            if (e == null) return -1;
            if (e.optBoolean("watched", false)) return -1;
            long pos = e.optLong("pos", -1);
            long dur = e.optLong("dur", 0);
            if (pos <= 0) return -1;
            if (dur > 0 && pos >= dur - FINISH_TAIL_MS) return -1;
            return pos;
        } catch (Exception e) { return -1; }
    }

    public synchronized boolean isWatched(String uri) {
        JSONObject e = load().optJSONObject(uri);
        return e != null && e.optBoolean("watched", false);
    }

    /**
     * Next episode to highlight when reopening a folder: the first unwatched
     * video after the last watched one. E.g. Ep 6 watched -> highlight Ep 7.
     * Returns the index in the list, or -1 if nothing to highlight.
     */
    public synchronized int nextUnwatchedIndex(List<MediaItem> items) {
        int lastWatched = -1;
        for (int i = 0; i < items.size(); i++) {
            MediaItem it = items.get(i);
            if (!it.isDirectory && it.isVideo() && isWatched(it.uri)) lastWatched = i;
        }
        for (int i = lastWatched + 1; i < items.size(); i++) {
            MediaItem it = items.get(i);
            if (!it.isDirectory && it.isVideo()) return i;
        }
        return -1;
    }
}
