package neel.nex.player;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import neel.nex.player.modules.host.ModuleHost;

/** View pieces for Cast, Modules mechanism: plain rows on the host
 *  background, hairline dividers, accent only on the icon tile and
 *  the primary button. Palette is read live from the host on every
 *  screen build (nexBg / nexCard / nexText / nexText2 /
 *  nexDivider / nexAccent / nexAccentSoft via ModuleHost.Palette),
 *  so White, Dark, Dimm and user themes all apply. No cards, no
 *  per-module colours. */
final class CastUi {
    private CastUi() {}

    static ModuleHost.Palette orDefault(ModuleHost.Palette p) {
        if (p != null) return p;
        return new ModuleHost.Palette(0xFF121212, 0xFF1E1E1E, 0xFFFFFFFF,
                0xFFB0B0B0, 0xFF3D8BFD, 0xFF8AB8FF, 0xFF444444,
                0xFF16304F, 0xFFFFFFFF);
    }

    static int dp(Context a, float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v,
                a.getResources().getDisplayMetrics()));
    }

    static LinearLayout.LayoutParams full() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    static LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    }

    static TextView text(Activity a, String s, float sp, int color,
                         boolean bold) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(0, 1.25f);
        return t;
    }

    static GradientDrawable shape(int fill, float radius, int strokePx,
                                  int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radius);
        if (strokePx > 0) g.setStroke(strokePx, stroke);
        return g;
    }

    /** Section label: small, quiet, same spacing everywhere. */
    static TextView section(Activity a, ModuleHost.Palette p, String s) {
        TextView t = text(a, s.toUpperCase(java.util.Locale.ROOT),
                12, p.secondary, true);
        t.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams lp = full();
        lp.topMargin = dp(a, 26);
        lp.bottomMargin = dp(a, 4);
        t.setLayoutParams(lp);
        return t;
    }

    /** Hairline divider between rows. */
    static View hairline(Activity a, ModuleHost.Palette p) {
        View v = new View(a);
        v.setBackgroundColor(p.border);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Math.max(1, dp(a, 1))));
        return v;
    }

    /** Plain tappable row: title + optional subtitle, trailing view.
     *  Labels wrap; nothing is truncated. */
    static LinearLayout row(Activity a, ModuleHost.Palette p,
                            LinearLayout parent, String title,
                            String subtitle, View trailing) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(a, 13), 0, dp(a, 13));
        row.setMinimumHeight(dp(a, 52));
        LinearLayout texts = new LinearLayout(a);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView titleView = text(a, title, 16, p.text, false);
        titleView.setTag("row-title");
        texts.addView(titleView);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = text(a, subtitle, 13, p.secondary, false);
            sub.setPadding(0, dp(a, 2), 0, 0);
            sub.setTag("row-subtitle");
            texts.addView(sub);
        }
        row.addView(texts, weight());
        if (trailing != null) {
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            tp.leftMargin = dp(a, 12);
            row.addView(trailing, tp);
        }
        parent.addView(row, full());
        return row;
    }

    /** Soft-accent icon tile with the module's own glyph, tinted
     *  with the accent ink. Falls back to a plain tile. */
    static View tile(Activity a, ModuleHost host, ModuleHost.Palette p,
                     int sizeDp) {
        LinearLayout tile = new LinearLayout(a);
        tile.setGravity(Gravity.CENTER);
        tile.setBackground(shape(p.accentSoft, dp(a, 14), 0, 0));
        int size = dp(a, sizeDp);
        tile.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        byte[] asset = null;
        try {
            if (host != null) asset = host.moduleAsset("cast.png");
        } catch (Exception ignored) {}
        if (asset != null) {
            Bitmap bmp = BitmapFactory.decodeByteArray(asset, 0, asset.length);
            if (bmp != null) {
                ImageView icon = new ImageView(a);
                icon.setImageBitmap(bmp);
                icon.setColorFilter(p.focus);
                int iconSize = dp(a, Math.round(sizeDp * 0.66f));
                tile.addView(icon, new LinearLayout.LayoutParams(
                        iconSize, iconSize));
                return tile;
            }
        }
        TextView letter = text(a, "C", 20, p.focus, true);
        letter.setGravity(Gravity.CENTER);
        tile.addView(letter);
        return tile;
    }

    /** Filled accent button — the one primary action per surface. */
    static TextView primary(Activity a, ModuleHost.Palette p, String label) {
        TextView t = text(a, label, 15, p.onAccent, true);
        t.setClickable(true);
        t.setFocusable(true);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setBackground(shape(p.accent, dp(a, 999), 0, 0));
        t.setMinHeight(dp(a, 48));
        t.setPadding(dp(a, 20), 0, dp(a, 20), 0);
        return t;
    }

    /** Quiet outlined button (Stop, Search again). */
    static TextView soft(Activity a, ModuleHost.Palette p, String label) {
        TextView t = text(a, label, 15, p.text, true);
        t.setClickable(true);
        t.setFocusable(true);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        android.graphics.drawable.StateListDrawable st =
                new android.graphics.drawable.StateListDrawable();
        int line = Math.max(1, dp(a, 1));
        st.addState(new int[]{android.R.attr.state_pressed},
                shape(p.surface, dp(a, 999), line, p.border));
        st.addState(new int[]{},
                shape(0x00000000, dp(a, 999), line, p.border));
        t.setBackground(st);
        t.setMinHeight(dp(a, 48));
        t.setPadding(dp(a, 20), 0, dp(a, 20), 0);
        return t;
    }

    static EditText field(Activity a, ModuleHost.Palette p, String hint) {
        EditText e = new EditText(a);
        e.setHint(hint);
        e.setHintTextColor(p.secondary);
        e.setTextColor(p.text);
        e.setTextSize(15);
        e.setBackground(shape(p.background, dp(a, 14),
                Math.max(1, dp(a, 1)), p.border));
        e.setPadding(dp(a, 14), dp(a, 12), dp(a, 14), dp(a, 12));
        e.setMinHeight(dp(a, 48));
        LinearLayout.LayoutParams lp = full();
        lp.topMargin = dp(a, 8);
        e.setLayoutParams(lp);
        return e;
    }

    /** Seek bar in neutral tones (accent stays on tile/primary). */
    static SeekBar seek(Activity a, ModuleHost.Palette p) {
        SeekBar s = new SeekBar(a);
        s.setProgressTintList(ColorStateList.valueOf(p.secondary));
        s.setProgressBackgroundTintList(ColorStateList.valueOf(p.border));
        s.setThumbTintList(ColorStateList.valueOf(p.text));
        // Thumb radius ~10dp: side padding must exceed it or
        // the thumb is clipped at 0/100 (device bug).
        s.setPadding(dp(a, 14), dp(a, 8), dp(a, 14), dp(a, 8));
        return s;
    }

    static String chevron() { return "›"; }
}
