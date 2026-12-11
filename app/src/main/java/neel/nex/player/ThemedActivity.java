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

    @Override protected void onCreate(Bundle savedInstanceState) {
        createdTheme = new Prefs(this).theme();
        Themes.applyTo(this, createdTheme);
        super.onCreate(savedInstanceState);
    }

    @Override protected void onResume() {
        super.onResume();
        String now = new Prefs(this).theme();
        if (createdTheme != null && !createdTheme.equals(now)
                && (Themes.DIMM.equals(now) || Themes.DIMM.equals(createdTheme))) {
            createdTheme = now;
            recreate();
        }
    }

    /** Call after the user picks a theme on this screen. */
    protected void onThemeChosen(String theme) {
        new Prefs(this).setTheme(theme);
        Themes.applyNightMode(theme);
        if (!theme.equals(createdTheme)
                && (Themes.DIMM.equals(theme) || Themes.DIMM.equals(createdTheme))) {
            createdTheme = theme;
            recreate();
        }
    }
}
