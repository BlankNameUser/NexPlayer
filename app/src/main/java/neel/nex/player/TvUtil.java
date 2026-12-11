package neel.nex.player;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ImageSpan;
import android.widget.Button;

/**
 * TV detection helper — used to gate TV-only behaviour (D-pad handling,
 * focus tweaks) in shared code. The phone build never takes the TV branch.
 */
public final class TvUtil {
    private TvUtil() {}

    public static boolean isTelevision(Context ctx) {
        return (ctx.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_TYPE_MASK)
                == Configuration.UI_MODE_TYPE_TELEVISION;
    }

    /**
     * v1.0-tv6 (Bug 1) — put the key glyph RIGHT NEXT to the "SIGN IN"
     * text as ONE centred unit.
     *
     * Root cause: the Sign-in buttons used android:drawableStart, which
     * pins the glyph to the button's start edge while the text is
     * centred — on a wide button that leaves a big empty gap between
     * icon and text (photo 8343: key at the far left, "SIGN IN" in the
     * middle). A Button's compound drawable can never sit next to
     * centred text, whatever the width is.
     *
     * Fix: the icon becomes an ImageSpan inside the button text itself,
     * so the text layout centres icon + text together. The icon is the
     * existing ic_key VECTOR (24dp viewport) drawn at 22dp — vectors
     * render crisp at any size, 0% upscale. setAllCaps(false) is set
     * and the literal "SIGN IN" is used, because the Button's all-caps
     * transformation would strip the span.
     */
    public static void setKeyIconText(Button btn) {
        if (btn == null) return;
        Drawable d = androidx.appcompat.content.res.AppCompatResources.getDrawable(
                btn.getContext(), R.drawable.ic_key);
        if (d == null) return;
        int px = (int) (22 * btn.getResources().getDisplayMetrics().density + 0.5f);
        d.setBounds(0, 0, px, px);
        // 4.1: the key follows the button's text colour (charcoal on
        // Dimm's coral, white elsewhere).
        d = d.mutate();
        androidx.core.graphics.drawable.DrawableCompat.setTint(d, btn.getCurrentTextColor());
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append(" ");
        sb.setSpan(new CenteredImageSpan(d), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.append("  Sign in");
        btn.setCompoundDrawables(null, null, null, null);
        btn.setAllCaps(false);
        btn.setText(sb);
    }

    /** An ImageSpan whose drawable is centred vertically on the text
     * line (ImageSpan.ALIGN_BOTTOM would sit the key low against the
     * cap height; ALIGN_CENTER needs API 29, minSdk is 21). */
    private static final class CenteredImageSpan extends ImageSpan {
        CenteredImageSpan(Drawable d) {
            super(d);
        }

        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end,
                           Paint.FontMetricsInt fm) {
            Drawable d = getDrawable();
            Rect r = d.getBounds();
            if (fm != null) {
                Paint.FontMetricsInt pfm = paint.getFontMetricsInt();
                int centerY = pfm.ascent + (pfm.descent - pfm.ascent) / 2;
                int half = r.height() / 2;
                fm.ascent = centerY - half;
                fm.descent = centerY + half;
                fm.top = fm.ascent;
                fm.bottom = fm.descent;
            }
            return r.width();
        }
    }
}
