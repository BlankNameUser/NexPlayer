package neel.nex.player;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** NexPlayer settings + saved servers + pinned favourites (SharedPreferences). */
public class Prefs {
    private static final String TAG = "NexPlayerPrefs";
    private static final String NAME = "nexplayer";
    public static final String KEY_FIRST_RUN = "first_run_done";
    public static final String KEY_THEME = "theme"; // 4.1: "white" (default), "dark", "dimm" or "system" (see Themes)
    public static final String KEY_HW = "hw";       // "full" (default), "decoding", "auto", "disabled"
    public static final String KEY_AUDIO = "audio"; // "audiotrack" (default, v7) or "opensles"
    public static final String KEY_HISTORY = "history_json";
    /** v3.5.5: backup of the last known-good history_json. On every
     *  save the previous good string is copied here BEFORE the new
     *  one overwrites the main, so if the main ever comes back
     *  unreadable, HistoryStore.load() falls back to this instead
     *  of wiping the whole history to {}. A single bad write then
     *  loses at most the very last change, not everything. */
    public static final String KEY_HISTORY_BAK = "history_json_bak";
    // v1.3 (TV only): per-folder subtitle track preference, JSON object
    // folder URI -> track name (or "__disabled__" = subtitles off).
    // Same storage approach as history_json — no database. Keys are
    // the folder's own URI at runtime, never a hardcoded folder name.
    public static final String KEY_FOLDER_SUBS = "folder_subtitle_json";
    // v4.0.3: per-folder audio track preference, JSON object folder
    // URI -> track name (or "__disabled__" = audio off). The mirror
    // of KEY_FOLDER_SUBS — same storage approach as history_json.
    // Keys are the folder's own URI at runtime, never a hardcoded
    // folder name.
    public static final String KEY_FOLDER_AUDIO = "folder_audio_json";
    // 4.1: last-known-good backups for the two folder stores, like
    // KEY_HISTORY_BAK / KEY_TRACK_PREFS_BAK — a rename/move rewrite
    // (KeyMigrator) must not be able to wipe them with one bad write.
    public static final String KEY_FOLDER_SUBS_BAK = "folder_subtitle_json_bak";
    public static final String KEY_FOLDER_AUDIO_BAK = "folder_audio_json_bak";
    // v4.0.2: per-file audio + subtitle track preferences (see
    // TrackPrefs), JSON object file URI -> {"audio", "sub",
    // "updated"}. Keys are the file's credentials-stripped URI at
    // runtime, never a hardcoded file name. The _bak key holds the
    // last known-good string, exactly like KEY_HISTORY_BAK.
    public static final String KEY_TRACK_PREFS = "track_prefs_json";
    public static final String KEY_TRACK_PREFS_BAK = "track_prefs_json_bak";
    public static final String KEY_FAVORITES = "favorites"; // v3.2: LEGACY unordered string set of "label|uri" entries — read ONCE by migrateFavoritesOnce() and then never again. Do not use as the source of truth.
    // v3.2: favourites in PIN ORDER (first pinned = first shown),
    // stored as a JSON array string of "label|uri" entries. A
    // StringSet has no order at all — that is why the order
    // shuffled before 3.1, and why 3.1's alphabetical sort was
    // the wrong fix (Neel wants first-added-first). Same storage
    // approach as history_json / folder_subtitle_json.
    public static final String KEY_FAVORITES_JSON = "favorites_json";
    // LEGACY (pre-3.4): plain-text "host|share|user|pass" entries.
    // Read ONCE by migrateServersOnce() and then deleted.
    static final String KEY_SERVERS = "servers";
    // Saved logins live in their own file, excluded from backup:
    // JSON array of {"host","share","user","pass"}, pass sealed by
    // SecretStore.
    static final String LOGINS_NAME = "nexplayer_logins";
    static final String KEY_SERVERS_JSON = "servers_json";
    // LEGACY (3.4-3.5.5): the older login file. Two formats were
    // written under this name: the released 3.4-3.5.5 builds used
    // EncryptedSharedPreferences ("servers" string set, encrypted),
    // the unreleased feature-branch 3.4 used a plain prefs file with
    // the same JSON as LOGINS_NAME. Read ONCE by migrateServersOnce()
    // and then deleted.
    static final String LEGACY_SECURE_NAME = "nexplayer_secure";
    // v8 settings.
    public static final String KEY_PREFER_SMB1 = "prefer_smb1"; // default false since v3.4 (SMB2/3 default); true = force SMB1, escape hatch for old servers
    public static final String KEY_NET_CACHING = "net_caching_ms"; // default 1500, like VLC
    public static final String KEY_AUDIO_LANG = "audio_lang"; // "en" default, "none" = off
    public static final String KEY_SUB_LANG = "sub_lang";     // "en" default, "none" = off
    public static final String KEY_ORIENTATION = "orientation"; // "landscape" default, "automatic", "portrait"
    public static final String KEY_HISTORY_ENABLED = "history_enabled"; // default true
    public static final String KEY_SEEK_STEP = "seek_step_sec"; // 4.1: skip forward/back step, default 10
    public static final String KEY_HOME_RECENT = "home_recent"; // 4.1: Home "Recently added", default true
    public static final String KEY_VIDEOS_TAB = "show_videos_tab"; // 4.1.4: Videos (All videos) bottom-nav tab + Home search, default true
    public static final String KEY_SHOW_NOMEDIA = "show_nomedia_videos"; // v3.4, default false
    public static final String KEY_SUB_SIZE = "sub_size"; // "small"/"medium"/"large", default medium
    public static final String KEY_SUB_BOLD = "sub_bold"; // default false
    public static final String KEY_CUSTOM_VLC = "custom_vlc"; // free-text libVLC options, one per line
    public static final String KEY_VERBOSE = "verbose_logs"; // default false
    // v10: servers found by earlier scans, for instant discovery.
    // Entries "name|ip" — shown immediately while a fresh scan runs.
    public static final String KEY_CACHED_SERVERS = "cached_servers";
    public static final String KEY_PREFERRED_SERVER = "preferred_server"; // address of the last successfully listed server — sorted first, never hardcoded
    public static final String KEY_SAVED_SHARES = "saved_shares"; // entries "host|share" — share names the USER typed, one per server

    private final SharedPreferences sp;
    private final Context appCtx;
    private final SharedPreferences secure;

    public Prefs(Context ctx) {
        appCtx = ctx.getApplicationContext();
        sp = appCtx.getSharedPreferences(NAME, Context.MODE_PRIVATE);
        secure = appCtx.getSharedPreferences(LOGINS_NAME, Context.MODE_PRIVATE);
    }

    public boolean isFirstRunDone() { return sp.getBoolean(KEY_FIRST_RUN, false); }
    public void setFirstRunDone() { sp.edit().putBoolean(KEY_FIRST_RUN, true).apply(); }

    /** 4.1: folder sort order (design §4.5 "Name A–Z"): see ItemSource.SORT_*. */
    public int folderSort() { return sp.getInt("folder_sort", 0); }
    public void setFolderSort(int v) { sp.edit().putInt("folder_sort", v).apply(); }

    public String theme() { return sp.getString(KEY_THEME, "white"); }
    public void setTheme(String v) { sp.edit().putString(KEY_THEME, v).apply(); }
    public boolean isDark() { return "dark".equals(theme()); }
    public boolean isDimm() { return "dimm".equals(theme()); }

    public String hwAccel() { return sp.getString(KEY_HW, "full"); }
    public void setHwAccel(String v) { sp.edit().putString(KEY_HW, v).apply(); }

    // v7: stock VLC Android's default output is AudioTrack, and
    // OpenSL ES is deprecated on modern Android — its clock jitter can
    // make libVLC drop video frames to stay in sync. Fresh installs
    // now default to AudioTrack; an existing saved choice is untouched.
    public String audioOut() { return sp.getString(KEY_AUDIO, "audiotrack"); }
    public void setAudioOut(String v) { sp.edit().putString(KEY_AUDIO, v).apply(); }

    public String historyJson() { return sp.getString(KEY_HISTORY, "{}"); }
    public void setHistoryJson(String json) { sp.edit().putString(KEY_HISTORY, json).apply(); }

    /** v3.5.5: the backup history string (last known-good). "{}"
     *  when nothing was ever backed up. */
    public String historyJsonBak() { return sp.getString(KEY_HISTORY_BAK, "{}"); }
    public void setHistoryJsonBak(String json) { sp.edit().putString(KEY_HISTORY_BAK, json).apply(); }

    /** v1.3 (TV only): per-folder subtitle preference JSON (see
     *  KEY_FOLDER_SUBS). "{}" when nothing was ever picked. */
    public String folderSubtitleJson() { return sp.getString(KEY_FOLDER_SUBS, "{}"); }
    public void setFolderSubtitleJson(String json) { sp.edit().putString(KEY_FOLDER_SUBS, json).apply(); }
    public String folderSubtitleJsonBak() { return sp.getString(KEY_FOLDER_SUBS_BAK, "{}"); }
    public void setFolderSubtitleJsonBak(String json) { sp.edit().putString(KEY_FOLDER_SUBS_BAK, json).apply(); }

    /** v4.0.3: per-folder audio preference JSON (see
     *  KEY_FOLDER_AUDIO) — the mirror of folderSubtitleJson.
     *  "{}" when nothing was ever picked. */
    public String folderAudioJson() { return sp.getString(KEY_FOLDER_AUDIO, "{}"); }
    public void setFolderAudioJson(String json) { sp.edit().putString(KEY_FOLDER_AUDIO, json).apply(); }
    public String folderAudioJsonBak() { return sp.getString(KEY_FOLDER_AUDIO_BAK, "{}"); }
    public void setFolderAudioJsonBak(String json) { sp.edit().putString(KEY_FOLDER_AUDIO_BAK, json).apply(); }

    /** v4.0.2: per-file audio + subtitle track preferences (see
     *  TrackPrefs) — one JSON object, file URI -> {"audio", "sub",
     *  "updated"}. "{}" when nothing was ever picked. The backup
     *  holds the last known-good string, exactly like
     *  KEY_HISTORY_BAK for history. */
    public String trackPrefsJson() { return sp.getString(KEY_TRACK_PREFS, "{}"); }
    public void setTrackPrefsJson(String json) { sp.edit().putString(KEY_TRACK_PREFS, json).apply(); }
    public String trackPrefsJsonBak() { return sp.getString(KEY_TRACK_PREFS_BAK, "{}"); }
    public void setTrackPrefsJsonBak(String json) { sp.edit().putString(KEY_TRACK_PREFS_BAK, json).apply(); }

    /** v3.2: favourites in PIN ORDER — first pinned = first
     *  shown, in the home row AND the picker (both read this
     *  same list, so they always agree). No sorting anywhere:
     *  the list IS the order. Duplicates and blank entries are
     *  dropped on read, so a corrupt store can never show a
     *  favourite twice. */
    public List<String> favorites() {
        migrateFavoritesOnce();
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp.getString(KEY_FAVORITES_JSON, "[]"));
            for (int i = 0; i < a.length(); i++) {
                String e = a.optString(i, null);
                if (e != null && !e.isEmpty() && !out.contains(e)) out.add(e);
            }
        } catch (JSONException ignored) {
            // Corrupt JSON — treat as no favourites rather than
            // crashing; the next pin re-creates a valid store.
        }
        return out;
    }

    /** Replace the whole ordered favourites list. Also drops
     *  the legacy set key, so the old unordered store can
     *  never come back as a second source of truth. */
    public void setFavorites(List<String> v) {
        JSONArray a = new JSONArray();
        if (v != null) {
            for (String e : v) if (e != null && !e.isEmpty()) a.put(e);
        }
        sp.edit().putString(KEY_FAVORITES_JSON, a.toString())
                .remove(KEY_FAVORITES).apply();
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

    /** Unpin one entry — the rest keep their places. */
    public void removeFavorite(String entry) {
        if (entry == null || entry.isEmpty()) return;
        List<String> favs = favorites();
        if (favs.remove(entry)) setFavorites(favs);
    }

    public boolean isFavorite(String entry) {
        return entry != null && favorites().contains(entry);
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
    public void removeFavoriteUri(String uri) {
        if (uri == null) return;
        List<String> favs = favorites();
        boolean changed = false;
        for (java.util.Iterator<String> it = favs.iterator(); it.hasNext(); ) {
            if (uri.equals(favoriteUri(it.next()))) { it.remove(); changed = true; }
        }
        if (changed) setFavorites(favs);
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

    private static int favoriteSeparator(String entry) {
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
    private void migrateFavoritesOnce() {
        if (sp.contains(KEY_FAVORITES_JSON)) return;
        Set<String> old = sp.getStringSet(KEY_FAVORITES, null);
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
    public static final class SavedServer {
        public final String host, share, user, pass;
        public SavedServer(String host, String share, String user, String pass) {
            this.host = host == null ? "" : host;
            this.share = share == null ? "" : share;
            this.user = user == null ? "" : user;
            this.pass = pass == null ? "" : pass;
        }
    }

    /** Every saved login, one per host, passwords decrypted. */
    public List<SavedServer> savedServers() {
        migrateServersOnce();
        List<SavedServer> out = new ArrayList<>();
        for (SavedServer s : parseServersJson(secure.getString(KEY_SERVERS_JSON, "[]"))) {
            out.add(new SavedServer(s.host, s.share, s.user, SecretStore.reveal(s.pass)));
        }
        return out;
    }

    /** Hosts that have a saved login (names only). */
    public Set<String> savedHosts() {
        Set<String> out = new HashSet<>();
        for (SavedServer s : parseServersJson(storedServersJson())) {
            if (!s.host.isEmpty()) out.add(s.host);
        }
        return out;
    }

    /** Save (or replace) one server login, keyed by host — one entry
     *  per host, so a stale guest entry can never shadow real creds.
     *  Empty-user logins are NOT saved: guest is not a saved login. */
    public void saveServer(String host, String share, String user, String pass) {
        if (host == null || host.isEmpty()) return;
        List<SavedServer> kept = new ArrayList<>();
        for (SavedServer s : parseServersJson(storedServersJson())) {
            if (!s.host.equals(host)) kept.add(s);
        }
        if (user != null && !user.isEmpty()) {
            kept.add(new SavedServer(host, share, user, SecretStore.seal(pass)));
        }
        writeServers(kept);
    }

    /** Remove the saved login for a host (used when its creds fail). */
    public void removeServer(String host) {
        if (host == null) return;
        List<SavedServer> kept = new ArrayList<>();
        for (SavedServer s : parseServersJson(storedServersJson())) {
            if (!s.host.equals(host)) kept.add(s);
        }
        writeServers(kept);
    }

    /** 4.5.0: remove every saved login whose host matches (forget
     *  a server — case/port/encoding variants of one host, see
     *  DataWipe), including any copy still sitting in the legacy
     *  login stores, so a deferred migration can never bring a
     *  forgotten login back. Returns logins removed. */
    public int removeServersMatching(DataWipe.KeyMatcher hostMatcher) {
        if (hostMatcher == null) return 0;
        List<SavedServer> kept = new ArrayList<>();
        int removed = 0;
        for (SavedServer sv : parseServersJson(storedServersJson())) {
            if (hostMatcher.matches(sv.host)) removed++;
            else kept.add(sv);
        }
        writeServers(kept);
        removed += purgeLegacyServers(hostMatcher);
        return removed;
    }

    /** 4.5.0: scrub the pre-4.0 login stores of matching hosts.
     *  Normally empty (migrateServersOnce moved and deleted them);
     *  they only still exist when migration was deferred because
     *  the legacy file could not be read into the new store. */
    private int purgeLegacyServers(DataWipe.KeyMatcher hostMatcher) {
        int removed = 0;
        // Pre-3.4 plain string set in the main prefs file.
        Set<String> plain = sp.getStringSet(KEY_SERVERS, null);
        if (plain != null && !plain.isEmpty()) {
            Set<String> kept = new HashSet<>();
            for (String e : plain) {
                String host = e == null ? "" : e.split("\\|", 2)[0];
                if (hostMatcher.matches(host)) removed++;
                else kept.add(e);
            }
            if (kept.isEmpty()) sp.edit().remove(KEY_SERVERS).apply();
            else sp.edit().putStringSet(KEY_SERVERS, kept).apply();
        }
        java.io.File legacyFile = new java.io.File(
                appCtx.getApplicationInfo().dataDir,
                "shared_prefs/" + LEGACY_SECURE_NAME + ".xml");
        if (!legacyFile.exists()) return removed;
        // Released 3.4-3.5.5 format first (encrypted string set),
        // exactly as migrateServersOnce reads it.
        Set<String> encrypted = readEncryptedLegacyServers();
        if (encrypted != null && !encrypted.isEmpty()) {
            Set<String> kept = new HashSet<>();
            for (String e : encrypted) {
                String host = e == null ? "" : e.split("\\|", 2)[0];
                if (hostMatcher.matches(host)) removed++;
                else kept.add(e);
            }
            try {
                MasterKey key = new MasterKey.Builder(appCtx)
                        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build();
                SharedPreferences old = EncryptedSharedPreferences.create(
                        appCtx, LEGACY_SECURE_NAME, key,
                        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM);
                if (kept.isEmpty()) {
                    old.edit().clear().commit();
                    legacyFile.delete();
                } else {
                    old.edit().putStringSet(KEY_SERVERS, kept).commit();
                }
            } catch (Exception e) {
                Log.w(TAG, "legacy login scrub failed: " + e);
            }
            return removed;
        }
        // Unreleased feature-branch format: plain JSON in that file.
        try {
            SharedPreferences plainOld = appCtx.getSharedPreferences(
                    LEGACY_SECURE_NAME, Context.MODE_PRIVATE);
            String oldJson = plainOld.getString(KEY_SERVERS_JSON, null);
            if (oldJson != null) {
                List<SavedServer> kept = new ArrayList<>();
                for (SavedServer sv : parseServersJson(oldJson)) {
                    if (hostMatcher.matches(sv.host)) removed++;
                    else kept.add(sv);
                }
                if (kept.isEmpty()) {
                    plainOld.edit().clear().commit();
                    legacyFile.delete();
                } else {
                    plainOld.edit().putString(KEY_SERVERS_JSON,
                            serversToJson(kept)).commit();
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "legacy login scrub failed: " + e);
        }
        return removed;
    }

    /** 4.5.0: unpin every favourite whose URI matches (forget a
     *  server). Through favorites()/setFavorites(), so pin order
     *  of the rest and the legacy-set removal hold. */
    public int removeFavoritesMatching(DataWipe.KeyMatcher uriMatcher) {
        if (uriMatcher == null) return 0;
        List<String> kept = new ArrayList<>();
        int removed = 0;
        for (String e : favorites()) {
            if (uriMatcher.matches(favoriteUri(e))) removed++;
            else kept.add(e);
        }
        if (removed > 0) setFavorites(kept);
        return removed;
    }

    /** 4.5.0: drop remembered-server entries ("name|address")
     *  matching on either part (forget a server — it must not
     *  reappear from the discovery cache). */
    public int removeCachedServersMatching(DataWipe.KeyMatcher hostMatcher) {
        if (hostMatcher == null) return 0;
        Set<String> kept = new HashSet<>();
        int removed = 0;
        for (String e : cachedServers()) {
            String[] parts = e.split("\\|", -1);
            boolean hit = parts.length >= 1 && hostMatcher.matches(parts[0])
                    || parts.length >= 2 && hostMatcher.matches(parts[1]);
            if (hit) removed++;
            else kept.add(e);
        }
        if (removed > 0) setCachedServers(kept);
        return removed;
    }

    /** 4.5.0: drop typed share names ("host|share") for matching
     *  hosts (forget a server). */
    public int removeSavedSharesMatching(DataWipe.KeyMatcher hostMatcher) {
        if (hostMatcher == null) return 0;
        Set<String> kept = new HashSet<>();
        int removed = 0;
        for (String e : sp.getStringSet(KEY_SAVED_SHARES, new HashSet<>())) {
            String host = e == null ? "" : e.split("\\|", -1)[0];
            if (hostMatcher.matches(host)) removed++;
            else kept.add(e);
        }
        if (removed > 0) sp.edit().putStringSet(KEY_SAVED_SHARES, kept).apply();
        return removed;
    }

    /** 4.5.0: clear the preferred-server marker when it points at
     *  a matching host (forget a server). */
    public boolean clearPreferredServerIfMatching(DataWipe.KeyMatcher hostMatcher) {
        if (hostMatcher == null) return false;
        String preferred = preferredServer();
        if (!preferred.isEmpty() && hostMatcher.matches(preferred)) {
            setPreferredServer("");
            return true;
        }
        return false;
    }

    /** [user, pass] saved for a host, or null. Guest/empty-user entries
     *  never count as saved credentials — the user must be asked. */
    public String[] credsFor(String host) {
        if (host == null) return null;
        for (SavedServer s : parseServersJson(storedServersJson())) {
            if (s.host.equals(host) && !s.user.isEmpty()) {
                return new String[]{s.user, SecretStore.reveal(s.pass)};
            }
        }
        return null;
    }

    private String storedServersJson() {
        migrateServersOnce();
        return secure.getString(KEY_SERVERS_JSON, "[]");
    }

    /** Entries already carry their stored (sealed) password. */
    private void writeServers(List<SavedServer> stored) {
        secure.edit().putString(KEY_SERVERS_JSON, serversToJson(stored)).apply();
    }

    /** One-time move of every older login store into this one:
     *  - pre-3.4: "host|share|user|pass" string set in the plain,
     *    backed-up main prefs file;
     *  - 3.4-3.5.5 releases: the same string set inside the
     *    EncryptedSharedPreferences file LEGACY_SECURE_NAME;
     *  - unreleased feature-branch 3.4: this JSON format, already
     *    sealed, in a plain prefs file named LEGACY_SECURE_NAME.
     *  Entries are merged one per host (newest store wins). The old
     *  copies are removed only after the new store is on disk. */
    private void migrateServersOnce() {
        // v4.0.1: if a store already exists AND has entries, we are
        // done. But if it exists yet is EMPTY while the legacy file
        // is still there, the 4.0 migration wrote an empty store
        // (its plain-first read came back empty) — drop the empty
        // store and re-run the migration so the saved servers come
        // back instead of the Local Network card staying empty.
        if (secure.contains(KEY_SERVERS_JSON)) {
            boolean legacyStillThere = new java.io.File(appCtx.getApplicationInfo().dataDir,
                    "shared_prefs/" + LEGACY_SECURE_NAME + ".xml").exists();
            if (!legacyStillThere) return;
            if (!parseServersJson(secure.getString(KEY_SERVERS_JSON, "[]")).isEmpty()) return;
            secure.edit().remove(KEY_SERVERS_JSON).commit();
        }
        java.util.LinkedHashMap<String, SavedServer> byHost = new java.util.LinkedHashMap<>();
        for (SavedServer s : parseLegacyServers(sp.getStringSet(KEY_SERVERS, null))) {
            byHost.put(s.host, new SavedServer(s.host, s.share, s.user, SecretStore.seal(s.pass)));
        }
        boolean hadLegacyFile = new java.io.File(appCtx.getApplicationInfo().dataDir,
                "shared_prefs/" + LEGACY_SECURE_NAME + ".xml").exists();
        if (hadLegacyFile) {
            // v4.0.1: try the RELEASED 3.4-3.5.5 format first — the
            // EncryptedSharedPreferences string set. The old code
            // opened this file as a PLAIN prefs first to look for
            // the unreleased feature-branch JSON; on a 3.5.5 install
            // that plain open cached a plain instance for this file
            // and the encrypted read that followed came back empty,
            // so the Local Network card showed no saved servers.
            // Only if the encrypted read finds nothing do we try
            // the plain-JSON (unreleased feature-branch) format.
            java.util.Set<String> encrypted = readEncryptedLegacyServers();
            if (encrypted != null && !encrypted.isEmpty()) {
                for (SavedServer s : parseLegacyServers(encrypted)) {
                    byHost.put(s.host, new SavedServer(s.host, s.share, s.user, SecretStore.seal(s.pass)));
                }
            } else {
                SharedPreferences plainOld = appCtx.getSharedPreferences(LEGACY_SECURE_NAME, Context.MODE_PRIVATE);
                String oldJson = plainOld.getString(KEY_SERVERS_JSON, null);
                if (oldJson != null) {
                    for (SavedServer s : parseServersJson(oldJson)) {
                        if (!s.user.isEmpty()) byHost.put(s.host, s); // pass already sealed
                    }
                }
            }
        }
        // v4.0.1: never commit an empty store while a legacy file
        // still exists — that would wipe the saved logins and leave
        // the Local Network card empty with nothing to retry from.
        // Leave the legacy file alone and try again next launch.
        if (byHost.isEmpty() && hadLegacyFile) {
            Log.w(TAG, "server migration found no logins but the legacy file exists; retrying next launch");
            return;
        }
        // commit(), not apply(): the old copies must not be removed
        // before the new store is safely on disk.
        if (secure.edit().putString(KEY_SERVERS_JSON,
                serversToJson(new ArrayList<>(byHost.values()))).commit()) {
            sp.edit().remove(KEY_SERVERS).apply();
            if (hadLegacyFile) {
                appCtx.getSharedPreferences(LEGACY_SECURE_NAME, Context.MODE_PRIVATE)
                        .edit().clear().commit();
                new java.io.File(appCtx.getApplicationInfo().dataDir,
                        "shared_prefs/" + LEGACY_SECURE_NAME + ".xml").delete();
            }
        }
    }

    /** The "servers" set from the 3.4-3.5.5 EncryptedSharedPreferences
     *  file, or null if it cannot be opened (e.g. the Keystore key is
     *  gone): then those logins are simply asked for again. */
    private Set<String> readEncryptedLegacyServers() {
        try {
            MasterKey key = new MasterKey.Builder(appCtx)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build();
            SharedPreferences old = EncryptedSharedPreferences.create(appCtx, LEGACY_SECURE_NAME, key,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM);
            return old.getStringSet(KEY_SERVERS, null);
        } catch (Exception e) {
            Log.w(TAG, "3.4-3.5.5 encrypted logins unreadable; user signs in again: " + e);
            return null;
        }
    }

    /** Parse the pre-3.4 string set. Only the first three '|' are
     *  separators: everything after the third belongs to the
     *  password, so a saved "ab|cd" password is recovered in full.
     *  Guest (empty-user) and host-less entries are dropped, the
     *  same rule saveServer always applied; saveServer also kept
     *  one entry per host, so the first one seen is kept. */
    static List<SavedServer> parseLegacyServers(Set<String> legacy) {
        List<SavedServer> out = new ArrayList<>();
        if (legacy == null) return out;
        Set<String> seen = new HashSet<>();
        for (String e : legacy) {
            if (e == null) continue;
            String[] p = e.split("\\|", 4);
            if (p.length < 3 || p[0].isEmpty() || p[2].isEmpty()) continue;
            if (!seen.add(p[0])) continue;
            out.add(new SavedServer(p[0], p[1], p[2], p.length > 3 ? p[3] : ""));
        }
        return out;
    }

    /** Parse the JSON store. Bad JSON or bad entries are skipped,
     *  never a crash — the user is simply asked to sign in again. */
    static List<SavedServer> parseServersJson(String json) {
        List<SavedServer> out = new ArrayList<>();
        if (json == null || json.isEmpty()) return out;
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) {
                org.json.JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                String host = o.optString("host", "");
                if (host.isEmpty()) continue;
                out.add(new SavedServer(host, o.optString("share", ""),
                        o.optString("user", ""), o.optString("pass", "")));
            }
        } catch (JSONException ignored) {
            // Corrupt store — treat as no saved logins.
        }
        return out;
    }

    static String serversToJson(List<SavedServer> servers) {
        JSONArray a = new JSONArray();
        try {
            for (SavedServer s : servers) {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("host", s.host);
                o.put("share", s.share);
                o.put("user", s.user);
                o.put("pass", s.pass);
                a.put(o);
            }
        } catch (JSONException ignored) {
            // put() only throws for NaN numbers; strings never do.
        }
        return a.toString();
    }

    // ---- v8 settings ----

    /** Prefer SMB1 (like stock VLC's "Prefer SMB 1"). Default
     *  FALSE since v3.4 (was true): the router offers every
     *  dialect up to SMB 3.1.1 (nmap, 10 Dec 2026), so SMB2/3 is
     *  the default and SMB1 is now an opt-in escape hatch for
     *  old servers only. Fresh installs get false; an existing
     *  saved choice is untouched. */
    public boolean preferSmb1() { return sp.getBoolean(KEY_PREFER_SMB1, false); }
    public void setPreferSmb1(boolean v) { sp.edit().putBoolean(KEY_PREFER_SMB1, v).apply(); }

    /** Network caching in ms for SMB browsing. VLC's default is 1500. */
    public int networkCachingMs() {
        try { return Integer.parseInt(sp.getString(KEY_NET_CACHING, "1500")); }
        catch (Exception e) { return 1500; }
    }
    public void setNetworkCachingMs(int ms) {
        if (ms < 0) ms = 0;
        if (ms > 60000) ms = 60000;
        sp.edit().putString(KEY_NET_CACHING, String.valueOf(ms)).apply();
    }

    /** Preferred audio language code: "en" (default), "ja", "de", "fr", "es", "none". */
    public String prefAudioLang() { return sp.getString(KEY_AUDIO_LANG, "en"); }
    public void setPrefAudioLang(String v) { sp.edit().putString(KEY_AUDIO_LANG, v == null ? "en" : v).apply(); }

    /** Preferred subtitle language code: "en" (default), "ja", "de", "fr", "es", "none". */
    public String prefSubLang() { return sp.getString(KEY_SUB_LANG, "en"); }
    public void setPrefSubLang(String v) { sp.edit().putString(KEY_SUB_LANG, v == null ? "en" : v).apply(); }

    /** Video screen orientation: "landscape" (default), "automatic", "portrait". */
    public String videoOrientation() { return sp.getString(KEY_ORIENTATION, "landscape"); }
    public void setVideoOrientation(String v) { sp.edit().putString(KEY_ORIENTATION, v == null ? "landscape" : v).apply(); }

    /** Playback history (resume/watched) on/off. Default true. */
    public boolean historyEnabled() { return sp.getBoolean(KEY_HISTORY_ENABLED, true); }
    public void setHistoryEnabled(boolean v) { sp.edit().putBoolean(KEY_HISTORY_ENABLED, v).apply(); }
    /** 4.1: the player's skip forward / back step, in seconds. */
    public int seekStepSec() {
        int v = sp.getInt(KEY_SEEK_STEP, 10);
        return v > 0 ? v : 10;
    }
    public void setSeekStepSec(int v) { sp.edit().putInt(KEY_SEEK_STEP, v).apply(); }
    public boolean homeRecentEnabled() { return sp.getBoolean(KEY_HOME_RECENT, true); }
    public void setHomeRecentEnabled(boolean v) { sp.edit().putBoolean(KEY_HOME_RECENT, v).apply(); }
    /** 4.1.4: show the Videos (All videos) tab in the bottom bar.
     *  Default true. Hiding it also hides the Home search button
     *  (which opens All videos) — see BottomNav / HomeActivity. */
    public boolean videosTabShown() { return sp.getBoolean(KEY_VIDEOS_TAB, true); }
    public void setVideosTabShown(boolean v) { sp.edit().putBoolean(KEY_VIDEOS_TAB, v).apply(); }

    /** v3.4: All Videos also lists videos inside folders that hold a
     *  .nomedia file (Android's media catalogue skips them). Default
     *  false — those folders are usually app caches, stickers and
     *  private media people do not want in a video list. */
    public boolean showNomediaVideos() { return sp.getBoolean(KEY_SHOW_NOMEDIA, false); }
    public void setShowNomediaVideos(boolean v) { sp.edit().putBoolean(KEY_SHOW_NOMEDIA, v).apply(); }

    /** Subtitle size: "small"/"medium"/"large". Default "medium". */
    public String subSize() { return sp.getString(KEY_SUB_SIZE, "medium"); }
    public void setSubSize(String v) { sp.edit().putString(KEY_SUB_SIZE, v == null ? "medium" : v).apply(); }

    /** Subtitle bold. Default false. */
    public boolean subBold() { return sp.getBoolean(KEY_SUB_BOLD, false); }
    public void setSubBold(boolean v) { sp.edit().putBoolean(KEY_SUB_BOLD, v).apply(); }

    /** Custom libVLC options, free text, one per line. Default empty. */
    public String customVlcOptions() { return sp.getString(KEY_CUSTOM_VLC, ""); }
    public void setCustomVlcOptions(String v) { sp.edit().putString(KEY_CUSTOM_VLC, v == null ? "" : v).apply(); }

    /** Verbose/debug libVLC logs to a file in the cache dir. Default false. */
    public boolean verboseLogs() { return sp.getBoolean(KEY_VERBOSE, false); }
    public void setVerboseLogs(boolean v) { sp.edit().putBoolean(KEY_VERBOSE, v).apply(); }

    /** v3.4: delete the verbose libVLC log (cache/vlc.log, written by
     *  PlayerActivity). It can contain play URIs with the SMB login
     *  embedded, so it must not outlive the verbose setting. */
    public static void deleteVlcLog(Context ctx) {
        try { new java.io.File(ctx.getCacheDir(), "vlc.log").delete(); }
        catch (Exception e) { NexLog.survived("delete vlc.log", e); }
    }

    // ---- v10 fast discovery ----

    /** Servers found by earlier scans ("name|ip"), for instant display
     *  while a fresh scan runs. Stock VLC shows known servers instantly
     *  because it listens for announcements; we get the same effect by
     *  remembering what we already found. */
    public Set<String> cachedServers() { return new HashSet<>(sp.getStringSet(KEY_CACHED_SERVERS, new HashSet<>())); }
    public void setCachedServers(Set<String> v) { sp.edit().putStringSet(KEY_CACHED_SERVERS, v).apply(); }

    /** Address of the server whose shares were listed most recently.
     *  Discovery sorts it first; it is remembered from real use, never
     *  written in code. Empty when no server has been listed yet. */
    public String preferredServer() { return sp.getString(KEY_PREFERRED_SERVER, ""); }
    public void setPreferredServer(String v) { sp.edit().putString(KEY_PREFERRED_SERVER, v == null ? "" : v).apply(); }

    /** Share name the user typed for a server ("host|share"), saved
     *  when they open it directly because the server does not list
     *  its shares. Kept separate from the login entries on purpose:
     *  saveServer() drops empty-user (guest) entries, but a guest
     *  still needs their typed share name remembered. */
    public String shareFor(String host) {
        if (host == null) return null;
        for (String e : sp.getStringSet(KEY_SAVED_SHARES, new HashSet<>())) {
            String[] p = e.split("\\|", -1);
            if (p.length >= 2 && p[0].equals(host) && !p[1].isEmpty()) return p[1];
        }
        return null;
    }
    public void setShareName(String host, String share) {
        if (host == null || host.isEmpty()) return;
        Set<String> all = new HashSet<>(sp.getStringSet(KEY_SAVED_SHARES, new HashSet<>()));
        Set<String> kept = new HashSet<>();
        for (String e : all) {
            String[] p = e.split("\\|", -1);
            if (p.length > 0 && !p[0].equals(host)) kept.add(e);
        }
        if (share != null && !share.isEmpty()) kept.add(host + "|" + share);
        sp.edit().putStringSet(KEY_SAVED_SHARES, kept).apply();
    }
}
