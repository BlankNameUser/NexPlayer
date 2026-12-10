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
    // v3.4: the saved SMB logins live in this SEPARATE encrypted
    // prefs file, not in the plain "nexplayer" file (see servers()
    // below). The file name is fixed; the key lives in the Android
    // Keystore and never travels with the file (see secureSp()).
    private static final String SECURE_NAME = "nexplayer_secure";
    public static final String KEY_FIRST_RUN = "first_run_done";
    public static final String KEY_THEME = "theme"; // "white" (default) or "dark"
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
    public static final String KEY_FAVORITES = "favorites"; // v3.2: LEGACY unordered string set of "label|uri" entries — read ONCE by migrateFavoritesOnce() and then never again. Do not use as the source of truth.
    // v3.2: favourites in PIN ORDER (first pinned = first shown),
    // stored as a JSON array string of "label|uri" entries. A
    // StringSet has no order at all — that is why the order
    // shuffled before 3.1, and why 3.1's alphabetical sort was
    // the wrong fix (Neel wants first-added-first). Same storage
    // approach as history_json / folder_subtitle_json.
    public static final String KEY_FAVORITES_JSON = "favorites_json";
    public static final String KEY_SERVERS = "servers";     // entries "host|share|user|pass"
    // v8 settings.
    public static final String KEY_PREFER_SMB1 = "prefer_smb1"; // default false since v3.4 (SMB2/3 default); true = force SMB1, escape hatch for old servers
    public static final String KEY_NET_CACHING = "net_caching_ms"; // default 1500, like VLC
    public static final String KEY_AUDIO_LANG = "audio_lang"; // "en" default, "none" = off
    public static final String KEY_SUB_LANG = "sub_lang";     // "en" default, "none" = off
    public static final String KEY_ORIENTATION = "orientation"; // "landscape" default, "automatic", "portrait"
    public static final String KEY_HISTORY_ENABLED = "history_enabled"; // default true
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
    // v3.4: lazily created encrypted prefs (see secureSp()). Null
    // means "not tried yet"; secureFailed sticks once creation has
    // failed, so every call does not retry the Keystore forever.
    private SharedPreferences secureSp;
    private boolean secureFailed;

    public Prefs(Context ctx) {
        appCtx = ctx.getApplicationContext();
        sp = appCtx.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    /** v3.4: the encrypted store for saved SMB logins, or null when
     *  encryption is unavailable on this device. Created lazily on
     *  first use (MasterKey + EncryptedSharedPreferences touch the
     *  Keystore and disk, so they must never run in a field
     *  initializer — same rule as the v1.6 JCIFS lesson). The key
     *  is AES256_GCM in the Android Keystore (API 23+, minSdk 23
     *  since v3.4); the encrypted file is useless without it.
     *  Two failure modes, both handled, never a crash:
     *  - the file exists but cannot be decrypted (e.g. restored
     *    from an auto-backup onto another device, where the key
     *    does not travel): the corrupt file is deleted and a
     *    fresh store is created — the user signs in again once,
     *    exactly like a fresh install.
     *  - the Keystore itself cannot be used: null is returned
     *    and callers fall back to the plain prefs (the pre-v3.4
     *    behaviour) so the app keeps working. */
    private synchronized SharedPreferences secureSp() {
        if (secureSp != null) return secureSp;
        if (secureFailed) return null;
        try {
            MasterKey key = new MasterKey.Builder(appCtx)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build();
            secureSp = EncryptedSharedPreferences.create(appCtx, SECURE_NAME, key,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM);
            return secureSp;
        } catch (Exception e) {
            Log.w(TAG, "Encrypted prefs unusable, deleting and retrying once: " + e);
            try {
                appCtx.deleteSharedPreferences(SECURE_NAME);
                MasterKey key = new MasterKey.Builder(appCtx)
                        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build();
                secureSp = EncryptedSharedPreferences.create(appCtx, SECURE_NAME, key,
                        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM);
                return secureSp;
            } catch (Exception e2) {
                Log.e(TAG, "Encrypted prefs unavailable, falling back to plain prefs", e2);
                secureFailed = true;
                return null;
            }
        }
    }

    public boolean isFirstRunDone() { return sp.getBoolean(KEY_FIRST_RUN, false); }
    public void setFirstRunDone() { sp.edit().putBoolean(KEY_FIRST_RUN, true).apply(); }

    public String theme() { return sp.getString(KEY_THEME, "white"); }
    public void setTheme(String v) { sp.edit().putString(KEY_THEME, v).apply(); }
    public boolean isDark() { return "dark".equals(theme()); }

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

    /** v3.4: saved servers ("host|share|user|pass") are stored
     *  ENCRYPTED in the secure prefs (see secureSp()), never in
     *  the plain prefs. The one exception is the migration below:
     *  a pre-v3.4 install has the set in the plain prefs, and it
     *  is carried over lazily on the first read — then the plain
     *  key is deleted, so the password stops existing in
     *  plaintext anywhere on disk. If encryption is unavailable
     *  (secureSp() null), the plain prefs are used exactly as
     *  before v3.4, so the app keeps working. Callers see no
     *  difference: same entries, same format, same methods. */
    public Set<String> servers() {
        SharedPreferences secure = secureSp();
        if (secure == null) return new HashSet<>(sp.getStringSet(KEY_SERVERS, new HashSet<>()));
        migrateServersOnce(secure);
        return new HashSet<>(secure.getStringSet(KEY_SERVERS, new HashSet<>()));
    }

    public void setServers(Set<String> v) {
        SharedPreferences secure = secureSp();
        if (secure == null) {
            sp.edit().putStringSet(KEY_SERVERS, v).apply();
            return;
        }
        migrateServersOnce(secure);
        secure.edit().putStringSet(KEY_SERVERS, v).apply();
    }

    /** One-time migration of the pre-v3.4 plaintext servers set
     *  into the encrypted store. Runs lazily on the first
     *  servers()/setServers() call after the update, and only
     *  when the encrypted store has no servers key yet:
     *  - plain set present: every entry is carried over, none
     *    lost, then the plain key is deleted.
     *  - plain set absent: nothing to carry — the encrypted
     *    store stays empty and this runs again harmlessly (two
     *    contains() checks) until the first server is saved.
     *  Idempotent: two Prefs instances migrating at once write
     *  the same set and delete the same key. */
    private void migrateServersOnce(SharedPreferences secure) {
        if (secure.contains(KEY_SERVERS)) return;
        Set<String> old = sp.getStringSet(KEY_SERVERS, null);
        if (old == null || old.isEmpty()) return;
        secure.edit().putStringSet(KEY_SERVERS, new HashSet<>(old)).apply();
        sp.edit().remove(KEY_SERVERS).apply();
    }

    /** Save (or replace) one server entry, keyed by host — one entry per
     *  host, so a stale empty/guest entry can never shadow real creds.
     *  Entries are "host|share|user|pass". Empty-user entries are NOT
     *  saved as credentials: guest is not a saved login. */
    public void saveServer(String host, String share, String user, String pass) {
        if (host == null || host.isEmpty()) return;
        Set<String> all = servers();
        Set<String> kept = new HashSet<>();
        for (String e : all) {
            String[] p = e.split("\\|", -1);
            if (p.length > 0 && !p[0].equals(host)) kept.add(e);
        }
        if (user != null && !user.isEmpty()) {
            kept.add(host + "|" + (share == null ? "" : share) + "|" + user + "|" + (pass == null ? "" : pass));
        }
        setServers(kept);
    }

    /** Remove every saved entry for a host (used when its creds fail). */
    public void removeServer(String host) {
        if (host == null) return;
        Set<String> kept = new HashSet<>();
        for (String e : servers()) {
            String[] p = e.split("\\|", -1);
            if (p.length > 0 && !p[0].equals(host)) kept.add(e);
        }
        setServers(kept);
    }

    /** [user, pass] saved for a host, or null. Guest/empty-user entries
     *  never count as saved credentials — the user must be asked. */
    public String[] credsFor(String host) {
        if (host == null) return null;
        String[] best = null;
        for (String e : servers()) {
            String[] p = e.split("\\|", -1);
            if (p.length >= 4 && p[0].equals(host) && p[2] != null && !p[2].isEmpty()) {
                if (best == null) best = new String[]{p[2], p[3]};
            }
        }
        return best;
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
