package neel.nex.player;

import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

/**
 * 4.1: base for every themed (non-player) screen. Applies the Dimm
 * overlay before the layout is inflated, and recreates itself when the
 * user picks another theme while it sits in the back stack. White, Dark
 * and System switch through night mode, which AppCompat already
 * recreates for; Dimm is a theme overlay, which only this class can.
 */
public abstract class ThemedActivity extends AppCompatActivity {
    private String createdTheme;
    private int createdThemeVersion;

    @Override protected void onCreate(Bundle savedInstanceState) {
        createdTheme = new Prefs(this).theme();
        createdThemeVersion = ThemeEngine.version(this);
        Themes.applyTo(this, createdTheme);
        super.onCreate(savedInstanceState);
    }

    @Override protected void onPostCreate(Bundle savedInstanceState) {
        super.onPostCreate(savedInstanceState);
        ThemeEngine.decorate(this);
    }

    @Override protected void onResume() {
        super.onResume();
        String now = new Prefs(this).theme();
        int version = ThemeEngine.version(this);
        if (createdTheme != null && (!createdTheme.equals(now)
                || version != createdThemeVersion)
                && (Themes.DIMM.equals(now) || Themes.DIMM.equals(createdTheme)
                    || Themes.MODULE.equals(now) || Themes.MODULE.equals(createdTheme)
                    || version != createdThemeVersion)) {
            createdTheme = now;
            createdThemeVersion = version;
            recreate();
            return;
        }
        // Dynamic rows (lists, dialogs' hosts) get the frosted pass.
        getWindow().getDecorView().post(() -> ThemeEngine.decorate(this));
    }

    /** Call after the user picks a theme on this screen. */
    protected void onThemeChosen(String theme) {
        // Picking a built-in theme removes any module theme cleanly.
        if (!Themes.MODULE.equals(theme)) ThemeEngine.clear(this, null);
        new Prefs(this).setTheme(theme);
        Themes.applyNightMode(theme);
        if (!theme.equals(createdTheme)
                && (Themes.DIMM.equals(theme) || Themes.DIMM.equals(createdTheme)
                    || Themes.MODULE.equals(createdTheme))) {
            createdTheme = theme;
            createdThemeVersion = ThemeEngine.version(this);
            recreate();
        }
    }
}
