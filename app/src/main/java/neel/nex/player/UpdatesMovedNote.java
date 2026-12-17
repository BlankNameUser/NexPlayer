package neel.nex.player;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.appcompat.app.AlertDialog;

/** 5.1: the update checker became an optional module. Someone coming
 *  from 5.0.x (any old update_* key on file) is told once; removing
 *  the old keys is what marks the note as shown, so a fresh install
 *  never sees it and the app keeps no update state of its own. */
final class UpdatesMovedNote {
    private UpdatesMovedNote() {}

    static final String[] LEGACY_KEYS = {
            "update_check_day", "update_tag", "update_release_url", "update_changelog",
            "update_apk_name", "update_apk_url", "update_apk_size", "update_download_id"};

    static final String TEXT = "Update checks are now an optional module. Install Updates "
            + "from the Modules tab, or check GitHub in About.";

    /** True when any legacy key existed; removes them all. */
    static boolean consume(SharedPreferences sp) {
        if (sp == null) return false;
        boolean had = false;
        for (String k : LEGACY_KEYS) if (sp.contains(k)) { had = true; break; }
        if (!had) return false;
        SharedPreferences.Editor e = sp.edit();
        for (String k : LEGACY_KEYS) e.remove(k);
        e.apply();
        return true;
    }

    static void maybeShow(Activity a) {
        try {
            SharedPreferences sp = a.getSharedPreferences("nexplayer", Context.MODE_PRIVATE);
            if (!consume(sp)) return;
            new AlertDialog.Builder(a)
                    .setTitle(R.string.about_updates)
                    .setMessage(TEXT)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
        } catch (Throwable t) {
            NexLog.survived("updates moved note", t);
        }
    }
}
