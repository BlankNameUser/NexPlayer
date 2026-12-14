package neel.nex.player;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.Map;

import neel.nex.player.modules.host.ModuleHost;

/** Host normalization for user-loaded theme artwork (5.0.19).
 *  Root cause of the 5.0.18 apply failure: the builder accepted
 *  any image under its byte cap with no dimension check, then
 *  the host refused the whole theme when one icon exceeded
 *  2048px (or the set exceeded the total cap) with a generic
 *  message. Now the host downscales/re-encodes oversized user
 *  images instead of refusing — originals already within caps
 *  are stored byte-exact (quality preserved) — and only a truly
 *  unreadable image fails, named specifically. Generic: any
 *  module handing user artwork to applyUserTheme benefits. */
final class ThemeUserAssets {
    static final class Result {
        final Map<String, byte[]> assets;
        final String error;
        Result(Map<String, byte[]> a, String e) { assets = a; error = e; }
    }

    private static final String[] KNOWN = {
            ThemeEngine.ASSET_WALLPAPER, ThemeEngine.ASSET_ACCENT,
            ThemeIcons.SLOT_HEADER, ThemeIcons.SLOT_REFRESH,
            ThemeIcons.SLOT_NAV_HOME, ThemeIcons.SLOT_NAV_VIDEOS,
            ThemeIcons.SLOT_NAV_NETWORK, ThemeIcons.SLOT_NAV_MODULES,
            ThemeIcons.SLOT_NAV_SETTINGS, ModuleHost.SLOT_DRAWER};

    private ThemeUserAssets() {}

    /** Human slot name for specific error messages. Pure. */
    static String slotLabel(String slot) {
        if (slot == null) return "Image";
        switch (slot) {
            case ThemeEngine.ASSET_WALLPAPER: return "Wallpaper";
            case ThemeEngine.ASSET_ACCENT: return "Accent image";
            case ThemeIcons.SLOT_HEADER: return "Header logo";
            case ThemeIcons.SLOT_REFRESH: return "Refresh icon";
            case ThemeIcons.SLOT_NAV_HOME: return "Nav · Home icon";
            case ThemeIcons.SLOT_NAV_VIDEOS: return "Nav · Videos icon";
            case ThemeIcons.SLOT_NAV_NETWORK: return "Nav · Network icon";
            case ThemeIcons.SLOT_NAV_MODULES: return "Nav · Modules icon";
            case ThemeIcons.SLOT_NAV_SETTINGS: return "Nav · Settings icon";
            case ModuleHost.SLOT_DRAWER: return "Drawer icon";
            default: return "Image (" + slot + ")";
        }
    }

    static boolean knownSlot(String slot) {
        for (String k : KNOWN) if (k.equals(slot)) return true;
        return false;
    }

    /** Long-edge target after downscale. Wallpaper keeps plenty
     *  of resolution for frosted backgrounds; icons render at
     *  tens of dp, 1024px is already generous. Pure. */
    static int targetLongEdge(String slot) {
        return ThemeEngine.ASSET_WALLPAPER.equals(slot) ? 2560 : 1024;
    }

    /** True when bytes/dimensions exceed the stored caps and the
     *  image should be downscaled instead of refused. Pure. */
    static boolean needsNormalize(String slot, int bytes, int w, int h) {
        int byteCap = ThemeEngine.ASSET_WALLPAPER.equals(slot)
                ? ThemeEngine.MAX_WALLPAPER_BYTES
                : ThemeEngine.MAX_ICON_BYTES;
        int dimCap = ThemeEngine.ASSET_WALLPAPER.equals(slot)
                ? ThemeEngine.MAX_WALLPAPER_DIM
                : ThemeEngine.MAX_ICON_DIM;
        return bytes > byteCap || w > dimCap || h > dimCap
                || Math.max(w, h) > targetLongEdge(slot) * 2;
    }

    /** Scaled dimensions fitting the long-edge target, aspect
     *  preserved, never upscaled. Pure, returns {w,h}. */
    static int[] scaledDims(String slot, int w, int h) {
        int target = targetLongEdge(slot);
        int longest = Math.max(w, h);
        if (longest <= target) return new int[]{w, h};
        float f = (float) target / longest;
        return new int[]{Math.max(1, Math.round(w * f)),
                Math.max(1, Math.round(h * f))};
    }

    static Result normalize(Map<String, byte[]> assets) {
        Map<String, byte[]> out = new HashMap<>();
        long total = 0;
        for (Map.Entry<String, byte[]> e : assets.entrySet()) {
            String slot = e.getKey();
            byte[] data = e.getValue();
            if (!knownSlot(slot))
                return new Result(null, slotLabel(slot)
                        + " is not a theme image slot");
            if (data == null || data.length == 0) continue;
            if (ThemeEngine.imageKind(data) == null)
                return new Result(null, slotLabel(slot)
                        + " is not a readable image — pick a PNG, "
                        + "JPEG, WebP or GIF");
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0)
                return new Result(null, slotLabel(slot)
                        + " could not be decoded — pick another image");
            byte[] stored = data;
            if (needsNormalize(slot, data.length,
                    bounds.outWidth, bounds.outHeight)) {
                stored = downscale(slot, data, bounds);
                if (stored == null)
                    return new Result(null, slotLabel(slot)
                            + " could not be resized — pick a "
                            + "smaller image");
            }
            total += stored.length;
            if (total > ThemeEngine.MAX_TOTAL_BYTES)
                return new Result(null, "Theme images together are "
                        + "too large even after resizing — remove "
                        + "the " + slotLabel(slot) + " or pick a "
                        + "smaller wallpaper");
            out.put(slot, stored);
        }
        return new Result(out, null);
    }

    /** Sampled decode + exact scale + re-encode. Icons keep
     *  alpha as PNG (falling back to 512px if still huge);
     *  wallpaper re-encodes JPEG q92 unless it has alpha. */
    private static byte[] downscale(String slot, byte[] data,
                                    BitmapFactory.Options bounds) {
        boolean wallpaper = ThemeEngine.ASSET_WALLPAPER.equals(slot);
        int[] dims = scaledDims(slot, bounds.outWidth, bounds.outHeight);
        int sample = 1;
        while (bounds.outWidth / (sample * 2) >= dims[0]
                && bounds.outHeight / (sample * 2) >= dims[1])
            sample *= 2;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        Bitmap bmp = BitmapFactory.decodeByteArray(
                data, 0, data.length, opts);
        if (bmp == null) return null;
        try {
            if (bmp.getWidth() != dims[0] || bmp.getHeight() != dims[1]) {
                Bitmap scaled = Bitmap.createScaledBitmap(
                        bmp, dims[0], dims[1], true);
                if (scaled != bmp) { bmp.recycle(); bmp = scaled; }
            }
            byte[] encoded = encode(bmp, wallpaper);
            if (encoded != null && !wallpaper
                    && encoded.length > ThemeEngine.MAX_ICON_BYTES) {
                Bitmap smaller = Bitmap.createScaledBitmap(bmp,
                        Math.max(1, bmp.getWidth() / 2),
                        Math.max(1, bmp.getHeight() / 2), true);
                byte[] retry = encode(smaller, false);
                smaller.recycle();
                if (retry != null) encoded = retry;
            }
            return encoded;
        } catch (Throwable t) {
            return null;
        } finally {
            bmp.recycle();
        }
    }

    private static byte[] encode(Bitmap bmp, boolean wallpaper) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        boolean ok;
        if (wallpaper && !bmp.hasAlpha())
            ok = bmp.compress(Bitmap.CompressFormat.JPEG, 92, out);
        else
            ok = bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
        return ok ? out.toByteArray() : null;
    }
}
