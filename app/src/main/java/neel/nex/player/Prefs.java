package neel.nex.player;

import android.content.Context;
import android.content.SharedPreferences;



import java.util.HashSet;
import java.util.Set;

/** NexPlayer settings + saved servers + pinned favourites (SharedPreferences). */
public class Prefs  extends PrefsMigrationChunk {
    public Prefs(Context ctx) { super(ctx); }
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

    /** Continue watching card on Home on/off (saving always
     *  happens in the background). Default true. */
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

    /** 4.5.2: keep hidden (dot) folders private — hidden-folder
     *  items stay out of Home, All Videos and history surfaces,
     *  and playing one records nothing at all (no history/resume,
     *  no track memory). Browsing into the folder is governed by
     *  the separate show-hidden setting above. Default false:
     *  behaviour is exactly as before unless switched on. */
    public boolean hiddenFoldersPrivate() { return sp.getBoolean(KEY_HIDDEN_PRIVATE, false); }
    public void setHiddenFoldersPrivate(boolean v) { sp.edit().putBoolean(KEY_HIDDEN_PRIVATE, v).apply(); }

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

    // ------------------------------------------------------ 4.5.3 updates
    // Daily update check state: last successful check day (local
    // yyyy-MM-dd), the waiting update (tag/changelog/APK asset) for
    // the red dot + dialog, and the DownloadManager id so progress
    // and Install now survive dialog dismissal and app restarts.
    public String updateCheckDay() { return sp.getString("update_check_day", ""); }
    public void setUpdateCheckDay(String v) { sp.edit().putString("update_check_day", v == null ? "" : v).apply(); }
    public String updateTag() { return sp.getString("update_tag", ""); }
    public String updateReleaseUrl() { return sp.getString("update_release_url", ""); }
    public String updateChangelog() { return sp.getString("update_changelog", ""); }
    public String updateApkName() { return sp.getString("update_apk_name", ""); }
    public String updateApkUrl() { return sp.getString("update_apk_url", ""); }
    public long updateApkSize() { return sp.getLong("update_apk_size", 0); }
    public long updateDownloadId() { return sp.getLong("update_download_id", -1); }
    public void setUpdateDownloadId(long id) { sp.edit().putLong("update_download_id", id).apply(); }
    public void saveUpdateAvailable(String tag, String releaseUrl, String changelog,
                                    String apkName, String apkUrl, long apkSize) {
        sp.edit().putString("update_tag", tag == null ? "" : tag)
                .putString("update_release_url", releaseUrl == null ? "" : releaseUrl)
                .putString("update_changelog", changelog == null ? "" : changelog)
                .putString("update_apk_name", apkName == null ? "" : apkName)
                .putString("update_apk_url", apkUrl == null ? "" : apkUrl)
                .putLong("update_apk_size", apkSize).apply();
    }
    public void clearUpdateAvailable() {
        sp.edit().remove("update_tag").remove("update_release_url")
                .remove("update_changelog").remove("update_apk_name")
                .remove("update_apk_url").remove("update_apk_size")
                .remove("update_download_id").apply();
    }
}
