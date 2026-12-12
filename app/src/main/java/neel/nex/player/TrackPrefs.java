package neel.nex.player;

import android.content.Context;

import org.json.JSONObject;

/**
 * v4.0.2 — per-FILE audio + subtitle track memory (the "Sub/Dub" store).
 *
 * The bug it fixes: the player remembered the subtitle track a user
 * picked (per-folder, see FolderSubtitlePrefs) but FORGOT the audio
 * track — reopening a dual-audio file reverted to the file's default
 * audio (or the global preferred-language default) even though the
 * user had picked e.g. Japanese. Now BOTH picks are remembered for
 * the file itself, so reopening it restores the exact tracks.
 *
 * Storage: one JSON object in Prefs (same approach as HistoryStore),
 * keyed by the file's credentials-stripped URI (the same historyKey
 * PlayerActivity uses — the raw play URI can carry the encoded SMB
 * password, which must never be stored). Each entry is:
 *   {"audio": "<track name>" | "__disabled__",
 *    "sub":   "<track name>" | "__disabled__",
 *    "updated": <ms>}
 * Tracks are stored by NAME (case-insensitive match on restore),
 * never by index: track order/count varies between episodes, so an
 * index would pick the wrong track. A stored name that no longer
 * exists in the file simply does not match — the caller falls back
 * (folder subtitle memory, then the global language default).
 * VALUE_OFF means the user picked "Disable track": reopening keeps
 * that track off. A track with no real name ("Track N" is really an
 * index) is never stored.
 *
 * Cap + backup, like History: at most 1,000 entries — the oldest,
 * by "updated", are dropped on save — and the previous known-good
 * string is copied to the backup key BEFORE the new one overwrites
 * the main, so a corrupt main falls back to the backup (restored as
 * main) instead of wiping every remembered track at once.
 */
public class TrackPrefs {
    /** Stored value meaning "track disabled" for this file. */
    public static final String VALUE_OFF = "__disabled__";

    /** Same cap as HistoryStore.MAX_ENTRIES: 1,000 entries is years
     *  of watching and still a small string; the oldest entries, by
     *  "updated" timestamp, are dropped on save. */
    private static final int MAX_ENTRIES = 1000;

    /** One lock for every instance (see HistoryStore.LOCK). */
    private static final Object LOCK = new Object();

    private final Prefs prefs;

    /** In-memory cache, same pattern as HistoryStore: the JSON is
     *  only re-parsed when the stored string actually changed. */
    private JSONObject cached = null;
    private String cachedRaw = null;

    public TrackPrefs(Context ctx) { prefs = new Prefs(ctx); }

    private JSONObject load() {
        String raw = prefs.trackPrefsJson();
        if (raw == null) raw = "{}";
        if (cached != null && raw.equals(cachedRaw)) return cached;
        try {
            cached = new JSONObject(raw);
        } catch (Exception e) {
            // Main string unreadable — fall back to the backup (the
            // last known-good store) instead of wiping everything.
            // If the backup is unreadable too, only then reset to
            // empty. The good backup is restored as the main, so the
            // next save starts from it.
            try {
                String bak = prefs.trackPrefsJsonBak();
                if (bak == null || bak.isEmpty()) throw new Exception("no backup");
                cached = new JSONObject(bak);
                raw = bak;
                prefs.setTrackPrefsJson(bak);
            } catch (Exception e2) {
                cached = new JSONObject();
                raw = "{}";
            }
        }
        cachedRaw = raw;
        return cached;
    }

    private void save(JSONObject o) {
        prune(o);
        String newRaw = o.toString();
        // Back up the last known-good store BEFORE the new one
        // overwrites the main. No backup on the very first save
        // (nothing good exists yet).
        if (cachedRaw != null && !cachedRaw.isEmpty()) {
            prefs.setTrackPrefsJsonBak(cachedRaw);
        }
        cached = o;
        cachedRaw = newRaw;
        prefs.setTrackPrefsJson(cachedRaw);
    }

    /** Drop the oldest entries (by "updated") until the store is
     *  back under the cap. Entries with no timestamp count as
     *  oldest (0) and go first. No-op when under the cap. */
    private void prune(JSONObject all) {
        try {
            int over = all.length() - MAX_ENTRIES;
            if (over <= 0) return;
            java.util.Iterator<String> it = all.keys();
            java.util.ArrayList<String> keys = new java.util.ArrayList<String>();
            while (it.hasNext()) keys.add(it.next());
            java.util.Collections.sort(keys, new java.util.Comparator<String>() {
                @Override public int compare(String a, String b) {
                    JSONObject ea = all.optJSONObject(a);
                    JSONObject eb = all.optJSONObject(b);
                    long ta = ea == null ? 0 : ea.optLong("updated", 0);
                    long tb = eb == null ? 0 : eb.optLong("updated", 0);
                    return Long.compare(ta, tb);
                }
            });
            for (int i = 0; i < over && i < keys.size(); i++) all.remove(keys.get(i));
        } catch (Exception ignored) {}
    }

    /** KeyMigrator only: deep copy + whole-store write through
     *  save(), so cap + backup hold for a rename/move rewrite. */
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

    /** Stored audio track name for this file, VALUE_OFF, or null if
     *  the user never picked an audio track for it. */
    public String getAudio(String fileKey) {
        synchronized (LOCK) {
        if (fileKey == null || fileKey.isEmpty()) return null;
        try {
            JSONObject e = load().optJSONObject(fileKey);
            if (e == null) return null;
            return e.optString("audio", null);
        } catch (Exception e) {
            return null;
        }
            }
    }

    /** Stored subtitle track name for this file, VALUE_OFF, or null
     *  if the user never picked a subtitle track for it. */
    public String getSub(String fileKey) {
        synchronized (LOCK) {
        if (fileKey == null || fileKey.isEmpty()) return null;
        try {
            JSONObject e = load().optJSONObject(fileKey);
            if (e == null) return null;
            return e.optString("sub", null);
        } catch (Exception e) {
            return null;
        }
            }
    }

    /** Remember an audio track name (or VALUE_OFF) for this file.
     *  A stored subtitle choice for the same file is kept. */
    public void setAudio(String fileKey, String trackName) {
        synchronized (LOCK) {
        if (fileKey == null || fileKey.isEmpty() || recordBlocked(fileKey)) return;
        if (trackName == null) return;
        try {
            JSONObject all = load();
            JSONObject e = all.optJSONObject(fileKey);
            if (e == null) e = new JSONObject();
            e.put("audio", trackName);
            e.put("updated", System.currentTimeMillis());
            all.put(fileKey, e);
            save(all);
        } catch (Exception e) { NexLog.survived("save file audio choice", e); }
            }
    }

    /** Remember a subtitle track name (or VALUE_OFF) for this file.
     *  A stored audio choice for the same file is kept. */
    public void setSub(String fileKey, String trackName) {
        synchronized (LOCK) {
        if (fileKey == null || fileKey.isEmpty() || recordBlocked(fileKey)) return;
        if (trackName == null) return;
        try {
            JSONObject all = load();
            JSONObject e = all.optJSONObject(fileKey);
            if (e == null) e = new JSONObject();
            e.put("sub", trackName);
            e.put("updated", System.currentTimeMillis());
            all.put(fileKey, e);
            save(all);
        } catch (Exception e) { NexLog.survived("save file subtitle choice", e); }
            }
    }

    /** 4.5.0: drop every entry whose key matches (forget-a-server
     *  total wipe, see DataWipe) in one load/save through save(),
     *  so the 1,000 cap and locking hold exactly as for a track
     *  pick. The backup is scrubbed of the same keys afterwards —
     *  save() backs up the pre-purge string, and a purged entry
     *  must never resurrect from that copy. Returns removed. */
    public int purgeMatching(DataWipe.KeyMatcher matcher) {
        synchronized (LOCK) {
            if (matcher == null) return 0;
            try {
                JSONObject all = load();
                int removed = removeMatching(all, matcher);
                save(all);
                prefs.setTrackPrefsJsonBak(scrubBackup(prefs.trackPrefsJsonBak(), matcher));
                return removed;
            } catch (Exception e) {
                NexLog.survived("purge track prefs", e);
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
