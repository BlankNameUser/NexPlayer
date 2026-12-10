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

    /** v3.5.4 hotfix #2: the history is capped so it can never grow
     *  forever. Before this, history_json was one unbounded JSON
     *  string in SharedPreferences — every video ever played added
     *  an entry, every save rewrote the whole string, every load
     *  re-parsed it, and one corrupt string wiped every resume
     *  position at once. 1,000 entries is years of watching and
     *  still a small string (~150 KB); the oldest entries, by
     *  "updated" timestamp, are dropped on save. The just-saved
     *  entry is always the newest, so it is never pruned. This
     *  also trims a history that is already over the cap the
     *  first time anything is saved after the update. */
    private static final int MAX_ENTRIES = 1000;

    private final Prefs prefs;

    /** v1.0 FINAL — in-memory cache of the history JSON. Before this,
     *  EVERY resumePosition/isWatched/nextUnwatchedIndex call re-read
     *  the whole JSON string from SharedPreferences and re-parsed it
     *  (new JSONObject) — and MediaAdapter calls resumePosition +
     *  isWatched for EVERY row on EVERY bind, while
     *  nextUnwatchedIndex calls isWatched per video, so scrolling a
     *  74-episode folder re-parsed the full history O(n^2) times.
     *  The cache is validated against the stored raw string on every
     *  load(): reading the raw string is a cheap in-memory lookup,
     *  and the JSON is only re-parsed when the string actually
     *  changed — so a position saved by the PlayerActivity's own
     *  HistoryStore instance is visible to the BrowserActivity's
     *  instance the moment it comes back (no stale resume/watched
     *  badges). Behaviour is otherwise identical: single process,
     *  all methods already synchronized, save() updates cache and
     *  stored string together. */
    private JSONObject cachedHistory = null;
    private String cachedRaw = null;

    public HistoryStore(Context ctx) { prefs = new Prefs(ctx); }

    private JSONObject load() {
        String raw = prefs.historyJson();
        if (raw == null) raw = "{}";
        if (cachedHistory != null && raw.equals(cachedRaw)) return cachedHistory;
        try {
            cachedHistory = new JSONObject(raw);
        } catch (Exception e) {
            // v3.5.5: the main history string is unreadable — fall
            // back to the backup (the last known-good history)
            // instead of wiping everything to {}. If the backup
            // is unreadable too, only then reset to empty. The
            // good backup is restored as the main, so the next
            // save starts from it.
            try {
                String bak = prefs.historyJsonBak();
                if (bak == null || bak.isEmpty()) throw new Exception("no backup");
                cachedHistory = new JSONObject(bak);
                raw = bak;
                prefs.setHistoryJson(bak);
            } catch (Exception e2) {
                cachedHistory = new JSONObject();
                raw = "{}";
            }
        }
        cachedRaw = raw;
        return cachedHistory;
    }

    private void save(JSONObject o) {
        prune(o);
        String newRaw = o.toString();
        // v3.5.5: back up the last known-good history BEFORE the
        // new one overwrites the main, so a corrupt main can
        // fall back to the previous good state. No backup on
        // the very first save (nothing good exists yet).
        if (cachedRaw != null && !cachedRaw.isEmpty()) {
            prefs.setHistoryJsonBak(cachedRaw);
        }
        cachedHistory = o;
        cachedRaw = newRaw;
        prefs.setHistoryJson(cachedRaw);
    }

    /** Drop the oldest entries (by "updated") until the history is
     *  back under the cap. Entries with no timestamp count as
     *  oldest (0) and go first. No-op when under the cap. */
    private void prune(JSONObject all) {
        try {
            int over = all.length() - MAX_ENTRIES;
            if (over <= 0) return;
            java.util.Iterator<String> it = all.keys();
            java.util.ArrayList<String> uris = new java.util.ArrayList<String>();
            while (it.hasNext()) uris.add(it.next());
            java.util.Collections.sort(uris, new java.util.Comparator<String>() {
                @Override public int compare(String a, String b) {
                    JSONObject ea = all.optJSONObject(a);
                    JSONObject eb = all.optJSONObject(b);
                    long ta = ea == null ? 0 : ea.optLong("updated", 0);
                    long tb = eb == null ? 0 : eb.optLong("updated", 0);
                    return Long.compare(ta, tb);
                }
            });
            for (int i = 0; i < over && i < uris.size(); i++) all.remove(uris.get(i));
        } catch (Exception ignored) {}
    }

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
        } catch (Exception e) { NexLog.survived("save history entry", e); }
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

    /** v2.2-phone: drop one entry — used when a file is deleted, so a
     *  deleted file never comes back as a resume / watched badge /
     *  Last-played chip / Up-next target. No-op when it was never there. */
    public synchronized void remove(String uri) {
        if (uri == null) return;
        try {
            JSONObject all = load();
            all.remove(uri);
            save(all);
        } catch (Exception e) { NexLog.survived("remove history entry", e); }
    }

    /** v2.5-phone: drop several entries at once — one load, one save
     *  (a folder delete can drop hundreds; remove() per entry would
     *  re-read and re-write the whole history JSON each time). Used
     *  by FileDeleter.cleanupAfterDelete for exactly the entries
     *  actually deleted. */
    public synchronized void removeAll(java.util.List<String> uris) {
        if (uris == null || uris.isEmpty()) return;
        try {
            JSONObject all = load();
            for (String uri : uris) {
                if (uri != null) all.remove(uri);
            }
            save(all);
        } catch (Exception e) { NexLog.survived("remove history entries", e); }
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

    /**
     * v1-tv3: the most recently played video in this folder — for the TV
     * "Last played" chip. The entry with the latest "updated" timestamp
     * among this folder's videos wins, watched or not (it WAS the last
     * one played). Returns null when nothing in this folder was played.
     * Per-folder by construction: only the items passed in are
     * considered, so each folder shows only its own last-played episode.
     * Local only — no file is written into the media folder, so it works
     * on read-only shares and never pollutes the video list.
     */
    public synchronized MediaItem lastPlayed(List<MediaItem> items) {
        if (items == null) return null;
        JSONObject all = load();
        MediaItem best = null;
        long bestT = -1;
        for (MediaItem it : items) {
            if (it == null || it.isDirectory || !it.isVideo()) continue;
            JSONObject e = all.optJSONObject(it.uri);
            if (e == null) continue;
            long t = e.optLong("updated", 0);
            if (t > bestT) { bestT = t; best = it; }
        }
        return best;
    }
}
