package neel.nex.player;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.security.crypto.EncryptedSharedPreferences;



/** NexPlayer settings + saved servers + pinned favourites (SharedPreferences). */
/** Chunk of Prefs — split for size only; behavior identical to the
 *  original single file. See Prefs for the assembled class. */
abstract class PrefsKeysChunk {
    protected static final String TAG = "NexPlayerPrefs";
    protected static final String NAME = "nexplayer";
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
    // Sidecar use-times for the two folder stores (folder URI ->
    // ms), so the 1,000-entry cap can prune oldest first without
    // changing the main/backup format (URI -> track name).
    public static final String KEY_FOLDER_SUBS_TS = "folder_subtitle_json_ts";
    public static final String KEY_FOLDER_AUDIO_TS = "folder_audio_json_ts";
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
    // Last-known-good backup of favorites_json, like
    // KEY_HISTORY_BAK: the previous string, copied before each
    // overwrite only if it still parses as a JSON array.
    public static final String KEY_FAVORITES_JSON_BAK = "favorites_json_bak";
    // LEGACY (pre-3.4): plain-text "host|share|user|pass" entries.
    // Read ONCE by migrateServersOnce() and then deleted.
    static final String KEY_SERVERS = "servers";
    // Saved logins live in their own file, excluded from backup:
    // JSON array of {"host","share","user","pass"}, pass sealed by
    // SecretStore.
    static final String LOGINS_NAME = "nexplayer_logins";
    static final String KEY_SERVERS_JSON = "servers_json";
    // Last-known-good backup of servers_json, in the SAME logins
    // file (excluded from backup/transfer with it).
    static final String KEY_SERVERS_JSON_BAK = "servers_json_bak";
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
    public static final String KEY_MODULES_TAB = "show_modules_tab"; // test: Modules bottom-nav tab, default false
    public static final String KEY_SHOW_NOMEDIA = "show_nomedia_videos"; // v3.4, default false
    public static final String KEY_HIDDEN_PRIVATE = "hidden_folders_private"; // 4.5.2, default false
    public static final String KEY_SUB_SIZE = "sub_size"; // "small"/"medium"/"large", default medium
    public static final String KEY_SUB_BOLD = "sub_bold"; // default false
    public static final String KEY_CUSTOM_VLC = "custom_vlc"; // free-text libVLC options, one per line
    public static final String KEY_VERBOSE = "verbose_logs"; // default false
    public static final String KEY_SMB_SIGNING = "smb_signing_mode"; // "off"/"on"/"smart" (SmbSigning), default smart
    // v10: servers found by earlier scans, for instant discovery.
    // Entries "name|ip" — shown immediately while a fresh scan runs.
    public static final String KEY_CACHED_SERVERS = "cached_servers";
    public static final String KEY_PREFERRED_SERVER = "preferred_server"; // address of the last successfully listed server — sorted first, never hardcoded
    public static final String KEY_SAVED_SHARES = "saved_shares"; // entries "host|share" — share names the USER typed, one per server

    protected final SharedPreferences sp;
    protected final Context appCtx;
    protected final SharedPreferences secure;

    // Typed getters that survive a wrong-typed stored value
    // (restored/tampered prefs): ClassCastException -> default.
    protected static String safeString(SharedPreferences p, String k, String def) {
        try { String v = p.getString(k, def); return v == null ? def : v; }
        catch (Exception e) { return def; }
    }
    protected static boolean safeBoolean(SharedPreferences p, String k, boolean def) {
        try { return p.getBoolean(k, def); } catch (Exception e) { return def; }
    }
    protected static int safeInt(SharedPreferences p, String k, int def) {
        try { return p.getInt(k, def); } catch (Exception e) { return def; }
    }
    protected static long safeLong(SharedPreferences p, String k, long def) {
        try { return p.getLong(k, def); } catch (Exception e) { return def; }
    }
    protected static java.util.Set<String> safeStringSet(
            SharedPreferences p, String k, java.util.Set<String> def) {
        try {
            java.util.Set<String> v = p.getStringSet(k, def);
            return v == null ? def : v;
        } catch (Exception e) { return def; }
    }

    public PrefsKeysChunk(Context ctx) {
        appCtx = ctx.getApplicationContext();
        sp = appCtx.getSharedPreferences(NAME, Context.MODE_PRIVATE);
        secure = appCtx.getSharedPreferences(LOGINS_NAME, Context.MODE_PRIVATE);
    }
}
