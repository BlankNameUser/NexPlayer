package neel.nex.player;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.drawable.IconCompat;

/**
 * 4.1.4: the 🎵 identity for the audio notification / media card.
 *
 * The old small icon was a plain double-note vector, which several
 * skins tinted into a yellow notes glyph in the notification banner
 * and the QS media card. This renders the actual 🎵 emoji with the
 * device's colour emoji font into a bitmap and hands that to the
 * notification as its small icon (IconCompat), so the glyph that
 * shows is 🎵 itself, not a look-alike vector.
 *
 * Platform reality, honestly: Android treats small icons as alpha
 * masks in the status bar (and some skins do the same in the shade
 * header / QS card), tinting the silhouette a single colour. There
 * the emoji's colours are stripped by the system and only its shape
 * survives — still the 🎵 single-note shape, never the old double
 * note. Where the skin shows the small icon in colour (most shade
 * headers), the full colour emoji appears. The large icon / media
 * artwork is unaffected: real album art when the track has it, and
 * {@link #tileBitmap} (🎵 on a designed accent tile) when it does
 * not, so no surface falls back to a notes placeholder.
 *
 * If a device has no colour emoji font (the glyph renders
 * monochrome or as tofu), {@link #glyphBitmap} returns null and the
 * caller falls back to R.drawable.ic_audio_emoji — a vector drawn
 * to the 🎵 silhouette — rather than the old double note.
 */
final class AudioEmojiIcon {

    private static final String EMOJI = "\uD83C\uDFB5"; // 🎵
    private static final int GLYPH_PX = 192;
    private static final int TILE_PX = 256;

    private static Bitmap glyphCache;
    private static boolean glyphTried;
    private static Bitmap tileCache;
    private static int tileAccent;
    private static Bitmap coverTileCache;
    private static int coverTileAccent;

    private AudioEmojiIcon() {}

    /** The 🎵 glyph alone on transparency, or null when this device
     *  cannot render it in colour. Cached; rendering is one draw. */
    static Bitmap glyphBitmap() {
        if (glyphTried) return glyphCache;
        glyphTried = true;
        try {
            Bitmap bmp = Bitmap.createBitmap(GLYPH_PX, GLYPH_PX, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setTextSize(GLYPH_PX * 0.92f);
            Rect bounds = new Rect();
            paint.getTextBounds(EMOJI, 0, EMOJI.length(), bounds);
            if (bounds.width() <= 0 || bounds.height() <= 0) return null;
            // Fit the measured glyph inside the square with a small
            // margin, centred on its real bounds (emoji fonts pad
            // their advance box unevenly).
            float scale = Math.min(
                    (GLYPH_PX * 0.94f) / bounds.width(),
                    (GLYPH_PX * 0.94f) / bounds.height());
            canvas.scale(scale, scale, GLYPH_PX / 2f, GLYPH_PX / 2f);
            float x = GLYPH_PX / 2f - bounds.exactCenterX();
            float y = GLYPH_PX / 2f - bounds.exactCenterY();
            canvas.drawText(EMOJI, x, y, paint);
            if (!hasColour(bmp)) {
                bmp.recycle();
                return null;
            }
            glyphCache = bmp;
            return glyphCache;
        } catch (Exception e) {
            return null;
        }
    }

    /** True when some opaque pixel is genuinely coloured — a colour
     *  emoji — rather than a monochrome outline or a tofu box. */
    private static boolean hasColour(Bitmap bmp) {
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        int step = Math.max(1, w / 48);
        for (int y = 0; y < h; y += step) {
            for (int x = 0; x < w; x += step) {
                int p = bmp.getPixel(x, y);
                if (Color.alpha(p) < 128) continue;
                int r = Color.red(p), g = Color.green(p), b = Color.blue(p);
                int spread = Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
                if (spread > 36) return true;
            }
        }
        return false;
    }

    /** Small icon for the notification: the rendered 🎵, or the
     *  🎵-silhouette vector when the emoji font cannot do colour. */
    static IconCompat smallIcon(Context ctx) {
        Bitmap glyph = glyphBitmap();
        if (glyph != null) return IconCompat.createWithBitmap(glyph);
        return IconCompat.createWithResource(ctx, R.drawable.ic_audio_emoji);
    }

    /**
     * 🎵 on a rounded accent tile — the artwork fallback for the
     * notification large icon and the media-session display icon
     * when a track has no embedded art. Designed,
     * not a placeholder: accent gradient (deep coral in Dimm, blue
     * otherwise — the caller resolves the theme colour) with the
     * emoji centred. Falls back to drawing the vector silhouette in
     * white if the emoji font is monochrome.
     */
    static Bitmap tileBitmap(Context ctx, int accent) {
        if (tileCache != null && tileAccent == accent) return tileCache;
        try {
            Bitmap bmp = Bitmap.createBitmap(TILE_PX, TILE_PX, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
            int darker = ColorUtils.blendARGB(accent, Color.BLACK, 0.38f);
            bg.setShader(new LinearGradient(0, 0, TILE_PX, TILE_PX,
                    accent, darker, Shader.TileMode.CLAMP));
            float radius = TILE_PX * 0.22f;
            canvas.drawRoundRect(new RectF(0, 0, TILE_PX, TILE_PX), radius, radius, bg);

            Bitmap glyph = glyphBitmap();
            if (glyph != null) {
                int inset = Math.round(TILE_PX * 0.19f);
                Rect dst = new Rect(inset, inset, TILE_PX - inset, TILE_PX - inset);
                canvas.drawBitmap(glyph, null, dst,
                        new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG));
            } else {
                Drawable d = ContextCompat.getDrawable(ctx, R.drawable.ic_audio_emoji);
                if (d != null) {
                    int inset = Math.round(TILE_PX * 0.24f);
                    d.setBounds(inset, inset, TILE_PX - inset, TILE_PX - inset);
                    d.setTint(Color.WHITE);
                    d.draw(canvas);
                }
            }
            tileCache = bmp;
            tileAccent = accent;
            return tileCache;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Full-bleed variant for the in-app cover (4.5.1): the gradient
     * fills the whole square with NO rounded corners of its own, so
     * the cover view's r20 clip is the only rounding. The rounded
     * tile above is much rounder than the cover clip; scaled into
     * the cover, its transparent corners let the dark cover backing
     * peek out as wedges at all four corners. Notification/session
     * surfaces keep the rounded tile (the system masks those).
     */
    static Bitmap coverTileBitmap(Context ctx, int accent) {
        if (coverTileCache != null && coverTileAccent == accent) return coverTileCache;
        try {
            Bitmap bmp = Bitmap.createBitmap(TILE_PX, TILE_PX, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
            int darker = ColorUtils.blendARGB(accent, Color.BLACK, 0.38f);
            bg.setShader(new LinearGradient(0, 0, TILE_PX, TILE_PX,
                    accent, darker, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, TILE_PX, TILE_PX, bg);

            Bitmap glyph = glyphBitmap();
            if (glyph != null) {
                int inset = Math.round(TILE_PX * 0.19f);
                Rect dst = new Rect(inset, inset, TILE_PX - inset, TILE_PX - inset);
                canvas.drawBitmap(glyph, null, dst,
                        new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG));
            } else {
                Drawable d = ContextCompat.getDrawable(ctx, R.drawable.ic_audio_emoji);
                if (d != null) {
                    int inset = Math.round(TILE_PX * 0.24f);
                    d.setBounds(inset, inset, TILE_PX - inset, TILE_PX - inset);
                    d.setTint(Color.WHITE);
                    d.draw(canvas);
                }
            }
            coverTileCache = bmp;
            coverTileAccent = accent;
            return coverTileCache;
        } catch (Exception e) {
            return null;
        }
    }
}
