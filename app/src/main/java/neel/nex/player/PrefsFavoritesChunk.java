package neel.nex.player;

import android.content.Context;
import android.content.SharedPreferences;


import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** NexPlayer settings + saved servers + pinned favourites (SharedPreferences). */
/** Chunk of Prefs — split for size only; behavior identical to the
 *  original single file. See Prefs for the assembled class. */
abstract class PrefsFavoritesChunk extends PrefsSettingsChunk {
    protected PrefsFavoritesChunk(Context ctx) { super(ctx); }
    public List<String> favorites() {
        migrateFavoritesOnce();
        List<String> out = new ArrayList<>();
        // A corrupt main falls back to the last-known-good backup,
        // restored as main, instead of reading as no favourites.
        // An empty main is a deliberate unpin-all and does NOT
        // fall back. If neither parses, resolveArray gives "[]",
        // which is written back so the store is valid again.
        String raw = safeString(sp, KEY_FAVORITES_JSON, "[]");
        String resolved = JsonBackupChunk.resolveArray(
                raw, safeString(sp, KEY_FAVORITES_JSON_BAK, null), false);
        if (!resolved.equals(raw)) {
            sp.edit().putString(KEY_FAVORITES_JSON, resolved).apply();
        }
        try {
            JSONArray a = new JSONArray(resolved);
            for (int i = 0; i < a.length(); i++) {
                String e = a.optString(i, null);
                if (e != null && !e.isEmpty() && !out.contains(e)) out.add(e);
            }
        } catch (JSONException ignored) {
            // resolveArray only returns a string that parses (or
            // "[]"), so this cannot be reached in practice.
        }
        return out;
    }

    /** Replace the whole ordered favourites list. Also drops
     *  the legacy set key, so the old unordered store can
     *  never come back as a second source of truth. */
    public void setFavorites(List<String> v) {
        List<String> kept = new ArrayList<>();
        if (v != null) {
            for (String e : v) if (e != null && !e.isEmpty()) kept.add(e);
        }
        // Cap at 1,000, pruning oldest first: pin order is age
        // order (first pinned = front), so the front goes first.
        kept = JsonBackupChunk.capFront(kept, JsonBackupChunk.MAX_ENTRIES);
        JSONArray a = new JSONArray();
        for (String e : kept) a.put(e);
        SharedPreferences.Editor ed = sp.edit();
        // Back up the previous store BEFORE overwriting it, only
        // if it still parses as a JSON array — a corrupt main must
        // not overwrite a good backup. The unpin/forget paths
        // scrub their entries from the backup afterwards, so a
        // later fallback cannot resurrect them.
        String candidate = JsonBackupChunk.backupCandidateArray(
                safeString(sp, KEY_FAVORITES_JSON, null));
        if (candidate != null) {
            ed.putString(KEY_FAVORITES_JSON_BAK, candidate);
        }
        ed.putString(KEY_FAVORITES_JSON, a.toString())
                .remove(KEY_FAVORITES).apply();
    }

    /** Scrub every backup entry pointing at a matching URI, so a
     *  forgotten/unpinned favourite cannot resurrect from the
     *  backup even if it only exists there. */
    protected void scrubFavoritesBak(final DataWipe.KeyMatcher uriMatcher) {
        if (uriMatcher == null) return;
        String bak = safeString(sp, KEY_FAVORITES_JSON_BAK, null);
        if (bak == null) return;
        sp.edit().putString(KEY_FAVORITES_JSON_BAK,
                JsonBackupChunk.scrubStringArray(bak,
                        new DataWipe.KeyMatcher() {
                            @Override public boolean matches(String entry) {
                                return uriMatcher.matches(favoriteUri(entry));
                            }
                        })).apply();
    }

    /** Pin one entry — appended at the END, so it shows last.
     *  Already pinned: no-op, stays in its place. */
    public void addFavorite(String entry) {
        if (entry == null || entry.isEmpty()) return;
        List<String> favs = favorites();
        if (!favs.contains(entry)) {
            favs.add(entry);
            setFavorites(favs);
        }
    }



    /** v3.4: a folder is pinned if ANY favourite points at its URI,
     *  whatever title it was pinned under. Matching on "title|uri"
     *  let the same folder be pinned twice when it was opened under
     *  a different title. */
    public boolean isFavoriteUri(String uri) {
        if (uri == null) return false;
        for (String e : favorites()) if (uri.equals(favoriteUri(e))) return true;
        return false;
    }

    /** v3.4: unpin every favourite that points at this URI. */
    public void removeFavoriteUri(final String uri) {
        if (uri == null) return;
        List<String> favs = favorites();
        boolean changed = false;
        for (java.util.Iterator<String> it = favs.iterator(); it.hasNext(); ) {
            if (uri.equals(favoriteUri(it.next()))) { it.remove(); changed = true; }
        }
        if (changed) setFavorites(favs);
        // Scrub the backup too (also when the entry only exists
        // there): an unpinned favourite must not resurrect.
        scrubFavoritesBak(new DataWipe.KeyMatcher() {
            @Override public boolean matches(String key) {
                return uri.equals(key);
            }
        });
    }

    /** The URI part of a "label|uri" favourite. A folder name may
     *  itself contain '|', so the separator is the '|' that starts
     *  the URI ("|smb://" or "|/"); plain lastIndexOf/first-split
     *  is only the fallback for anything else. */
    static String favoriteUri(String entry) {
        int bar = favoriteSeparator(entry);
        return bar < 0 ? entry : entry.substring(bar + 1);
    }

    /** The label part of a "label|uri" favourite. */
    static String favoriteLabel(String entry) {
        int bar = favoriteSeparator(entry);
        return bar < 0 ? entry : entry.substring(0, bar);
    }

    protected static int favoriteSeparator(String entry) {
        if (entry == null) return -1;
        int bar = entry.indexOf("|smb://");
        if (bar < 0) bar = entry.indexOf("|/");
        if (bar < 0) bar = entry.indexOf('|');
        return bar;
    }

    /** One-time migration from the old unordered string set
     *  (KEY_FAVORITES) to the ordered JSON array. Runs lazily
     *  on the first favorites() read after the update, and
     *  only when the new key does not exist yet:
     *  - old set empty/missing: nothing to carry over — the
     *    new store is written as "[]" so this never runs again.
     *  - old set non-empty: every entry is carried over, none
     *    lost, none duplicated (favorites() dedupes on read).
     *    The old set carries no order, so the migrated list is
     *    sorted alphabetically ONCE for a deterministic starting
     *    order — from then on, insertion order rules: newly
     *    pinned folders append at the end.
     *  The old key is removed, so it is never read again. */
    protected void migrateFavoritesOnce() {
        if (sp.contains(KEY_FAVORITES_JSON)) return;
        // Main missing but a backup exists: the main was lost after
        // the ordered store was already in use — restore the
        // backup instead of re-running the legacy migration.
        String bak = safeString(sp, KEY_FAVORITES_JSON_BAK, null);
        if (JsonBackupChunk.isJsonArray(bak)) {
            sp.edit().putString(KEY_FAVORITES_JSON, bak)
                    .remove(KEY_FAVORITES).apply();
            return;
        }
        Set<String> old = safeStringSet(sp, KEY_FAVORITES, null);
        if (old == null || old.isEmpty()) {
            sp.edit().putString(KEY_FAVORITES_JSON, "[]")
                    .remove(KEY_FAVORITES).apply();
            return;
        }
        List<String> ordered = new ArrayList<>(old);
        java.util.Collections.sort(ordered, String.CASE_INSENSITIVE_ORDER);
        setFavorites(ordered);
    }

    // ---- v3.4 saved server logins ----
    //
    // Stored in their OWN preferences file (LOGINS_NAME), which is
    // excluded from cloud backup and device transfer
    // (res/xml/backup_rules.xml, res/xml/data_extraction_rules.xml).
    // Format: a JSON array of {"host","share","user","pass"} objects,
    // so a '|' in any field round-trips intact (the old
    // "host|share|user|pass" string cut a password like "ab|cd" to
    // "ab"). The password is encrypted with a device-only Keystore
    // key (SecretStore).

    /** One saved login. pass is the plain password. */
}
