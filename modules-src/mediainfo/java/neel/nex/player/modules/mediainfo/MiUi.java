package neel.nex.player.modules.mediainfo;

import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

import neel.nex.player.modules.host.ModuleHost;

/** View pieces for the Media Info sheet and screen (copied from A-B Repeat), styled like the app's own
 *  module screens (Skip Intro, Updates): frosted cards over the host
 *  palette, accent headings and capsule badges. Works with a null
 *  palette (falls back to neutral dark colours). */
final class MiUi {
    private MiUi() {}

    static ModuleHost.Palette orDefault(ModuleHost.Palette p) {
        if (p != null) return p;
        return new ModuleHost.Palette(0xFF121212, 0xFF1E1E1E, 0xFFFFFFFF, 0xFFB0B0B0,
                0xFF2BB3A3, 0xFF6FD6C9, 0xFF444444, 0xFF173A36, 0xFFFFFFFF);
    }

    static int dp(Context a, float v) {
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
        t.setLineSpacing(0, 1.2f);
        return t;
    }

    static GradientDrawable shape(int fill, float radius, int strokePx, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radius);
        if (strokePx > 0) g.setStroke(strokePx, stroke);
        return g;
    }

    /** A frosted card with a small accent heading (or none). */
    static LinearLayout card(Activity a, ModuleHost.Palette p, LinearLayout parent, String title) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(a, 18), dp(a, 16), dp(a, 18), dp(a, 18));
        card.setBackground(shape(alpha(p.surface, 0xDB), dp(a, 22),
                Math.max(1, dp(a, 1)), alpha(p.accent, 0x40)));
        LinearLayout.LayoutParams lp = full();
        lp.topMargin = dp(a, 14);
        card.setLayoutParams(lp);
        if (title != null) {
            TextView head = text(a, title.toUpperCase(Locale.ROOT), 12, p.focus, true);
            head.setLetterSpacing(0.06f);
            head.setPadding(0, 0, 0, dp(a, 10));
            card.addView(head);
        }
        parent.addView(card);
        return card;
    }

    /** Numbered step: accent circle with the number, then the text. */
    static void step(Activity a, ModuleHost.Palette p, LinearLayout parent, int n, String s) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(a, 5), 0, dp(a, 5));
        TextView num = text(a, String.valueOf(n), 13, p.onAccent, true);
        num.setGravity(Gravity.CENTER);
        num.setBackground(shape(p.accent, dp(a, 999), 0, 0));
        int size = dp(a, 26);
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(size, size);
        nl.rightMargin = dp(a, 12);
        row.addView(num, nl);
        row.addView(text(a, s, 15, p.text, false),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        parent.addView(row, full());
    }

    /** "Label ........ value" row; returns the value view. */
    static TextView row(Activity a, ModuleHost.Palette p, LinearLayout parent, String label,
                        View value) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(a, 6), 0, dp(a, 6));
        TextView l = text(a, label, 15, p.text, false);
        l.setPadding(0, 0, dp(a, 10), 0);
        row.addView(l, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(value);
        parent.addView(row, full());
        return l;
    }

    /** Accent-coloured result text for a row. */
    static TextView result(Activity a, ModuleHost.Palette p, String s) {
        return text(a, s, 14, p.focus, true);
    }

    /** Capsule badge: accent-tinted when on, muted when off. */
    static TextView badge(Activity a, ModuleHost.Palette p, String s, boolean on) {
        TextView t = text(a, s, 12, on ? p.focus : p.secondary, true);
        t.setPadding(dp(a, 12), dp(a, 4), dp(a, 12), dp(a, 4));
        t.setBackground(on
                ? shape(alpha(p.accentSoft, 0xE6), dp(a, 999), Math.max(1, dp(a, 1)),
                        alpha(p.accent, 0x66))
                : shape(alpha(p.border, 0x55), dp(a, 999), 0, 0));
        return t;
    }

    /** Soft capsule button (Copy, Close, Try again). */
    static TextView soft(Activity a, ModuleHost.Palette p, String label) {
        TextView t = text(a, label, 14, p.focus, true);
        t.setClickable(true);
        t.setFocusable(true);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        android.graphics.drawable.StateListDrawable st =
                new android.graphics.drawable.StateListDrawable();
        int line = Math.max(1, dp(a, 1));
        st.addState(new int[]{android.R.attr.state_pressed},
                shape(alpha(p.accent, 0x40), dp(a, 999), line, alpha(p.accent, 0x99)));
        st.addState(new int[]{android.R.attr.state_focused},
                shape(alpha(p.accentSoft, 0xE6), dp(a, 999), Math.max(2, dp(a, 2)), p.focus));
        st.addState(new int[]{},
                shape(alpha(p.accentSoft, 0xE6), dp(a, 999), line, alpha(p.accent, 0x66)));
        t.setBackground(st);
        t.setMinHeight(dp(a, 44));
        t.setPadding(dp(a, 18), 0, dp(a, 18), 0);
        return t;
    }
}
