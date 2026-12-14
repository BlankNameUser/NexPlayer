package neel.nex.player.modules.nxtheme;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import neel.nex.player.modules.host.ModuleHost;

/** Realtime preview: a mock Home screen wearing the draft —
 *  header logo slot, title, refresh slot (with invert), browsing
 *  cards, folder rows and the bottom nav with custom nav icons —
 *  over the user's wallpaper. Blur mode puts a genuinely blurred
 *  wallpaper copy behind every glass surface (RenderEffect on
 *  API 31+, translucent tint below that); solid mode makes every
 *  surface opaque. Blur style mirrors the host: soft = gentler
 *  blur + lighter scrim, deep = stronger blur + deeper scrim.
 *  Rebuilt wholesale on every draft change. */
final class ThemePreview {
    private final Activity activity;
    private final float density;
    private final ThemeDraft draft;
    private final Map<String, Bitmap> images;
    private final List<ImageView> backdrops = new ArrayList<>();
    private final List<View> tints = new ArrayList<>();

    ThemePreview(Activity activity, ThemeDraft draft,
                 Map<String, Bitmap> images) {
        this.activity = activity;
        this.density = activity.getResources().getDisplayMetrics().density;
        this.draft = draft;
        this.images = images;
    }

    private int dp(int v) { return Math.round(v * density); }

    View root() {
        FrameLayout frame = new FrameLayout(activity);
        frame.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(400)));
        GradientDrawable clip = new GradientDrawable();
        clip.setCornerRadius(dp(18));
        clip.setColor(draft.background);
        frame.setBackground(clip);
        frame.setClipToOutline(true);

        Bitmap wall = images.get(ModuleHost.SLOT_WALLPAPER);
        if (wall != null && !draft.solid()) {
            ImageView wallView = new ImageView(activity);
            wallView.setScaleType(ImageView.ScaleType.CENTER_CROP);
            wallView.setImageBitmap(wall);
            frame.addView(wallView, match());
            View scrim = new View(activity);
            scrim.setBackgroundColor(ThemeDraft.withAlpha(
                    draft.background, scrimAlpha()));
            frame.addView(scrim, match());
        } else if (wall != null) {
            // Solid: wallpaper hidden behind opaque surfaces; show
            // it heavily dimmed so the user sees what is parked.
            ImageView wallView = new ImageView(activity);
            wallView.setScaleType(ImageView.ScaleType.CENTER_CROP);
            wallView.setImageBitmap(wall);
            frame.addView(wallView, match());
            View scrim = new View(activity);
            scrim.setBackgroundColor(ThemeDraft.withAlpha(
                    draft.background, 0xE0));
            frame.addView(scrim, match());
        }

        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), dp(14), dp(14), dp(12));
        frame.addView(col, match());

        col.addView(headerRow());
        col.addView(browsingCard("Movie title", "Movie · 4K · HDR"));
        col.addView(browsingCard("Series title", "Series · 1080p · Ep 7"));
        col.addView(folderCard());
        View spacer = new View(activity);
        col.addView(spacer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        col.addView(navBar());
        styleGlass();
        return frame;
    }

    // Mirrors host 5.0.20: light scrim (palette background must
    // not wash the wallpaper), perceptual radius curve, style
    // scales radius only.
    private int scrimAlpha() {
        float fade = 1f - 0.5f * (draft.blurIntensity / 100f);
        return Math.round(0x0D * fade);
    }

    private float blurRadiusPx() {
        float base = 30f * (float) Math.pow(
                draft.blurIntensity / 100f, 1.5);
        if (ModuleHost.ThemeSpec.BLUR_SOFT.equals(draft.blurStyle))
            base *= 0.65f;
        else if (ModuleHost.ThemeSpec.BLUR_DEEP.equals(draft.blurStyle))
            base *= 1.35f;
        return Math.max(0.1f, base * density);
    }

    private View headerRow() {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(2), 0, dp(2), dp(12));

        Bitmap header = images.get(ModuleHost.SLOT_HEADER);
        if (header != null) {
            ImageView logo = new ImageView(activity);
            logo.setImageBitmap(header);
            logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
            row.addView(logo, new LinearLayout.LayoutParams(dp(40), dp(40)));
        } else {
            TextView placeholder = label("Logo", draft.secondary, 11, true);
            placeholder.setGravity(Gravity.CENTER);
            placeholder.setBackground(rounded(
                    ThemeDraft.withAlpha(draft.accentSoft, 0xCC), 10,
                    ThemeDraft.withAlpha(draft.border, 0xAA)));
            row.addView(placeholder,
                    new LinearLayout.LayoutParams(dp(40), dp(40)));
        }

        TextView title = label("  Home", draft.text, 19, true);
        row.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        row.addView(refreshView());
        return row;
    }

    private View refreshView() {
        Bitmap bmp = images.get(ModuleHost.SLOT_REFRESH);
        FrameLayout box = new FrameLayout(activity);
        box.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38)));
        if (draft.refreshInvert) {
            // Inverted: light disc behind the glyph, like the host
            // flipping a dark icon for a dark wallpaper.
            View disc = new View(activity);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(draft.text);
            disc.setBackground(g);
            box.addView(disc, match());
        }
        if (bmp != null) {
            ImageView icon = new ImageView(activity);
            icon.setImageBitmap(bmp);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            icon.setPadding(dp(6), dp(6), dp(6), dp(6));
            if (draft.refreshInvert) icon.setColorFilter(invertFilter());
            box.addView(icon, match());
        } else {
            TextView glyph = label("↻",
                    draft.refreshInvert ? draft.background : draft.focus,
                    20, true);
            glyph.setGravity(Gravity.CENTER);
            box.addView(glyph, match());
        }
        return box;
    }

    private static ColorMatrixColorFilter invertFilter() {
        ColorMatrix m = new ColorMatrix(new float[]{
                -1, 0, 0, 0, 255,
                0, -1, 0, 0, 255,
                0, 0, -1, 0, 255,
                0, 0, 0, 1, 0});
        return new ColorMatrixColorFilter(m);
    }

    private View browsingCard(String title, String sub) {
        FrameLayout card = glassSurface(draft.cornerRadius);
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));

        TextView thumb = label("▶", draft.onAccent, 16, true);
        thumb.setGravity(Gravity.CENTER);
        thumb.setBackground(rounded(draft.accent, 10, 0));
        row.addView(thumb, new LinearLayout.LayoutParams(dp(48), dp(38)));

        LinearLayout texts = new LinearLayout(activity);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(12), 0, 0, 0);
        texts.addView(label(title, draft.text, 15, true));
        texts.addView(label(sub, draft.secondary, 12, false));
        row.addView(texts);
        card.addView(row, match());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(62));
        lp.bottomMargin = dp(10);
        card.setLayoutParams(lp);
        return card;
    }

    private View folderCard() {
        FrameLayout card = glassSurface(draft.cornerRadius);
        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), dp(10), dp(14), dp(10));
        col.addView(folderRow("Movies", "24 items"));
        View line = new View(activity);
        line.setBackgroundColor(ThemeDraft.withAlpha(draft.border, 0x88));
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        llp.topMargin = dp(8);
        llp.bottomMargin = dp(8);
        col.addView(line, llp);
        col.addView(folderRow("Series", "12 items"));
        card.addView(col, match());
        card.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return card;
    }

    private View folderRow(String name, String meta) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView folder = label("▸", draft.focus, 16, true);
        row.addView(folder);
        TextView n = label("  " + name, draft.text, 14, true);
        row.addView(n, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(label(meta, draft.secondary, 12, false));
        return row;
    }

    private View navBar() {
        String[] labels = {"Home", "Videos", "Network", "Modules",
                "Settings"};
        String[] slots = {ModuleHost.SLOT_NAV_HOME,
                ModuleHost.SLOT_NAV_VIDEOS, ModuleHost.SLOT_NAV_NETWORK,
                ModuleHost.SLOT_NAV_MODULES, ModuleHost.SLOT_NAV_SETTINGS};
        String[] glyphs = {"⌂", "▶", "◎", "▦", "⚙"};

        FrameLayout bar;
        if (draft.navColor != 0) {
            bar = new FrameLayout(activity);
            bar.setBackground(rounded(draft.navColor, 26,
                    ThemeDraft.withAlpha(draft.border, 0xAA)));
            bar.setClipToOutline(true);
        } else {
            bar = glassSurface(26);
        }
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        for (int i = 0; i < labels.length; i++) {
            boolean selected = i == 0;
            LinearLayout cell = new LinearLayout(activity);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            Bitmap bmp = images.get(slots[i]);
            if (bmp != null) {
                ImageView icon = new ImageView(activity);
                icon.setImageBitmap(bmp);
                icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                cell.addView(icon,
                        new LinearLayout.LayoutParams(dp(24), dp(24)));
            } else {
                TextView glyph = label(glyphs[i],
                        selected ? draft.focus : draft.secondary, 16,
                        selected);
                glyph.setGravity(Gravity.CENTER);
                cell.addView(glyph);
            }
            TextView t = label(labels[i],
                    selected ? draft.focus : draft.secondary, 10, selected);
            t.setGravity(Gravity.CENTER);
            cell.addView(t);
            row.addView(cell, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        }
        bar.addView(row, match());
        bar.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));
        return bar;
    }

    /** Glass surface: blurred wallpaper backdrop + frost tint,
     *  styled once the tree is built (styleGlass). */
    private FrameLayout glassSurface(int radiusDp) {
        FrameLayout f = new FrameLayout(activity);
        GradientDrawable clip = new GradientDrawable();
        clip.setCornerRadius(dp(Math.max(4, radiusDp)));
        clip.setColor(Color.TRANSPARENT);
        f.setBackground(clip);
        f.setClipToOutline(true);
        Bitmap wall = images.get(ModuleHost.SLOT_WALLPAPER);
        ImageView backdrop = new ImageView(activity);
        backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (wall != null) backdrop.setImageBitmap(wall);
        f.addView(backdrop, match());
        backdrops.add(backdrop);
        View tint = new View(activity);
        f.addView(tint, match());
        tints.add(tint);
        f.setTag(radiusDp);
        return f;
    }

    private void styleGlass() {
        boolean solid = draft.solid();
        boolean hasWall = images.get(ModuleHost.SLOT_WALLPAPER) != null;
        int tintAlpha;
        if (solid || !hasWall) {
            tintAlpha = 0xFF;
        } else {
            // Glassier as intensity rises; style shifts the frost.
            tintAlpha = Math.round(0xB8
                    - (draft.blurIntensity - 50) / 2f);
            if (ModuleHost.ThemeSpec.BLUR_SOFT.equals(draft.blurStyle))
                tintAlpha -= 0x10;
            else if (ModuleHost.ThemeSpec.BLUR_DEEP.equals(draft.blurStyle))
                tintAlpha += 0x10;
            tintAlpha = ThemeDraft.clamp(tintAlpha, 0x80, 0xE6);
        }
        for (int i = 0; i < tints.size(); i++) {
            int radiusDp = (Integer) ((View) tints.get(i).getParent())
                    .getTag();
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(Math.max(4, radiusDp)));
            bg.setColor(ThemeDraft.withAlpha(draft.surface, tintAlpha));
            bg.setStroke(Math.max(1, dp(1)), ThemeDraft.withAlpha(
                    draft.border, solid ? 0xFF : 0xCC));
            tints.get(i).setBackground(bg);
            ImageView backdrop = backdrops.get(i);
            boolean showBackdrop = !solid && hasWall;
            backdrop.setVisibility(showBackdrop ? View.VISIBLE : View.GONE);
            if (Build.VERSION.SDK_INT >= 31) {
                if (showBackdrop) {
                    float r = blurRadiusPx();
                    backdrop.setRenderEffect(RenderEffect.createBlurEffect(
                            r, r, Shader.TileMode.CLAMP));
                } else {
                    backdrop.setRenderEffect(null);
                }
            }
        }
    }

    private GradientDrawable rounded(int fill, int radiusDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (stroke != 0) g.setStroke(Math.max(1, dp(1)), stroke);
        return g;
    }

    private TextView label(String s, int color, int sizeSp, boolean bold) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(sizeSp);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
    }
}
