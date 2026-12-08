package neel.nex.player;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

/** NexPlayer settings + saved servers + pinned favourites (SharedPreferences). */
public class Prefs {
    private static final String NAME = "nexplayer";
    public static final String KEY_FIRST_RUN = "first_run_done";
    public static final String KEY_THEME = "theme"; // "white" (default) or "dark"
    public static final String KEY_HW = "hw";       // "full" (default), "decoding", "auto", "disabled"
    public static final String KEY_AUDIO = "audio"; // "audiotrack" (default, v7) or "opensles"
    public static final String KEY_HISTORY = "history_json";
    // v1.3 (TV only): per-folder subtitle track preference, JSON object
    // folder URI -> track name (or "__disabled__" = subtitles off).
    // Same storage approach as history_json — no database. Keys are
    // the folder's own URI at runtime, never a hardcoded folder name.
    public static final String KEY_FOLDER_SUBS = "folder_subtitle_json";
    public static final String KEY_FAVORITES = "favorites"; // entries "label|uri"
    public static final String KEY_SERVERS = "servers";     // entries "host|share|user|pass"
    // v8 settings.
    public static final String KEY_PREFER_SMB1 = "prefer_smb1"; // default true, like stock VLC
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

    public Prefs(Context ctx) {
        sp = ctx.getApplicationContext().getSharedPreferences(NAME, Context.MODE_PRIVATE);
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

    /** v1.3 (TV only): per-folder subtitle preference JSON (see
     *  KEY_FOLDER_SUBS). "{}" when nothing was ever picked. */
    public String folderSubtitleJson() { return sp.getString(KEY_FOLDER_SUBS, "{}"); }
    public void setFolderSubtitleJson(String json) { sp.edit().putString(KEY_FOLDER_SUBS, json).apply(); }

    public Set<String> favorites() { return new HashSet<>(sp.getStringSet(KEY_FAVORITES, new HashSet<>())); }
    public void setFavorites(Set<String> v) { sp.edit().putStringSet(KEY_FAVORITES, v).apply(); }

    public Set<String> servers() { return new HashSet<>(sp.getStringSet(KEY_SERVERS, new HashSet<>())); }
    public void setServers(Set<String> v) { sp.edit().putStringSet(KEY_SERVERS, v).apply(); }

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

    /** Prefer SMB1 (like stock VLC's "Prefer SMB 1", checked by default).
     *  The home router's Samba negotiates SMB1; libsmb2-only clients fail
     *  at negotiate while VLC works. Default true. */
    public boolean preferSmb1() { return sp.getBoolean(KEY_PREFER_SMB1, true); }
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
