package neel.nex.player;

import android.app.Application;

/** Applies the saved theme (white default; dark, dimm or system) before any Activity starts. */
public class NexPlayerApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        // v3.4: the verbose libVLC log can hold smb://user:password@
        // play URIs — never keep it once verbose logging is off.
        if (!new Prefs(this).verboseLogs()) Prefs.deleteVlcLog(this);
        Prefs prefs = new Prefs(this);
        // 4.1: white / dark / dimm / system (Dimm is applied per screen
        // by ThemedActivity; here only the app-wide night mode is set).
        Themes.applyNightMode(prefs.theme());
    }
}
