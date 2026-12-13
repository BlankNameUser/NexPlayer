package neel.nex.player;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Build;
import android.widget.ImageView;

import java.io.File;

/** Wallpaper blur for module themes (5.0.16-test), chunked out of
 *  ThemeDecor. Two layers sit behind the content: the sharp
 *  wallpaper, and a blurred copy of it whose opacity follows the
 *  maker's blur intensity — glassy cards above then read as
 *  frosted glass over a softened picture, subject still visible
 *  at low intensity, fully frosted at 100.
 *
 *  API 31+: the blurred layer is the real thing — a RenderEffect
 *  blur applied to the wallpaper ImageView itself (the backdrop
 *  every translucent card shows through). Below API 31, or if
 *  RenderEffect ever fails, a precomputed blurred bitmap is used
 *  instead: the wallpaper is decoded small (it is blurred anyway)
 *  and box-blurred in pure Java, cached per file+intensity so
 *  screens never re-blur. */
final class ThemeBlur {
    private ThemeBlur() {}

    /** Perceptual intensity curve (5.0.20): radius grows as
     *  intensity^1.5, so low settings stay slight, 65 is frosted
     *  with the subject still visible, and only 100 is heavy.
     *  The old linear 42dp map (style factor multiplying the
     *  intensity itself) destroyed the subject well under 100 —
     *  device evidence: washed red/white blob, no picture left. */
    static float radiusDp(int intensity) {
        int i = Math.max(0, Math.min(100, intensity));
        return 30f * (float) Math.pow(i / 100f, 1.5);
    }

    /** RenderEffect radius in px. Style factor scales the
     *  radius only (soft gentler, deep stronger) — never the
     *  intensity, alpha or scrim. */
    static float radiusPx(int intensity, float density, float styleFactor) {
        return radiusDp(intensity) * styleFactor
                * Math.max(1f, density);
    }

    static float radiusPx(int intensity, float density) {
        return radiusPx(intensity, density, 1f);
    }

    /** Blurred-layer opacity: intensity is radius alone. Mixing
     *  a half-transparent blurred copy over the sharp original
     *  (old linear alpha) ghosted and washed colours instead of
     *  frosting; any intensity above 0 shows the blurred layer
     *  fully, 0 is the sharp wallpaper untouched. */
    static int layerAlpha(int intensity) {
        return intensity <= 0 ? 0 : 255;
    }

    /** Box-blur radius on the 360px fallback bitmap, same
     *  perceptual curve (~0.92px per dp at that size). */
    static int boxRadius(int intensity) {
        return Math.max(1, Math.round(radiusDp(intensity) * 0.92f));
    }

    /** Readability scrim alphas {top, mid, bottom}. Kept light
     *  and independent of blur style: the scrim colour is the
     *  palette background, so a light palette at the old alphas
     *  (0x2E/0x12/0x47, style-scaled) washed the wallpaper
     *  white. Blur mode needs less scrim as intensity rises
     *  (the frost does the readability work); solid mode keeps
     *  a moderate scrim over the sharp picture. */
    static int[] scrimAlphas(int intensity, boolean blurMode) {
        if (!blurMode) return new int[]{0x59, 0x33, 0x73};
        int i = Math.max(0, Math.min(100, intensity));
        float fade = 1f - 0.5f * (i / 100f);
        return new int[]{Math.round(0x1F * fade),
                Math.round(0x0D * fade), Math.round(0x33 * fade)};
    }

    /** Decode an image file sampled so its long side is at most
     *  maxDim — a theme asset can be 4 MiB of pixels and must
     *  never OOM the host. Null when undecodable. */
    static Bitmap decodeSampled(File f, int maxDim) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2)
                    >= maxDim) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
        } catch (Exception e) {
            return null;
        }
    }

    private static String cacheKey;
    private static Bitmap cacheBitmap;

    /** Precomputed blurred wallpaper (fallback path), cached. */
    static synchronized Bitmap blurredBitmap(File wallpaper, int intensity) {
        String key = wallpaper.getAbsolutePath() + "|" + wallpaper.lastModified()
                + "|" + wallpaper.length() + "|" + intensity;
        if (key.equals(cacheKey) && cacheBitmap != null) return cacheBitmap;
        Bitmap small = decodeSampled(wallpaper, 360);
        if (small == null) return null;
        Bitmap blurred = boxBlurBitmap(small, boxRadius(intensity));
        if (blurred != small) small.recycle();
        cacheKey = key;
        cacheBitmap = blurred;
        return blurred;
    }

    /** Put the blurred layer into {@code layer}: RenderEffect on
     *  API 31+, precomputed bitmap below that / on any failure.
     *  Returns false when there is nothing to show. */
    static boolean installBlurLayer(ImageView layer, File wallpaper,
                                    int intensity, float density) {
        return installBlurLayer(layer, wallpaper, intensity, density, 1f);
    }

    static boolean installBlurLayer(ImageView layer, File wallpaper,
                                    int intensity, float density,
                                    float styleFactor) {
        if (wallpaper == null || intensity <= 0) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                Bitmap bmp = decodeSampled(wallpaper, 1440);
                if (bmp == null) return false;
                layer.setImageBitmap(bmp);
                float r = radiusPx(intensity, density, styleFactor);
                layer.setRenderEffect(RenderEffect.createBlurEffect(
                        r, r, Shader.TileMode.CLAMP));
                layer.setAlpha(layerAlpha(intensity) / 255f);
                return true;
            } catch (Exception ignored) {
                // Fall through to the precomputed bitmap.
                try { layer.setRenderEffect(null); } catch (Exception ignored2) {}
            }
        }
        Bitmap blurred = blurredBitmap(wallpaper,
                Math.round(intensity * styleFactor));
        if (blurred == null) return false;
        layer.setImageBitmap(blurred);
        layer.setAlpha(layerAlpha(intensity) / 255f);
        return true;
    }

    private static Bitmap boxBlurBitmap(Bitmap src, int radius) {
        int w = src.getWidth(), h = src.getHeight();
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        // Three box passes approximate a gaussian closely enough
        // for a frosted backdrop.
        for (int pass = 0; pass < 3; pass++) {
            px = boxBlurPixels(px, w, h, radius);
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
    }

    /** One separable box-blur pass over ARGB pixels (pure math,
     *  unit-tested). Edges clamp. */
    static int[] boxBlurPixels(int[] src, int w, int h, int radius) {
        if (radius < 1 || w < 1 || h < 1) return src.clone();
        int[] tmp = new int[src.length];
        int[] out = new int[src.length];
        blurAxis(src, tmp, w, h, radius, true);
        blurAxis(tmp, out, w, h, radius, false);
        return out;
    }

    private static void blurAxis(int[] src, int[] dst, int w, int h,
                                 int radius, boolean horizontal) {
        int lines = horizontal ? h : w;
        int len = horizontal ? w : h;
        for (int line = 0; line < lines; line++) {
            long a = 0, r = 0, g = 0, b = 0;
            for (int i = -radius; i <= radius; i++) {
                int c = src[idx(line, clamp(i, len), w, horizontal)];
                a += c >>> 24; r += (c >> 16) & 0xFF;
                g += (c >> 8) & 0xFF; b += c & 0xFF;
            }
            int window = radius * 2 + 1;
            for (int i = 0; i < len; i++) {
                dst[idx(line, i, w, horizontal)] = (int) ((a / window) << 24
                        | (r / window) << 16 | (g / window) << 8 | (b / window));
                int cOut = src[idx(line, clamp(i - radius, len), w, horizontal)];
                int cIn = src[idx(line, clamp(i + radius + 1, len), w, horizontal)];
                a += (cIn >>> 24) - (cOut >>> 24);
                r += ((cIn >> 16) & 0xFF) - ((cOut >> 16) & 0xFF);
                g += ((cIn >> 8) & 0xFF) - ((cOut >> 8) & 0xFF);
                b += (cIn & 0xFF) - (cOut & 0xFF);
            }
        }
    }

    private static int idx(int line, int i, int w, boolean horizontal) {
        return horizontal ? line * w + i : i * w + line;
    }

    private static int clamp(int i, int len) {
        return i < 0 ? 0 : Math.min(i, len - 1);
    }
}
