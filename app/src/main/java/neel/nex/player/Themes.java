package neel.nex.player;

import android.app.Activity;
import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.drawable.Drawable;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.content.res.AppCompatResources;

/**
 * 4.1: the three designed themes (docs/DESIGN_SPEC.md §1) plus "follow
 * the phone". Prefs.theme() stores one of THEMES:
 *  - white  -> Theme.NexPlayer, night mode off
 *  - dark   -> Theme.NexPlayer, night mode on (values-night colours)
 *  - dimm   -> Theme.NexPlayer.Dimm, night mode off
 *  - system -> Theme.NexPlayer, night mode follows the phone
 * Night mode is app-wide (AppCompatDelegate); Dimm is a theme overlay
 * each ThemedActivity applies in onCreate before inflating its layout.
 */
public final class Themes {
    public static final String WHITE = "white";
    public static final String DARK = "dark";
    public static final String DIMM = "dimm";
    public static final String SYSTEM = "system";

    private Themes() {}

    /** Set the app-wide night mode for the saved theme. */
    public static void applyNightMode(String theme) {
        int mode;
        if (DARK.equals(theme)) mode = AppCompatDelegate.MODE_NIGHT_YES;
        else if (SYSTEM.equals(theme)) mode = AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        else mode = AppCompatDelegate.MODE_NIGHT_NO;
        if (AppCompatDelegate.getDefaultNightMode() != mode) {
            AppCompatDelegate.setDefaultNightMode(mode);
        }
    }

    /** Apply the Dimm overlay if needed; call before super.onCreate(). */
    public static void applyTo(Activity a, String theme) {
        if (DIMM.equals(theme)) a.setTheme(R.style.Theme_NexPlayer_Dimm);
    }

    /** Resolve a ?attr colour (e.g. R.attr.nexText) in this context's theme. */
    public static int color(Context ctx, int attr) {
        TypedArray ta = ctx.obtainStyledAttributes(new int[]{attr});
        try {
            return ta.getColor(0, 0xFF000000);
        } finally {
            ta.recycle();
        }
    }

    /** A drawable resolved against this context's theme (so ?attr works). */
    public static Drawable drawable(Context ctx, int res) {
        return AppCompatResources.getDrawable(ctx, res);
    }
}
