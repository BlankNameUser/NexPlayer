package neel.nex.player;

import android.app.Application;

import androidx.appcompat.app.AppCompatDelegate;

/** Applies the saved theme (white default, dark optional) before any Activity starts. */
public class NexPlayerApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        // v3.4: the verbose libVLC log can hold smb://user:password@
        // play URIs — never keep it once verbose logging is off.
        if (!new Prefs(this).verboseLogs()) Prefs.deleteVlcLog(this);
        Prefs prefs = new Prefs(this);
        AppCompatDelegate.setDefaultNightMode(
                prefs.isDark() ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);
    }
}
