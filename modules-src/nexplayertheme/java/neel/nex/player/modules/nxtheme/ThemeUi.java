package neel.nex.player.modules.nxtheme;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import neel.nex.player.modules.host.ModuleHost;

/** Shared programmatic-view helpers for the builder screen, in
 *  the same frosted-card language as the other modules. Colours
 *  come from the host palette so the builder matches whatever
 *  theme is currently applied; the preview alone wears the
 *  draft colours. */
final class ThemeUi {
    final Activity activity;
    final ModuleHost.Palette pal;
    final float density;

    ThemeUi(Activity activity, ModuleHost.Palette pal) {
        this.activity = activity;
        this.pal = pal;
        this.density = activity.getResources().getDisplayMetrics().density;
    }

    int dp(int v) { return Math.round(v * density); }

    LinearLayout card() {
        LinearLayout c = new LinearLayout(activity);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(18), dp(16), dp(18), dp(16));
        c.setBackground(rounded(
                ThemeDraft.withAlpha(pal.surface, 0xE6), 22,
                ThemeDraft.withAlpha(pal.border, 0xCC)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(16);
        c.setLayoutParams(lp);
        return c;
    }

    GradientDrawable rounded(int fill, int radiusDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (stroke != 0)
            g.setStroke(Math.max(1, dp(1)), stroke);
        return g;
    }

    TextView cardLabel(String s) {
        TextView label = new TextView(activity);
        label.setText(s);
        label.setTextColor(pal.focus);
        label.setTextSize(12);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setLetterSpacing(0.08f);
        label.setPadding(0, 0, 0, dp(12));
        return label;
    }

    TextView text(String s, int color, int sizeSp, boolean bold) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(sizeSp);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    TextView note(String s) {
        TextView t = text(s, pal.secondary, 12, false);
        t.setPadding(0, dp(10), 0, 0);
        return t;
    }

    LinearLayout row() {
        LinearLayout r = new LinearLayout(activity);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    /** Segmented control; caller styles selection via
     *  styleSegment on each returned button. */
    LinearLayout segmented(Button[] buttons) {
        LinearLayout seg = new LinearLayout(activity);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setPadding(dp(4), dp(4), dp(4), dp(4));
        seg.setBackground(rounded(
                ThemeDraft.withAlpha(pal.background, 0x99), 24,
                ThemeDraft.withAlpha(pal.border, 0xCC)));
        for (Button b : buttons) seg.addView(b);
        return seg;
    }

    Button segmentButton(String label, View.OnClickListener click) {
        Button b = new Button(activity);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setLayoutParams(new LinearLayout.LayoutParams(0, dp(42), 1f));
        b.setOnClickListener(click);
        return b;
    }

    void styleSegment(Button b, boolean selected) {
        b.setBackground(rounded(selected ? pal.accent : Color.TRANSPARENT,
                20, 0));
        b.setTextColor(selected ? pal.onAccent : pal.secondary);
    }

    Button primaryButton(String label, View.OnClickListener click) {
        Button b = new Button(activity);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(pal.onAccent);
        b.setBackground(rounded(pal.accent, 22, 0));
        b.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54)));
        b.setOnClickListener(click);
        return b;
    }

    Button ghostButton(String label, View.OnClickListener click) {
        Button b = new Button(activity);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTextColor(pal.focus);
        b.setBackground(rounded(
                ThemeDraft.withAlpha(pal.surface, 0x99), 22,
                ThemeDraft.withAlpha(pal.border, 0xCC)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        lp.topMargin = dp(12);
        b.setLayoutParams(lp);
        b.setOnClickListener(click);
        return b;
    }

    /** Small inline button for Pick / Clear rows. */
    Button smallButton(String label, boolean primary,
                       View.OnClickListener click) {
        Button b = new Button(activity);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(primary ? pal.onAccent : pal.focus);
        b.setBackground(rounded(primary ? pal.accent
                        : ThemeDraft.withAlpha(pal.surface, 0x99), 16,
                primary ? 0 : ThemeDraft.withAlpha(pal.border, 0xCC)));
        b.setPadding(dp(14), 0, dp(14), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        lp.leftMargin = dp(8);
        b.setLayoutParams(lp);
        b.setOnClickListener(click);
        return b;
    }

    void setEnabled(Button b, boolean enabled) {
        if (b == null) return;
        b.setEnabled(enabled);
        b.setAlpha(enabled ? 1f : 0.5f);
    }

    SeekBar slider(int max, int progress,
                   SeekBar.OnSeekBarChangeListener listener) {
        SeekBar bar = new SeekBar(activity);
        bar.setMax(max);
        bar.setProgress(progress);
        bar.setProgressTintList(ColorStateList.valueOf(pal.accent));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(
                ThemeDraft.withAlpha(pal.border, 0x99)));
        bar.setThumbTintList(ColorStateList.valueOf(pal.focus));
        bar.setPadding(dp(16), dp(10), dp(16), dp(6));
        bar.setOnSeekBarChangeListener(listener);
        return bar;
    }

    /** Label + value row above a slider; value view returned via
     *  the array so callers can update it live. */
    LinearLayout sliderLabelRow(String label, TextView[] valueOut) {
        LinearLayout r = row();
        r.setPadding(0, dp(14), 0, dp(2));
        TextView t = text(label, pal.text, 15, true);
        r.addView(t, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView v = text("", pal.focus, 15, true);
        r.addView(v);
        if (valueOut != null) valueOut[0] = v;
        return r;
    }

    View divider() {
        View v = new View(activity);
        v.setBackgroundColor(ThemeDraft.withAlpha(pal.border, 0x66));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        lp.topMargin = dp(10);
        lp.bottomMargin = dp(10);
        v.setLayoutParams(lp);
        return v;
    }

    View swatch(int color, int sizeDp) {
        View v = new View(activity);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        g.setStroke(Math.max(1, dp(1)),
                ThemeDraft.withAlpha(pal.border, 0xAA));
        v.setBackground(g);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return v;
    }
}
