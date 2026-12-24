package neel.nex.player;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.view.View;
import android.widget.ImageButton;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** Cast icon in every page header (5.4.17): Home, Browser
 *  (Videos / Network / folders), Modules, Settings and the
 *  normal player top bar. Shown only while the Cast enabler
 *  module is installed and its "cast-home" feature is on —
 *  dormant otherwise, exactly like routing. Outline glyph
 *  when no TV is selected, filled glyph (accent-tinted on
 *  themed pages) while a renderer is selected/casting, so
 *  the state reads at a glance. 5.4.18 (Neel): the SAME
 *  outline glyph in both states — gray when not connected,
 *  blue/accent when connected, cross-fading on change.
 *  The old filled glyph rendered as a solid blue square
 *  tile. Glyph is the module's signed alpha mask
 *  (cast.png inside the .nx, host-tinted, fitCenter in a
 *  padded 40/44dp button so edges never distort); a
 *  missing mask falls back to the host vector. Tap opens
 *  Displays (pick / switch / DISCONNECT). */
final class CastHeader {
    private CastHeader() {}

    private static final class Slot {
        final WeakReference<Activity> activity;
        final WeakReference<ImageButton> button;
        final boolean onPlayer;
        Slot(Activity a, ImageButton b, boolean onPlayer) {
            activity = new WeakReference<>(a);
            button = new WeakReference<>(b);
            this.onPlayer = onPlayer;
        }
    }

    private static final List<Slot> SLOTS = new ArrayList<>();

    /** Wire a header button. Call in onCreate; refresh()
     *  again in onResume (install / feature toggle / theme).
     *  onPlayer = white glyphs on the black player chrome. */
    static void attach(Activity activity, ImageButton button,
                       boolean onPlayer) {
        if (activity == null || button == null) return;
        synchronized (SLOTS) {
            boolean known = false;
            for (Slot s : SLOTS)
                if (s.button.get() == button) known = true;
            if (!known) SLOTS.add(new Slot(activity, button,
                    onPlayer));
        }
        int pad = Math.round(8 * activity.getResources()
                .getDisplayMetrics().density);
        button.setPadding(pad, pad, pad, pad);
        button.setScaleType(
                android.widget.ImageView.ScaleType.FIT_CENTER);
        button.setOnClickListener(
                v -> CastHostState.openDisplays(activity));
        refresh(activity, button, onPlayer);
    }

    static void refresh(Activity activity, ImageButton button,
                        boolean onPlayer) {
        if (activity == null || button == null) return;
        ModuleLoader.Loaded enabler =
                CastHostState.enabledEnabler(activity);
        if (enabler == null) {
            button.setVisibility(View.GONE);
            return;
        }
        boolean connected = connected();
        Bitmap bmp = mask(enabler.manifest.id, "cast.png");
        if (bmp != null) {
            button.setImageBitmap(bmp);
        } else {
            button.setImageResource(R.drawable.ic_cast_outline);
        }
        // Same icon, gray -> blue (accent) when connected;
        // on the black player chrome white -> accent.
        int tint = connected
                ? Themes.color(activity, R.attr.nexAccentFg)
                : onPlayer ? 0xFFFFFFFF
                : Themes.color(activity, R.attr.nexText2);
        Object prev = button.getTag(R.id.btnCast);
        button.setTag(R.id.btnCast, connected);
        if (prev instanceof Boolean
                && ((Boolean) prev) != connected
                && button.getVisibility() == View.VISIBLE) {
            // Fade like the module toggle: dip, swap tint,
            // fade back — icon itself never changes shape.
            button.animate().cancel();
            button.animate().alpha(0.25f).setDuration(140)
                    .withEndAction(() -> {
                        button.setColorFilter(tint);
                        button.animate().alpha(1f)
                                .setDuration(220).start();
                    }).start();
        } else {
            button.setColorFilter(tint);
        }
        button.setContentDescription(connected
                ? "Casting to " + CastHostState.get().deviceName()
                        + " — tap for Displays"
                : "Cast to TV");
        button.setVisibility(View.VISIBLE);
    }

    /** A renderer is selected (or being selected): filled. */
    static boolean connected() {
        return CastHostState.get().hasSession();
    }

    /** Re-render every live header (select / disconnect /
     *  state change). Dead slots are pruned. Main thread. */
    static void refreshAll() {
        List<Slot> copy;
        synchronized (SLOTS) { copy = new ArrayList<>(SLOTS); }
        for (Slot s : copy) {
            Activity a = s.activity.get();
            ImageButton b = s.button.get();
            if (a == null || b == null || a.isFinishing()
                    || a.isDestroyed()) {
                synchronized (SLOTS) { SLOTS.remove(s); }
                continue;
            }
            refresh(a, b, s.onPlayer);
        }
    }

    private static Bitmap mask(String moduleId, String asset) {
        try {
            byte[] bytes = ModuleLoader.asset(moduleId, asset);
            if (bytes == null) return null;
            return BitmapFactory.decodeByteArray(
                    bytes, 0, bytes.length);
        } catch (Throwable t) {
            return null;
        }
    }
}
