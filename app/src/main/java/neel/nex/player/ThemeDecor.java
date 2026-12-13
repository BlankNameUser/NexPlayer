package neel.nex.player;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import neel.nex.player.modules.host.ModuleHost;

/** Module-theme decor (5.0.15-test, extended 5.0.16-test). The
 *  wallpaper replaces the solid page on every themed screen. In
 *  blur mode a blurred copy of the wallpaper (RenderEffect on
 *  API 31+, precomputed bitmap below — see ThemeBlur) sits over
 *  the sharp one at the maker's intensity, and folder/file
 *  cards, rows and panels become glassy frosted translucent
 *  surfaces whose alpha is contrast-guarded (ThemeEngine
 *  .glassAlpha) so text stays readable. In solid mode the
 *  wallpaper stays sharp and cards are opaque palette surface.
 *  A view-tree pass remaps text/control colours to palette
 *  roles; RecyclerView rows are frosted as they attach, so
 *  scrolled-in folder/file cards match. Thumbnails and artwork
 *  ImageViews are never touched; the bottom nav (BottomNav owns
 *  its colours/icons) and refresh icons (ThemeIcons) are left
 *  to their owners; the player only gets accent-tinted controls
 *  (no wallpaper). */
final class ThemeDecor {
    private static final int TAG_BG = 0x4E5854;   // "NXT"

    private ThemeDecor() {}

    static void decorate(Activity a, ThemeEngine.Active act) {
        try {
            ViewGroup decor = (ViewGroup) a.getWindow().getDecorView();
            installWallpaper(a, decor, act);
            ModuleHost.Palette p = act.palette;
            a.getWindow().setStatusBarColor(ThemeEngine.withAlpha(p.background, 0xCC));
            a.getWindow().setNavigationBarColor(ThemeEngine.withAlpha(p.background, 0xE6));
            walk(decor, act, true);
            ThemeIcons.applyRefresh(a, act);
        } catch (Exception ignored) {}
    }

    private static void installWallpaper(Activity a, ViewGroup decor,
                                         ThemeEngine.Active act) {
        if (decor.findViewWithTag(TAG_BG) != null) return;
        ModuleHost.Palette p = act.palette;
        float density = a.getResources().getDisplayMetrics().density;
        int index = 0;
        // Sharp wallpaper: subject-visible center crop, replacing
        // the solid page colour everywhere.
        ImageView wall = new ImageView(a);
        wall.setTag(TAG_BG);
        wall.setScaleType(ImageView.ScaleType.CENTER_CROP);
        wall.setBackgroundColor(p.background);
        if (act.wallpaper != null) {
            Bitmap bmp = ThemeBlur.decodeSampled(act.wallpaper, 1440);
            if (bmp != null) wall.setImageBitmap(bmp);
        }
        decor.addView(wall, index++, matchParent());
        // Frosted blur layer (blur mode only): blurred wallpaper
        // over the sharp one, opacity = maker intensity.
        if (act.blurMode() && act.wallpaper != null) {
            ImageView blur = new ImageView(a);
            blur.setScaleType(ImageView.ScaleType.CENTER_CROP);
            // 5.0.20: style scales blur radius only; intensity
            // itself is never multiplied (Deep at 65 used to
            // clamp to a full-strength 98).
            if (ThemeBlur.installBlurLayer(blur, act.wallpaper,
                    act.blurIntensity, density,
                    ThemeEngine.blurStyleFactor(act.blurStyle))) {
                decor.addView(blur, index++, matchParent());
            }
        }
        // Readability scrim: lighter when blur already softens
        // the picture, stronger in solid mode where text may sit
        // directly on sharp wallpaper.
        // 5.0.17: scrim stays light in blur mode — the device
        // evidence showed scrim + frosted full-screen root +
        // frosted cards stacking to solid maroon, wallpaper
        // invisible. Wallpaper must read through everywhere.
        int[] scrimA = ThemeBlur.scrimAlphas(act.blurIntensity,
                act.blurMode());
        int top = scrimA[0], mid = scrimA[1], bottom = scrimA[2];
        View scrim = new View(a);
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{ThemeEngine.withAlpha(p.background, top),
                          ThemeEngine.withAlpha(p.background, mid),
                          ThemeEngine.withAlpha(p.background, bottom)});
        scrim.setBackground(g);
        decor.addView(scrim, index++, matchParent());
        // Content root must let the wallpaper show through.
        for (int i = index; i < decor.getChildCount(); i++) {
            decor.getChildAt(i).setBackgroundColor(Color.TRANSPARENT);
        }
        a.getWindow().setBackgroundDrawable(
                new ColorDrawable(Color.TRANSPARENT));
    }

    private static ViewGroup.LayoutParams matchParent() {
        return new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private static void walk(View v, ThemeEngine.Active act, boolean root) {
        if (v == null || Integer.valueOf(TAG_BG).equals(v.getTag())) return;
        // BottomNav owns nav colours/icons; refresh icons are
        // ThemeIcons' — the generic pass must not flatten either.
        int id = v.getId();
        if (id == R.id.bottomNav || id == R.id.btnRefresh
                || id == R.id.scanSpinner || id == R.id.headerLogo) return;
        ModuleHost.Palette p = act.palette;
        if (v instanceof RecyclerView) {
            v.setBackgroundColor(Color.TRANSPARENT);
            hookRecycler((RecyclerView) v, act);
        } else if (v instanceof android.widget.ListView
                || v instanceof android.widget.ScrollView) {
            v.setBackgroundColor(Color.TRANSPARENT);
        } else if (v instanceof EditText) {
            EditText e = (EditText) v;
            e.setBackground(frost(act, 0xB3));
            e.setTextColor(p.text);
            e.setHintTextColor(ThemeEngine.withAlpha(p.secondary, 0xB3));
        } else if (v instanceof Button) {
            Button b = (Button) v;
            // Filled accent buttons keep an accent fill; ghost/text
            // buttons become frosted glass with focus-coloured text.
            if (isAccentFilled(b.getBackground())) {
                b.setBackground(solid(act, p.accent));
                b.setTextColor(p.onAccent);
            } else {
                b.setBackground(frost(act, 0x99));
                b.setTextColor(p.focus);
            }
        } else if (v instanceof TextView) {
            TextView t = (TextView) v;
            t.setTextColor(remapText(t.getCurrentTextColor(), p));
            if (hasSolidBg(v)) v.setBackground(frost(act, 0x73));
        } else if (v instanceof ImageView) {
            // Icons get palette tint only when they already carry a
            // tint; artwork/thumbnails (untinted) and themed slot
            // icons (tint cleared by ThemeIcons) are left alone.
            ImageView iv = (ImageView) v;
            if (iv.getImageTintList() != null) {
                iv.setImageTintList(ColorStateList.valueOf(p.focus));
            }
        } else if (v instanceof SeekBar || v instanceof ProgressBar) {
            tintProgress((ProgressBar) v, p);
        } else if (v instanceof Switch || v instanceof CheckBox) {
            ColorStateList tint = new ColorStateList(
                    new int[][]{{android.R.attr.state_checked}, {}},
                    new int[]{p.accent, p.secondary});
            if (v instanceof Switch) ((Switch) v).setThumbTintList(tint);
            else ((CheckBox) v).setButtonTintList(tint);
        } else if (v instanceof ViewGroup) {
            if (!root && (id == R.id.headerBar
                    || id == R.id.selectionBar)) {
                // 5.0.21 device evidence: the header is a
                // match_parent bar with no side margins, so
                // frosting it like a card painted rounded
                // corners flush to both screen edges (clipped,
                // asymmetric against the 12dp-inset folder
                // cards below). Inset it symmetrically to the
                // same 12dp the list uses, clip to the frost
                // outline, and give it a clean gap below.
                symmetricHeader(v, act);
            } else if (!root && id == R.id.toolbarRow) {
                // 5.0.21: sort/last-played row frosted as a card
                // became a thin empty strip under the header
                // whenever both children were gone. The row
                // itself stays transparent (its pill/button keep
                // their own surfaces) with symmetric padding
                // aligned to the 12dp list inset.
                v.setBackgroundColor(Color.TRANSPARENT);
                int side = Math.round(12 * density(v));
                v.setPadding(side, Math.round(2 * density(v)),
                        side, Math.round(2 * density(v)));
            } else if (!root && isFullScreen(v)) {
                // 5.0.17 root cause: the activity root layout
                // (match_parent, ?attr/nexBg) was frosted like a
                // card, painting translucent maroon over the
                // whole wallpaper; cards frosted again on top.
                // Full-screen containers are transparent, always.
                v.setBackgroundColor(Color.TRANSPARENT);
            } else if (!root && isCardBg(v) && isCardSized(v)
                    && id != R.id.itemThumbFrame) {
                // Folder/file cards and rows (selector row
                // backgrounds included — the foreground ripple
                // keeps pressed feedback) become glass.
                v.setBackground(frost(act, 0x73));
            } else if (!root && v.getBackground() instanceof ColorDrawable) {
                // Full-screen solid roots become transparent so the
                // wallpaper is the background everywhere.
                v.setBackgroundColor(Color.TRANSPARENT);
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) walk(g.getChildAt(i), act, false);
        }
    }


    /** Header/selection bar as a symmetric frosted card: equal
     *  12dp side margins (matching the RecyclerView inset so
     *  header and folder cards share both edges), 8dp top gap,
     *  6dp bottom gap, clipped to the rounded frost outline.
     *  Idempotent — decorate runs on every resume. */
    private static void symmetricHeader(View v,
                                        ThemeEngine.Active act) {
        float d = density(v);
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams m =
                    (ViewGroup.MarginLayoutParams) lp;
            int side = Math.round(12 * d);
            m.leftMargin = side;
            m.rightMargin = side;
            m.setMarginStart(side);
            m.setMarginEnd(side);
            m.topMargin = Math.round(8 * d);
            m.bottomMargin = Math.round(6 * d);
            v.setLayoutParams(m);
        }
        v.setClipToOutline(true);
        v.setBackground(frost(act, 0x73));
    }

    private static float density(View v) {
        return v.getResources().getDisplayMetrics().density;
    }

    /** Frost RecyclerView rows as they attach (scroll/recycle),
     *  not only the ones present at decorate time. Hooked once
     *  per RecyclerView; the act captured is refreshed because
     *  the tag stores the theme version it was hooked for. */
    private static void hookRecycler(final RecyclerView rv,
                                     final ThemeEngine.Active act) {
        Object hooked = rv.getTag(R.id.themeDecorHook);
        if (act.themeId.equals(hooked)) return;
        rv.setTag(R.id.themeDecorHook, act.themeId);
        rv.addOnChildAttachStateChangeListener(
                new RecyclerView.OnChildAttachStateChangeListener() {
                    @Override public void onChildViewAttachedToWindow(View child) {
                        ThemeEngine.Active now = ThemeEngine.active(child.getContext());
                        if (now != null) walk(child, now, false);
                    }
                    @Override public void onChildViewDetachedFromWindow(View child) {}
                });
    }

    /** Player controls: accent seek/progress + frosted panels. */
    static void tintControls(Activity a, ThemeEngine.Active act) {
        try {
            View decor = a.getWindow().getDecorView();
            tintWalk(decor, act.palette);
        } catch (Exception ignored) {}
    }

    private static void tintWalk(View v, ModuleHost.Palette p) {
        if (v instanceof SeekBar || v instanceof ProgressBar)
            tintProgress((ProgressBar) v, p);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) tintWalk(g.getChildAt(i), p);
        }
    }

    private static void tintProgress(ProgressBar bar, ModuleHost.Palette p) {
        ColorStateList tint = ColorStateList.valueOf(p.accent);
        bar.setProgressTintList(tint);
        bar.setProgressBackgroundTintList(
                ColorStateList.valueOf(ThemeEngine.withAlpha(p.text, 0x40)));
        if (bar instanceof SeekBar) ((SeekBar) bar).setThumbTintList(tint);
    }

    static GradientDrawable frost(ThemeEngine.Active act, int baseAlpha) {
        ModuleHost.Palette p = act.palette;
        int alpha = ThemeEngine.glassAlpha(p, act.blurMode(),
                act.blurIntensity, baseAlpha);
        GradientDrawable g = new GradientDrawable();
        // Gentle top-light gradient sells the glass; solid mode
        // collapses to the opaque surface colour.
        int top = ThemeEngine.withAlpha(
                ThemeEngine.blendOver(p.text, p.surface, 0x14), alpha);
        int bottom = ThemeEngine.withAlpha(p.surface, alpha);
        g.setColors(new int[]{top, bottom});
        g.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
        g.setCornerRadius(dp(act, act.cornerRadiusDp));
        g.setStroke(Math.max(1, (int) dp(act, 1)),
                ThemeEngine.withAlpha(p.border, 0xCC));
        return g;
    }

    private static GradientDrawable solid(ThemeEngine.Active act, int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(act, act.cornerRadiusDp));
        return g;
    }

    private static float dp(ThemeEngine.Active act, int dp) {
        return dp * android.content.res.Resources.getSystem()
                .getDisplayMetrics().density;
    }

    private static boolean hasSolidBg(View v) {
        Drawable bg = v.getBackground();
        return bg instanceof ColorDrawable || bg instanceof GradientDrawable;
    }

    /** Card/row backgrounds the glass pass may replace: solid,
     *  gradient and selector (row_bg_selectable) surfaces. */
    private static boolean isCardBg(View v) {
        Drawable bg = v.getBackground();
        return bg instanceof ColorDrawable || bg instanceof GradientDrawable
                || bg instanceof StateListDrawable;
    }

    /** Fills (nearly) the whole window: activity roots and
     *  full-page containers. Layout params decide before first
     *  measure; measured size decides after. */
    static boolean isFullScreen(View v) {
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp != null
                && lp.width == ViewGroup.LayoutParams.MATCH_PARENT
                && lp.height == ViewGroup.LayoutParams.MATCH_PARENT) {
            return true;
        }
        View rootView = v.getRootView();
        return rootView != null && rootView.getHeight() > 0
                && v.getHeight() >= rootView.getHeight() * 0.92f
                && v.getWidth() >= rootView.getWidth() * 0.92f;
    }

    private static boolean isCardSized(View v) {
        return v.getWidth() > 120 || v.getHeight() > 64
                || v.getLayoutParams() != null
                && v.getLayoutParams().width == ViewGroup.LayoutParams.MATCH_PARENT;
    }

    /** Was this background a saturated filled (accent) surface? */
    private static boolean isAccentFilled(Drawable bg) {
        if (bg instanceof ColorDrawable) {
            int c = ((ColorDrawable) bg).getColor();
            return saturation(c) > 0.35f && ThemeEngine.luminance(c) > 0.02;
        }
        return false;
    }

    private static float saturation(int c) {
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
        int max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
        return max == 0 ? 0f : (max - min) / (float) max;
    }

    /** Map an existing text colour to a palette role: saturated
     *  accent text -> focus, mid grey -> secondary, else primary.
     *  Colours already in the palette pass through unchanged, so
     *  repeated decorate passes are idempotent. */
    static int remapText(int current, ModuleHost.Palette p) {
        if (current == p.text || current == p.secondary
                || current == p.focus || current == p.accent
                || current == p.onAccent) return current;
        if (saturation(current) > 0.35f) return p.focus;
        double lum = ThemeEngine.luminance(current);
        if (lum > 0.12 && lum < 0.45) return p.secondary;
        return p.text;
    }
}
