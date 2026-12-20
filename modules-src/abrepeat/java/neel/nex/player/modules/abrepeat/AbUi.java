package neel.nex.player.modules.abrepeat;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

import neel.nex.player.modules.host.ModuleHost;

/** View pieces for the A-B Repeat screen, styled like the app's own
 *  module screens (Skip Intro, Updates): frosted cards over the host
 *  palette, accent headings and capsule badges. Works with a null
 *  palette (falls back to neutral dark colours). */
final class AbUi {
    private AbUi() {}

    static ModuleHost.Palette orDefault(ModuleHost.Palette p) {
        if (p != null) return p;
        return new ModuleHost.Palette(0xFF121212, 0xFF1E1E1E, 0xFFFFFFFF, 0xFFB0B0B0,
                0xFFE0703A, 0xFFF0A070, 0xFF444444, 0xFF3A2418, 0xFFFFFFFF);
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

    private static GradientDrawable shape(int fill, float radius, int strokePx, int stroke) {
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

    /** The hero picture: a timeline with the A-B part in the accent
     *  colour, A and B markers, and an arrow from B back to A. */
    static final class LoopBar extends View {
        private final ModuleHost.Palette p;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF oval = new RectF();

        LoopBar(Context c, ModuleHost.Palette p) {
            super(c);
            this.p = p;
            setMinimumHeight(dp(c, 92));
        }

        @Override protected void onMeasure(int w, int h) {
            setMeasuredDimension(getDefaultSize(getSuggestedMinimumWidth(), w), dp(getContext(), 92));
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), d = dp(getContext(), 1);
            float y = dp(getContext(), 64), ax = w * 0.30f, bx = w * 0.70f;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);

            paint.setStrokeWidth(6 * d);
            paint.setColor(alpha(p.secondary, 0x40));
            c.drawLine(8 * d, y, w - 8 * d, y, paint);
            paint.setColor(alpha(p.accent, 0x50));
            paint.setStrokeWidth(16 * d);
            c.drawLine(ax, y, bx, y, paint);
            paint.setColor(p.accent);
            paint.setStrokeWidth(6 * d);
            c.drawLine(ax, y, bx, y, paint);

            // the jump back: an arc above the loop, arrowhead at A
            float top = dp(getContext(), 14);
            oval.set(ax, top, bx, y + (y - top) - 22 * d);
            paint.setStrokeWidth(2.5f * d);
            paint.setColor(p.focus);
            c.drawArc(oval, 200, 140, false, paint);
            double tip = Math.toRadians(200);
            float tx = oval.centerX() + (float) Math.cos(tip) * oval.width() / 2;
            float ty = oval.centerY() + (float) Math.sin(tip) * oval.height() / 2;
            paint.setStyle(Paint.Style.FILL);
            path.reset();
            path.moveTo(tx - 5 * d, ty - 7 * d);
            path.lineTo(tx + 6 * d, ty - 3 * d);
            path.lineTo(tx - 1 * d, ty + 7 * d);
            path.close();
            c.drawPath(path, paint);

            marker(c, ax, y, "A", d);
            marker(c, bx, y, "B", d);
        }

        private void marker(Canvas c, float x, float y, String s, float d) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(p.background);
            c.drawCircle(x, y, 15 * d, paint);
            paint.setColor(p.accent);
            c.drawCircle(x, y, 12 * d, paint);
            paint.setColor(p.onAccent);
            paint.setTextSize(13 * d);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextAlign(Paint.Align.CENTER);
            Paint.FontMetrics fm = paint.getFontMetrics();
            c.drawText(s, x, y - (fm.ascent + fm.descent) / 2, paint);
        }
    }
}
