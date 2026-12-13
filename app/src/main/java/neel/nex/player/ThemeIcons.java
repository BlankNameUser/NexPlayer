package neel.nex.player;

import android.app.Activity;
import android.graphics.Bitmap;
import android.view.View;
import android.widget.ImageView;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/** Theme icon slots (5.0.16-test): a theme maker may replace the
 *  refresh icon and any bottom-nav tab icon with signed assets
 *  from its own .nx. Slots the maker leaves empty keep the host
 *  icon. Themed icons are shown as the maker drew them (no host
 *  tint flattening the artwork); in the bottom nav the inactive
 *  state is shown by dimming instead of tinting, the label still
 *  carries the active colour. Decoded bitmaps are cached per
 *  file so re-attaching the nav never re-decodes. */
final class ThemeIcons {
    static final String SLOT_HEADER = "header";
    static final String SLOT_REFRESH = "refresh";
    static final String SLOT_NAV_HOME = "navHome";
    static final String SLOT_NAV_VIDEOS = "navVideos";
    static final String SLOT_NAV_NETWORK = "navNetwork";
    static final String SLOT_NAV_MODULES = "navModules";
    static final String SLOT_NAV_SETTINGS = "navSettings";

    /** Bottom-nav tab id -> icon slot, in BottomNav tab order. */
    static final String[] NAV_SLOTS = {SLOT_NAV_HOME, SLOT_NAV_VIDEOS,
            SLOT_NAV_NETWORK, SLOT_NAV_MODULES, SLOT_NAV_SETTINGS};

    private static final Map<String, Bitmap> CACHE = new HashMap<>();

    private ThemeIcons() {}

    static synchronized Bitmap bitmap(File f) {
        if (f == null) return null;
        String key = f.getAbsolutePath() + "|" + f.lastModified()
                + "|" + f.length();
        Bitmap bmp = CACHE.get(key);
        if (bmp == null) {
            bmp = ThemeBlur.decodeSampled(f, 256);
            if (bmp != null) {
                if (CACHE.size() > 16) CACHE.clear();
                CACHE.put(key, bmp);
            }
        }
        return bmp;
    }

    /** Apply one slot to an ImageView. Returns true when a themed
     *  icon is showing; false leaves the view for the host icon. */
    static boolean apply(ImageView iv, ThemeEngine.Active act, String slot) {
        if (iv == null || act == null) return false;
        File f = act.icons.get(slot);
        Bitmap bmp = bitmap(f);
        if (bmp == null) return false;
        String key = slot + "|" + f.getAbsolutePath() + "|" + f.lastModified();
        if (!key.equals(iv.getTag(R.id.themeIconKey))) {
            iv.setTag(R.id.themeIconKey, key);
            iv.setImageTintList(null);
            iv.setImageBitmap(bmp);
        }
        return true;
    }

    /** Refresh icons the host controls: Home header button and the
     *  SMB-setup scan spinner. Both keep spinning as before — the
     *  themed bitmap simply replaces the glyph. */
    static void applyRefresh(Activity a, ThemeEngine.Active act) {
        View home = a.findViewById(R.id.btnRefresh);
        if (home instanceof ImageView) applyRefreshIcon((ImageView) home, act);
        View scan = a.findViewById(R.id.scanSpinner);
        if (scan instanceof ImageView) applyRefreshIcon((ImageView) scan, act);
        // Header logo slot (5.0.18): user/maker image replaces
        // the NexPlayer mark on Home; empty slot keeps host logo.
        View logo = a.findViewById(R.id.headerLogo);
        if (logo instanceof ImageView) apply((ImageView) logo, act, SLOT_HEADER);
    }

    private static void applyRefreshIcon(ImageView iv,
                                         ThemeEngine.Active act) {
        boolean themed = apply(iv, act, SLOT_REFRESH);
        // Invert option: colour-invert whatever glyph is showing
        // (themed bitmap or host icon) so a dark shuriken reads
        // on dark wallpaper. Clean matrix, no artifacts.
        if (act != null && act.refreshInvert) {
            android.graphics.ColorMatrix invert =
                    new android.graphics.ColorMatrix(new float[]{
                    -1, 0, 0, 0, 255,
                    0, -1, 0, 0, 255,
                    0, 0, -1, 0, 255,
                    0, 0, 0, 1, 0});
            iv.setColorFilter(new android.graphics.ColorMatrixColorFilter(invert));
            if (!themed) iv.setImageTintList(null);
        } else {
            iv.setColorFilter(null);
        }
    }
}
