package neel.nex.player;

import android.app.Application;

import androidx.appcompat.app.AppCompatDelegate;

/** Applies the saved theme (white default, dark optional) before any Activity starts. */
public class NexPlayerApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        Prefs prefs = new Prefs(this);
        AppCompatDelegate.setDefaultNightMode(
                prefs.isDark() ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);
    }
}
