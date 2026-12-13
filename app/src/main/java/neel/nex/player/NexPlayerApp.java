package neel.nex.player;

import android.app.Application;

import java.io.File;

/** Applies the saved theme (white default; dark, dimm or system) before any Activity starts. */
public class NexPlayerApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        // v3.4: the verbose libVLC log can hold smb://user:password@
        // play URIs — never keep it once verbose logging is off.
        if (!new Prefs(this).verboseLogs()) {
            Prefs.deleteVlcLog(this); // also deletes shared copy
        } else {
            // M8: stale shared-log copies never survive a restart
            // by more than an hour (a mail app may read late).
            try {
                File[] copies = new File(getCacheDir(), "shared-log").listFiles();
                long cutoff = System.currentTimeMillis() - 60L * 60L * 1000L;
                if (copies != null) for (File c : copies) {
                    if (c.isFile() && c.lastModified() < cutoff) c.delete();
                }
            } catch (Exception ignored) {}
        }
        // 5.0.7-test: Subtitle Downloader module removed entirely;
        // wipe its downloaded files and settings, no traces.
        try {
            deleteTree(new File(getFilesDir(), "subtitle_module"));
            getSharedPreferences("subtitle_module", MODE_PRIVATE).edit().clear().apply();
        } catch (Exception ignored) {}
        Prefs prefs = new Prefs(this);
        // 4.1: white / dark / dimm / system (Dimm is applied per screen
        // by ThemedActivity; here only the app-wide night mode is set).
        Themes.applyNightMode(prefs.theme());
        // 5.0.16-test: launcher alias must match the applied
        // module theme (or default). No-op when already correct;
        // heals drift after app updates. Modules/data untouched.
        ThemeLauncher.reconcile(this);
    }

    private void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }
}
