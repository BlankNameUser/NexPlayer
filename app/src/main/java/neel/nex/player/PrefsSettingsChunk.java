package neel.nex.player;

import android.content.Context;
import android.content.SharedPreferences;




/** NexPlayer settings + saved servers + pinned favourites (SharedPreferences). */
/** Chunk of Prefs — split for size only; behavior identical to the
 *  original single file. See Prefs for the assembled class. */
abstract class PrefsSettingsChunk extends PrefsKeysChunk {
    protected PrefsSettingsChunk(Context ctx) { super(ctx); }
    public boolean isFirstRunDone() { return safeBoolean(sp, KEY_FIRST_RUN, false); }
    public void setFirstRunDone() { sp.edit().putBoolean(KEY_FIRST_RUN, true).apply(); }

    /** 4.1: folder sort order (design §4.5 "Name A–Z"): see ItemSource.SORT_*. */
    public int folderSort() { return safeInt(sp, "folder_sort", 0); }
    public void setFolderSort(int v) { sp.edit().putInt("folder_sort", v).apply(); }

    /** SMB signing mode (Settings > Advanced segmented selector):
     *  "off" / "on" / "smart" — see SmbSigning. Default Smart:
     *  signed browse/login, fast unsigned bulk copy. Unknown
     *  stored values normalize to Smart, never to Off. */
    public String smbSigningMode() {
        return SmbSigning.normalize(safeString(sp, KEY_SMB_SIGNING, SmbSigning.DEFAULT));
    }
    public void setSmbSigningMode(String v) {
        sp.edit().putString(KEY_SMB_SIGNING, SmbSigning.normalize(v)).apply();
    }

    public String theme() { return safeString(sp, KEY_THEME, "white"); }
    public void setTheme(String v) { sp.edit().putString(KEY_THEME, v).apply(); }
    public boolean isDimm() { return "dimm".equals(theme()); }

    public String hwAccel() { return safeString(sp, KEY_HW, "full"); }
    public void setHwAccel(String v) { sp.edit().putString(KEY_HW, v).apply(); }

    // v7: stock VLC Android's default output is AudioTrack, and
    // OpenSL ES is deprecated on modern Android — its clock jitter can
    // make libVLC drop video frames to stay in sync. Fresh installs
    // now default to AudioTrack; an existing saved choice is untouched.
    public String audioOut() { return safeString(sp, KEY_AUDIO, "audiotrack"); }
    public void setAudioOut(String v) { sp.edit().putString(KEY_AUDIO, v).apply(); }

    public String historyJson() { return safeString(sp, KEY_HISTORY, "{}"); }
    public void setHistoryJson(String json) { sp.edit().putString(KEY_HISTORY, json).apply(); }

    /** v3.5.5: the backup history string (last known-good). "{}"
     *  when nothing was ever backed up. */
    /** 4.5.6: synchronous history commit for player finish. */
    public void commitHistoryJson(String json, String bak) {
        sp.edit().putString(KEY_HISTORY, json)
                .putString(KEY_HISTORY_BAK, bak).commit();
    }
    public String historyJsonBak() { return safeString(sp, KEY_HISTORY_BAK, "{}"); }
    public void setHistoryJsonBak(String json) { sp.edit().putString(KEY_HISTORY_BAK, json).apply(); }

    /** v1.3 (TV only): per-folder subtitle preference JSON (see
     *  KEY_FOLDER_SUBS). "{}" when nothing was ever picked. */
    public String folderSubtitleJson() { return safeString(sp, KEY_FOLDER_SUBS, "{}"); }
    public void setFolderSubtitleJson(String json) { sp.edit().putString(KEY_FOLDER_SUBS, json).apply(); }
    public String folderSubtitleJsonBak() { return safeString(sp, KEY_FOLDER_SUBS_BAK, "{}"); }
    public void setFolderSubtitleJsonBak(String json) { sp.edit().putString(KEY_FOLDER_SUBS_BAK, json).apply(); }
    public String folderSubtitleJsonTs() { return safeString(sp, KEY_FOLDER_SUBS_TS, "{}"); }
    public void setFolderSubtitleJsonTs(String json) { sp.edit().putString(KEY_FOLDER_SUBS_TS, json).apply(); }

    /** v4.0.3: per-folder audio preference JSON (see
     *  KEY_FOLDER_AUDIO) — the mirror of folderSubtitleJson.
     *  "{}" when nothing was ever picked. */
    public String folderAudioJson() { return safeString(sp, KEY_FOLDER_AUDIO, "{}"); }
    public void setFolderAudioJson(String json) { sp.edit().putString(KEY_FOLDER_AUDIO, json).apply(); }
    public String folderAudioJsonBak() { return safeString(sp, KEY_FOLDER_AUDIO_BAK, "{}"); }
    public void setFolderAudioJsonBak(String json) { sp.edit().putString(KEY_FOLDER_AUDIO_BAK, json).apply(); }
    public String folderAudioJsonTs() { return safeString(sp, KEY_FOLDER_AUDIO_TS, "{}"); }
    public void setFolderAudioJsonTs(String json) { sp.edit().putString(KEY_FOLDER_AUDIO_TS, json).apply(); }

    /** v4.0.2: per-file audio + subtitle track preferences (see
     *  TrackPrefs) — one JSON object, file URI -> {"audio", "sub",
     *  "updated"}. "{}" when nothing was ever picked. The backup
     *  holds the last known-good string, exactly like
     *  KEY_HISTORY_BAK for history. */
    public String trackPrefsJson() { return safeString(sp, KEY_TRACK_PREFS, "{}"); }
    public void setTrackPrefsJson(String json) { sp.edit().putString(KEY_TRACK_PREFS, json).apply(); }
    public String trackPrefsJsonBak() { return safeString(sp, KEY_TRACK_PREFS_BAK, "{}"); }
    public void setTrackPrefsJsonBak(String json) { sp.edit().putString(KEY_TRACK_PREFS_BAK, json).apply(); }

    /** v3.2: favourites in PIN ORDER — first pinned = first
     *  shown, in the home row AND the picker (both read this
     *  same list, so they always agree). No sorting anywhere:
     *  the list IS the order. Duplicates and blank entries are
     *  dropped on read, so a corrupt store can never show a
     *  favourite twice. */
}
