package neel.nex.player.modules.skipintro;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;

import neel.nex.player.modules.host.ModuleHost;

/** View factories for the Skip Intro screens (copied from the Updates module), styled like the app's own
 *  module screens (SMB Server): frosted cards over the host palette,
 *  a 52dp accent primary button, soft capsule buttons, a rounded 6dp
 *  progress bar, and a visible focus ring for TV D-pad. Works with a
 *  null palette (falls back to neutral dark colours). */
final class SkipUi {
    private SkipUi() {}

    /** Neutral fallback when the host gives no palette. */
    static ModuleHost.Palette orDefault(ModuleHost.Palette p) {
        if (p != null) return p;
        return new ModuleHost.Palette(0xFF121212, 0xFF1E1E1E, 0xFFFFFFFF, 0xFFB0B0B0,
                0xFF3D7BFF, 0xFF6FA0FF, 0xFF444444, 0xFF1F2A44, 0xFFFFFFFF);
    }

    static int dp(Activity a, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                a.getResources().getDisplayMetrics()));
    }

    static int alpha(int color, int a) {
        return (a << 24) | (color & 0x00FFFFFF);
    }

    static LinearLayout.LayoutParams full() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    static TextView text(Activity a, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    /** A frosted card with a small accent heading. */
    static LinearLayout card(Activity a, ModuleHost.Palette p, LinearLayout parent, String title) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(a, 18), dp(a, 16), dp(a, 18), dp(a, 18));
        GradientDrawable g = new GradientDrawable();
        g.setColor(alpha(p.surface, 0xDB));
        g.setCornerRadius(dp(a, 22));
        g.setStroke(Math.max(1, dp(a, 1)), alpha(p.accent, 0x40));
        card.setBackground(g);
        LinearLayout.LayoutParams lp = full();
        lp.topMargin = dp(a, 14);
        card.setLayoutParams(lp);
        if (title != null) {
            TextView head = text(a, title.toUpperCase(java.util.Locale.ROOT), 12, p.focus, true);
            head.setLetterSpacing(0.06f);
            head.setPadding(0, 0, 0, dp(a, 10));
            card.addView(head);
        }
        parent.addView(card);
        return card;
    }

    /** "Label ........ value" row. Returns the value view. */
    static TextView row(Activity a, ModuleHost.Palette p, LinearLayout parent, String label,
                        String value) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(a, 5), 0, dp(a, 5));
        TextView l = text(a, label, 15, p.secondary, false);
        row.addView(l, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView v = text(a, value, 15, p.text, true);
        row.addView(v);
        parent.addView(row, full());
        return v;
    }

    /** Small "Update available" capsule. */
    static TextView badge(Activity a, ModuleHost.Palette p, String s) {
        TextView t = text(a, s, 12, p.focus, true);
        t.setPadding(dp(a, 10), dp(a, 3), dp(a, 10), dp(a, 3));
        GradientDrawable g = new GradientDrawable();
        g.setColor(alpha(p.accentSoft, 0xE6));
        g.setCornerRadius(dp(a, 999));
        t.setBackground(g);
        return t;
    }

    /** A message box (results, errors). */
    static TextView note(Activity a, ModuleHost.Palette p, String s) {
        TextView t = text(a, s, 14, p.text, false);
        t.setPadding(dp(a, 14), dp(a, 12), dp(a, 14), dp(a, 12));
        GradientDrawable g = new GradientDrawable();
        g.setColor(alpha(p.accentSoft, 0xE6));
        g.setCornerRadius(dp(a, 14));
        g.setStroke(Math.max(1, dp(a, 1)), alpha(p.accent, 0x59));
        t.setBackground(g);
        LinearLayout.LayoutParams lp = full();
        lp.topMargin = dp(a, 14);
        t.setLayoutParams(lp);
        return t;
    }

    private static GradientDrawable shape(int fill, float radius, int strokePx, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radius);
        if (strokePx > 0) g.setStroke(strokePx, stroke);
        return g;
    }

    private static StateListDrawable states(Drawable normal, Drawable pressed,
                                            Drawable focused, Drawable disabled) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{-android.R.attr.state_enabled}, disabled);
        s.addState(new int[]{android.R.attr.state_pressed}, pressed);
        s.addState(new int[]{android.R.attr.state_focused}, focused);
        s.addState(new int[]{}, normal);
        return s;
    }

    private static void clickable(TextView t) {
        t.setClickable(true);
        t.setFocusable(true);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
    }

    /** Full-width 52dp accent button: the one main action. */
    static TextView primary(Activity a, ModuleHost.Palette p, String label) {
        TextView t = text(a, label, 16, p.onAccent, true);
        clickable(t);
        float r = dp(a, 24);
        int ring = Math.max(2, dp(a, 3));
        t.setBackground(states(
                shape(p.accent, r, 0, 0),
                shape(alpha(p.accent, 0xCC), r, 0, 0),
                shape(p.accent, r, ring, p.text),
                shape(alpha(p.accent, 0x55), r, 0, 0)));
        t.setTextColor(new ColorStateList(
                new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{alpha(p.onAccent, 0xAA), p.onAccent}));
        t.setMinHeight(dp(a, 52));
        t.setPadding(dp(a, 20), 0, dp(a, 20), 0);
        LinearLayout.LayoutParams lp = full();
        lp.topMargin = dp(a, 14);
        t.setLayoutParams(lp);
        return t;
    }

    /** Soft capsule (secondary action, wrap width). */
    static TextView soft(Activity a, ModuleHost.Palette p, String label) {
        TextView t = text(a, label, 14, p.focus, true);
        clickable(t);
        float r = dp(a, 999);
        int line = Math.max(1, dp(a, 1));
        int ring = Math.max(2, dp(a, 2));
        int fill = alpha(p.accentSoft, 0xE6);
        t.setBackground(states(
                shape(fill, r, line, alpha(p.accent, 0x66)),
                shape(alpha(p.accent, 0x40), r, line, alpha(p.accent, 0x99)),
                shape(fill, r, ring, p.focus),
                shape(alpha(p.accentSoft, 0x80), r, line, alpha(p.accent, 0x33))));
        t.setTextColor(new ColorStateList(
                new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{alpha(p.focus, 0x99), p.focus}));
        t.setMinHeight(dp(a, 44));
        t.setPadding(dp(a, 18), 0, dp(a, 18), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(a, 12);
        t.setLayoutParams(lp);
        return t;
    }

    /** Plain text link-style button, centred. */
    static TextView link(Activity a, ModuleHost.Palette p, String label) {
        TextView t = text(a, label, 15, p.secondary, false);
        clickable(t);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        float r = dp(a, 999);
        int ring = Math.max(2, dp(a, 2));
        t.setBackground(states(
                shape(Color.TRANSPARENT, r, 0, 0),
                shape(alpha(p.secondary, 0x22), r, 0, 0),
                shape(Color.TRANSPARENT, r, ring, p.focus),
                shape(Color.TRANSPARENT, r, 0, 0)));
        t.setMinHeight(dp(a, 44));
        t.setPadding(dp(a, 16), 0, dp(a, 16), 0);
        LinearLayout.LayoutParams lp = full();
        lp.topMargin = dp(a, 16);
        t.setLayoutParams(lp);
        return t;
    }

    /** Rounded 6dp progress bar: border-tinted track, accent fill. */
    static ProgressBar progress(Activity a, ModuleHost.Palette p) {
        ProgressBar bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        float r = dp(a, 3);
        GradientDrawable track = shape(alpha(p.border, 0x66), r, 0, 0);
        GradientDrawable fill = shape(p.accent, r, 0, 0);
        LayerDrawable layers = new LayerDrawable(new Drawable[]{
                track, new ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL)});
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        bar.setProgressDrawable(layers);
        bar.setIndeterminateTintList(ColorStateList.valueOf(p.accent));
        bar.setMax(100);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(a, 6));
        lp.topMargin = dp(a, 12);
        lp.bottomMargin = dp(a, 8);
        bar.setLayoutParams(lp);
        return bar;
    }

    static View gap(Activity a, int dpH) {
        View v = new View(a);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(a, dpH)));
        return v;
    }

    /** Switch tinted with the palette (accent track when on). */
    static Switch toggle(Activity a, ModuleHost.Palette p) {
        Switch sw = new Switch(a);
        int[][] states = {{android.R.attr.state_checked}, {}};
        sw.setThumbTintList(new ColorStateList(states, new int[]{p.onAccent, p.surface}));
        sw.setTrackTintList(new ColorStateList(states,
                new int[]{p.focus, alpha(p.secondary, 0x59)}));
        sw.setMinimumHeight(dp(a, 48));
        return sw;
    }
}
