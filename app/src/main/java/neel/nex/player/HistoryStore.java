package neel.nex.player;

import android.content.Context;

import org.json.JSONObject;

import java.util.List;

/**
 * Watch history + resume, stored as JSON in Prefs.
 * Resume rule (spec): remember the last stopped second, UNLESS the stop was
 * inside the finish tail — the last 10% of the video, at most 3 minutes
 * (see finishTail) — then the video counts as finished.
 */
public class HistoryStore {
    private static final long FINISH_TAIL_MS = 3L * 60 * 1000;

    /** 4.1: how close to the end counts as "finished": the last 10% of
     *  the video, at most 3 minutes (end credits of an episode or a
     *  film). The old rule was a flat 3 minutes, so any video shorter
     *  than 3 minutes was marked watched the moment playback started —
     *  no resume point and a full progress bar. */
    static long finishTail(long durationMs) {
        return Math.min(FINISH_TAIL_MS, durationMs / 10);
    }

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

    /** One lock for every instance: PlayerActivity and the browser
     *  each hold their own HistoryStore, and instance-synchronized
     *  methods did not exclude each other, so a save in one could
     *  overwrite a save in the other (and a KeyMigrator rewrite). */
    private static final Object LOCK = new Object();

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

    /** 4.5.6: synchronously commit main + backup so process
     *  death right after leaving the player cannot lose the
     *  final position (normal saves stay async apply()). */
    public void flush() {
        synchronized (LOCK) {
            try {
                if (cachedRaw != null && !cachedRaw.isEmpty()) {
                    prefs.commitHistoryJson(cachedRaw, prefs.historyJsonBak());
                }
            } catch (Exception e) { NexLog.survived("flush history", e); }
        }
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

    /** KeyMigrator only: a deep copy of the whole store, and the
     *  matching whole-store write — which goes through save(), so
     *  the 1,000-entry cap and the backup-before-overwrite hold
     *  for a rename/move rewrite exactly as for a playback save. */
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

    /** Save a playback position. Marks watched if inside the finish tail. */
    public void savePosition(String uri, long positionMs, long durationMs) {
        synchronized (LOCK) {
        if (uri == null || positionMs < 0) return;
        if (recordBlocked(uri)) return; // 4.5.2: record nothing at all
        try {
            JSONObject all = load();
            if (durationMs <= 0) {
                // 4.5.6: unknown length falls back to the stored
                // duration instead of dropping the save entirely.
                JSONObject old = all.optJSONObject(uri);
                if (old != null) durationMs = old.optLong("dur", 0);
                if (durationMs <= 0) {
                    NexLog.note("history save dropped, duration unknown");
                    return;
                }
            }
            JSONObject e = new JSONObject();
            e.put("pos", positionMs);
            e.put("dur", durationMs);
            e.put("watched", positionMs >= durationMs - finishTail(durationMs));
            e.put("updated", System.currentTimeMillis());
            all.put(uri, e);
            save(all);
        } catch (Exception e) { NexLog.survived("save history entry", e); }
            }
    }

    /** Resume position in ms, or -1 if none / finished. */
    public long resumePosition(String uri) {
        synchronized (LOCK) {
        try {
            JSONObject e = load().optJSONObject(uri);
            if (e == null) return -1;
            if (watchedEntry(e)) return -1;
            long pos = e.optLong("pos", -1);
            long dur = e.optLong("dur", 0);
            if (pos <= 0) return -1;
            if (dur > 0 && pos >= dur - finishTail(dur)) return -1;
            return pos;
        } catch (Exception e) { return -1; }
            }
    }

    /** 4.1: how much of the video has been played, 0-100, for the
     *  progress bar under thumbnails. 0 when unknown or not started;
     *  100 when watched. */
    public int progressPercent(String uri) {
        synchronized (LOCK) {
        try {
            JSONObject e = load().optJSONObject(uri);
            if (e == null) return 0;
            if (watchedEntry(e)) return 100;
            long pos = e.optLong("pos", 0), dur = e.optLong("dur", 0);
            if (pos <= 0 || dur <= 0) return 0;
            return (int) Math.max(1, Math.min(100, pos * 100 / dur));
        } catch (Exception e) { return 0; }
            }
    }

    /** 4.1: known duration in ms (from the last time it played), or 0. */
    public long durationMs(String uri) {
        synchronized (LOCK) {
        JSONObject e = load().optJSONObject(uri);
        return e == null ? 0 : e.optLong("dur", 0);
            }
    }

    /** 4.1: ⋮ › Mark as watched / unwatched (and the selection bar's
     *  Watched action), for several videos in one save.
     *  Watched: the entry is kept (its length, if known) and flagged
     *  watched, so the row shows the Watched badge and a full bar and
     *  Up next moves past it. Unwatched: the entry is dropped, so the
     *  video starts from the beginning and counts as never played. */
    public void setWatched(java.util.List<String> uris, boolean watched) {
        synchronized (LOCK) {
        if (uris == null || uris.isEmpty()) return;
        try {
            JSONObject all = load();
            long now = System.currentTimeMillis();
            for (String uri : uris) {
                if (uri == null || recordBlocked(uri)) continue;
                if (!watched) { all.remove(uri); continue; }
                JSONObject old = all.optJSONObject(uri);
                long dur = old == null ? 0 : old.optLong("dur", 0);
                JSONObject e = new JSONObject();
                e.put("pos", dur);
                e.put("dur", dur);
                e.put("watched", true);
                // Keep the old "played" time so marking doesn't make
                // this the folder's Last played; new entries get now-1d.
                e.put("updated", old == null ? now - 86_400_000L : old.optLong("updated", now));
                all.put(uri, e);
            }
            save(all);
            if (!watched) {
                // Entries dropped by mark-unwatched are scrubbed
                // from the backup too (save() backed up the
                // pre-drop store), so they cannot resurrect.
                final java.util.Set<String> dropped =
                        new java.util.HashSet<>(uris);
                prefs.setHistoryJsonBak(scrubBackup(prefs.historyJsonBak(),
                        new DataWipe.KeyMatcher() {
                            @Override public boolean matches(String key) {
                                return dropped.contains(key);
                            }
                        }));
            }
        } catch (Exception e) { NexLog.survived("mark watched", e); }
            }
    }

    public boolean isWatched(String uri) {
        synchronized (LOCK) {
        return watchedEntry(load().optJSONObject(uri));
            }
    }

    /** Watched = flagged AND really at the end by today's rule. The
     *  re-check heals entries saved under the old flat 3-minute rule
     *  (short clips wrongly flagged watched at their first second).
     *  Mark as watched stores pos = dur, so it always passes. */
    private static boolean watchedEntry(JSONObject e) {
        if (e == null || !e.optBoolean("watched", false)) return false;
        long pos = e.optLong("pos", 0), dur = e.optLong("dur", 0);
        return dur <= 0 || pos >= dur - finishTail(dur);
    }

    /** v2.2-phone: drop one entry — used when a file is deleted, so a
     *  deleted file never comes back as a resume / watched badge /
     *  Last-played chip / Up-next target. No-op when it was never there. */
    public void remove(final String uri) {
        synchronized (LOCK) {
        if (uri == null) return;
        try {
            JSONObject all = load();
            all.remove(uri);
            save(all);
            // Scrub the backup of the same key (save() backed up
            // the pre-remove store), like purgeMatching, so a
            // deleted entry cannot resurrect from it.
            prefs.setHistoryJsonBak(scrubBackup(prefs.historyJsonBak(),
                    new DataWipe.KeyMatcher() {
                        @Override public boolean matches(String key) {
                            return uri.equals(key);
                        }
                    }));
        } catch (Exception e) { NexLog.survived("remove history entry", e); }
            }
    }

    /** v2.5-phone: drop several entries at once — one load, one save
     *  (a folder delete can drop hundreds; remove() per entry would
     *  re-read and re-write the whole history JSON each time). Used
     *  by FileDeleter.cleanupAfterDelete for exactly the entries
     *  actually deleted. */
    public void removeAll(java.util.List<String> uris) {
        synchronized (LOCK) {
        if (uris == null || uris.isEmpty()) return;
        try {
            JSONObject all = load();
            for (String uri : uris) {
                if (uri != null) all.remove(uri);
            }
            save(all);
            // Scrub the backup of the same keys, like
            // purgeMatching, so deleted entries cannot resurrect.
            final java.util.Set<String> dropped =
                    new java.util.HashSet<>(uris);
            prefs.setHistoryJsonBak(scrubBackup(prefs.historyJsonBak(),
                    new DataWipe.KeyMatcher() {
                        @Override public boolean matches(String key) {
                            return dropped.contains(key);
                        }
                    }));
        } catch (Exception e) { NexLog.survived("remove history entries", e); }
            }
    }

    /** 4.5.0: drop every entry whose key matches (forget-a-server
     *  total wipe, see DataWipe) in one load/save through save(),
     *  so the 1,000 cap and locking hold exactly as for a playback
     *  save. The backup is scrubbed of the same keys afterwards:
     *  save() backs up the pre-purge string, and a purged entry
     *  must never resurrect from that last-known-good copy if the
     *  main string is ever unreadable. Returns entries removed. */
    public int purgeMatching(DataWipe.KeyMatcher matcher) {
        synchronized (LOCK) {
            if (matcher == null) return 0;
            try {
                JSONObject all = load();
                int removed = removeMatching(all, matcher);
                save(all);
                prefs.setHistoryJsonBak(scrubBackup(prefs.historyJsonBak(), matcher));
                return removed;
            } catch (Exception e) {
                NexLog.survived("purge history entries", e);
                return 0;
            }
        }
    }

    /** 4.5.0: Settings > Clear history — every entry gone, backup
     *  emptied too so it cannot resurrect. Through save() (cap +
     *  locking) like every other write. Returns entries removed. */
    public int clearAll() {
        synchronized (LOCK) {
            try {
                int removed = load().length();
                save(new JSONObject());
                prefs.setHistoryJsonBak("{}");
                return removed;
            } catch (Exception e) {
                NexLog.survived("clear history", e);
                return 0;
            }
        }
    }

    /** 4.5.0: entry count for the Settings row. */
    public int count() {
        synchronized (LOCK) {
            JSONObject all = load();
            if (!prefs.hiddenFoldersPrivate()) return all.length();
            int n = 0;
            java.util.Iterator<String> it = all.keys();
            while (it.hasNext()) if (!HiddenPaths.isHidden(it.next())) n++;
            return n;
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

    /** The backup string with matching keys removed; a corrupt
     *  backup becomes "{}" (it could only resurrect purged data). */
    private static String scrubBackup(String bak, DataWipe.KeyMatcher matcher) {
        try {
            JSONObject o = new JSONObject(bak == null ? "{}" : bak);
            removeMatching(o, matcher);
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }



    /** 4.1.1: every in-progress VIDEO, newest first, as
     *  {uri, positionMs, durationMs, updatedMs} rows — the single
     *  source of the in-progress rule for Home "Continue watching"
     *  (audio never belongs there; a deleted newest file must fall
     *  back to the next one instead of hiding the section). */
    public java.util.List<Object[]> inProgressVideos() {
        synchronized (LOCK) {
        java.util.List<Object[]> out = new java.util.ArrayList<>();
        JSONObject all = load();
        java.util.Iterator<String> it = all.keys();
        while (it.hasNext()) {
            String k = it.next();
            if (recordBlocked(k)) continue;
            JSONObject e = all.optJSONObject(k);
            if (e == null || watchedEntry(e)) continue;
            long pos = e.optLong("pos", 0), dur = e.optLong("dur", 0);
            if (pos <= 0 || dur <= 0 || pos >= dur - finishTail(dur)) continue;
            String name = k.substring(k.lastIndexOf('/') + 1);
            if (!new MediaItem(name, k, false, k.startsWith("smb://"), 0).isVideo()) continue;
            out.add(new Object[]{k, pos, dur, e.optLong("updated", 0)});
        }
        java.util.Collections.sort(out, new java.util.Comparator<Object[]>() {
            @Override public int compare(Object[] a, Object[] b) {
                return Long.compare((Long) b[3], (Long) a[3]);
            }
        });
        return out;
        }
    }

    public MediaItem lastPlayed(List<MediaItem> items) {
        synchronized (LOCK) {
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
}
