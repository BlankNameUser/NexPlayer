package neel.nex.player;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;

/** Pure helpers for the JSON stores in SharedPreferences: a
 *  last-known-good backup string beside each main string, and a
 *  1,000-entry cap on every store. No Android types here, so the
 *  rules are unit-testable on a plain JVM.
 *
 *  Backup rule: before a main string is overwritten, the current
 *  main is copied to the backup key ONLY if it still parses as
 *  the expected JSON shape — a corrupt main must never overwrite
 *  a good backup. On load, a corrupt main falls back to the
 *  backup (restored as main by the caller). Entries removed on
 *  purpose (unpin, forget, delete) are scrubbed from the backup
 *  as well, so a fallback can never resurrect them. */
final class JsonBackupChunk {
    private JsonBackupChunk() {}

    /** Cap for every JSON store: 1,000 entries, matching the
     *  history / track-memory stores. */
    static final int MAX_ENTRIES = 1000;

    /** Input size cap: a stored JSON string beyond this is
     *  treated as corrupt rather than parsed (DoS guard). */
    static final int MAX_JSON_CHARS = 4 * 1024 * 1024;

    static boolean isJsonArray(String raw) {
        if (raw == null || raw.isEmpty() || raw.length() > MAX_JSON_CHARS) return false;
        try {
            new JSONArray(raw);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean isJsonObject(String raw) {
        if (raw == null || raw.isEmpty() || raw.length() > MAX_JSON_CHARS) return false;
        try {
            new JSONObject(raw);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Length of a JSON array string, or -1 if it does not parse. */
    static int arrayLength(String raw) {
        if (raw == null || raw.isEmpty() || raw.length() > MAX_JSON_CHARS) return -1;
        try {
            return new JSONArray(raw).length();
        } catch (Exception e) {
            return -1;
        }
    }

    /** The raw string to copy into a backup key before overwriting
     *  the main, or null when the current main does not parse (the
     *  existing backup is then left untouched). */
    static String backupCandidateArray(String raw) {
        return isJsonArray(raw) ? raw : null;
    }

    static String backupCandidateObject(String raw) {
        return isJsonObject(raw) ? raw : null;
    }

    /** Which array string a load should use. A main that parses
     *  wins, except when emptyMainFallsBack is set and the main is
     *  an empty array while the backup holds entries (a main that
     *  came back empty with a non-empty backup is treated as lost,
     *  not as a deliberate clear — deliberate clears scrub the
     *  backup too). A corrupt main falls back to a backup that
     *  parses; if neither parses, an empty array. */
    static String resolveArray(String main, String bak,
                               boolean emptyMainFallsBack) {
        int mainLen = arrayLength(main);
        int bakLen = arrayLength(bak);
        if (mainLen >= 0) {
            if (emptyMainFallsBack && mainLen == 0 && bakLen > 0) return bak;
            return main;
        }
        if (bakLen >= 0) return bak;
        return "[]";
    }

    /** Copy of a list capped at max entries, pruning from the
     *  front (oldest first where list order is age order). */
    static <T> List<T> capFront(List<T> in, int max) {
        if (in == null) return new ArrayList<>();
        if (in.size() <= max) return new ArrayList<>(in);
        return new ArrayList<>(in.subList(in.size() - max, in.size()));
    }

    /** Whether a saved-server login may be added. Credentials are
     *  never pruned to make room: at the cap, a NEW host is refused
     *  (the login is simply not saved), while replacing an existing
     *  host always stays allowed. */
    static boolean serverAddAllowed(int existingCount, boolean newHost,
                                    int max) {
        return !newHost || existingCount < max;
    }

    /** A string-array backup with matching entries removed. A
     *  backup that does not parse becomes "[]" — it could only
     *  resurrect removed entries. Non-string / blank entries are
     *  dropped; they are not valid entries in these stores. */
    static String scrubStringArray(String bak, DataWipe.KeyMatcher drop) {
        JSONArray out = new JSONArray();
        if (drop != null && isJsonArray(bak)) {
            try {
                JSONArray a = new JSONArray(bak);
                for (int i = 0; i < a.length(); i++) {
                    String e = a.optString(i, null);
                    if (e == null || e.isEmpty()) continue;
                    if (!drop.matches(e)) out.put(e);
                }
            } catch (Exception ignored) {
                return "[]";
            }
        }
        return out.toString();
    }

    /** A saved-servers backup (array of host objects) with matching
     *  hosts removed. Same corrupt-backup rule as above. Entries
     *  without a host are dropped, as the store parser drops them. */
    static String scrubServerArray(String bak, DataWipe.KeyMatcher dropHost) {
        JSONArray out = new JSONArray();
        if (dropHost != null && isJsonArray(bak)) {
            try {
                JSONArray a = new JSONArray(bak);
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.optJSONObject(i);
                    if (o == null) continue;
                    String host = o.optString("host", "");
                    if (host.isEmpty()) continue;
                    if (!dropHost.matches(host)) out.put(o);
                }
            } catch (Exception ignored) {
                return "[]";
            }
        }
        return out.toString();
    }

    /** Remove matching keys from a JSON object in place; returns
     *  how many were removed. */
    static int removeObjectKeys(JSONObject o, DataWipe.KeyMatcher drop) {
        if (o == null || drop == null) return 0;
        List<String> keys = new ArrayList<>();
        Iterator<String> it = o.keys();
        while (it.hasNext()) {
            String k = it.next();
            if (drop.matches(k)) keys.add(k);
        }
        for (String k : keys) o.remove(k);
        return keys.size();
    }

    /** Record a use time for a key in a sidecar timestamp object
     *  (key -> ms). Kept strictly newer than every existing stamp,
     *  so entries written in the same millisecond still order by
     *  write order and the just-written entry is never the oldest. */
    static void touchTimestamp(JSONObject ts, String key, long nowMs) {
        if (ts == null || key == null) return;
        long stamp = nowMs;
        Iterator<String> it = ts.keys();
        while (it.hasNext()) {
            long t = ts.optLong(it.next(), 0);
            if (t >= stamp) stamp = t + 1;
        }
        try {
            ts.put(key, stamp);
        } catch (Exception ignored) {
        }
    }

    /** Cap a JSON-object store at max entries, oldest first by the
     *  sidecar timestamps (a key with no stamp counts as oldest).
     *  The sidecar is pruned with the store: stamps for keys no
     *  longer present are removed, so the sidecar never outgrows
     *  the store and never keeps a removed key. Returns entries
     *  pruned from the store. */
    static int pruneObjectByTimestamp(JSONObject store, JSONObject ts,
                                      int max) {
        if (store == null) return 0;
        if (ts != null) {
            List<String> orphans = new ArrayList<>();
            Iterator<String> it = ts.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (!store.has(k)) orphans.add(k);
            }
            for (String k : orphans) ts.remove(k);
        }
        int over = store.length() - max;
        if (over <= 0) return 0;
        List<String> keys = new ArrayList<>();
        Iterator<String> it = store.keys();
        while (it.hasNext()) keys.add(it.next());
        final JSONObject stamps = ts;
        Collections.sort(keys, new Comparator<String>() {
            @Override public int compare(String a, String b) {
                long ta = stamps == null ? 0 : stamps.optLong(a, 0);
                long tb = stamps == null ? 0 : stamps.optLong(b, 0);
                int c = Long.compare(ta, tb);
                return c != 0 ? c : a.compareTo(b);
            }
        });
        int pruned = 0;
        for (int i = 0; i < over && i < keys.size(); i++) {
            store.remove(keys.get(i));
            if (ts != null) ts.remove(keys.get(i));
            pruned++;
        }
        return pruned;
    }
}
