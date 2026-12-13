package neel.nex.player.modules.themes;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.RenderEffect;
import android.graphics.Shader;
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

/** Live Akatsuki preview: a mock mini-screen over the wallpaper —
 *  sample frosted cards and a bottom-nav pill whose glass follows
 *  the mode/blur controls in real time. On API 31+ the card
 *  backdrop is a genuinely blurred copy of the wallpaper
 *  (RenderEffect, radius from the slider); below that, frost is
 *  shown by surface translucency. Solid mode (or blur 0) makes
 *  every surface opaque over a heavily dimmed wallpaper. */
final class ThemesPreview {
    private final Activity activity;
    private final float density;
    private final Bitmap wallpaper;
    private final List<FrameLayout> glass = new ArrayList<>();
    private final List<ImageView> backdrops = new ArrayList<>();
    private final List<View> tints = new ArrayList<>();
    private View scrim;
    private ImageView cloudMark;

    ThemesPreview(Activity activity, Bitmap wallpaper,
                  Bitmap cloud, Bitmap shuriken) {
        this.activity = activity;
        this.density = activity.getResources().getDisplayMetrics().density;
        this.wallpaper = wallpaper;
        this.cloudBmp = cloud;
        this.shurikenBmp = shuriken;
    }

    private final Bitmap cloudBmp;
    private final Bitmap shurikenBmp;

    private int dp(int v) { return Math.round(v * density); }

    View root() {
        FrameLayout frame = new FrameLayout(activity);
        frame.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(330)));
        GradientDrawable clip = new GradientDrawable();
        clip.setCornerRadius(dp(16));
        clip.setColor(AkatsukiTheme.BACKGROUND);
        frame.setBackground(clip);
        frame.setClipToOutline(true);

        ImageView wall = new ImageView(activity);
        wall.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (wallpaper != null) wall.setImageBitmap(wallpaper);
        frame.addView(wall, match());
        scrim = new View(activity);
        frame.addView(scrim, match());

        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), dp(14), dp(14), dp(12));
        frame.addView(col, match());

        col.addView(headerRow());
        col.addView(sampleCard("Itachi — red moon",
                "Movie · 4K · HDR", true));
        col.addView(sampleCard("Akatsuki cloud",
                "Series · 1080p · Ep 7", false));
        View spacer = new View(activity);
        col.addView(spacer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        col.addView(navPill());

        cloudMark = new ImageView(activity);
        if (cloudBmp != null) cloudMark.setImageBitmap(cloudBmp);
        FrameLayout.LayoutParams clp =
                new FrameLayout.LayoutParams(dp(96), dp(63));
        clp.gravity = Gravity.BOTTOM | Gravity.END;
        clp.setMargins(0, 0, dp(8), dp(64));
        frame.addView(cloudMark, clp);
        return frame;
    }

    private View headerRow() {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(2), 0, dp(2), dp(12));
        ImageView shuriken = new ImageView(activity);
        if (shurikenBmp != null) shuriken.setImageBitmap(shurikenBmp);
        shuriken.setColorFilter(0xE6F5E9DC,
                android.graphics.PorterDuff.Mode.SRC_IN);
        row.addView(shuriken, new LinearLayout.LayoutParams(dp(26), dp(26)));
        TextView t = new TextView(activity);
        t.setText("  Home");
        t.setTextColor(AkatsukiTheme.TEXT);
        t.setTextSize(18);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        row.addView(t);
        return row;
    }

    private View sampleCard(String title, String sub, boolean cloudThumb) {
        FrameLayout card = glassSurface(18);
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        ImageView thumb = new ImageView(activity);
        Bitmap bmp = cloudThumb ? cloudBmp : shurikenBmp;
        if (bmp != null) thumb.setImageBitmap(bmp);
        if (!cloudThumb) thumb.setColorFilter(0xCCF5E9DC,
                android.graphics.PorterDuff.Mode.SRC_IN);
        thumb.setScaleType(ImageView.ScaleType.FIT_CENTER);
        row.addView(thumb, new LinearLayout.LayoutParams(dp(46), dp(36)));
        LinearLayout texts = new LinearLayout(activity);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(12), 0, 0, 0);
        TextView t = new TextView(activity);
        t.setText(title);
        t.setTextColor(AkatsukiTheme.TEXT);
        t.setTextSize(15);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        texts.addView(t);
        TextView s = new TextView(activity);
        s.setText(sub);
        s.setTextColor(AkatsukiTheme.SECONDARY);
        s.setTextSize(12);
        texts.addView(s);
        row.addView(texts);
        card.addView(row, match());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(64));
        lp.bottomMargin = dp(10);
        card.setLayoutParams(lp);
        return card;
    }

    private View navPill() {
        FrameLayout pill = glassSurface(26);
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        String[] labels = {"Home", "Videos", "Modules", "Settings"};
        for (int i = 0; i < labels.length; i++) {
            TextView t = new TextView(activity);
            t.setText(labels[i]);
            t.setTextSize(11);
            t.setGravity(Gravity.CENTER);
            t.setTextColor(i == 2 ? AkatsukiTheme.FOCUS
                    : AkatsukiTheme.SECONDARY);
            if (i == 2) t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            row.addView(t, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        }
        pill.addView(row, match());
        pill.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
        return pill;
    }

    /** A glass surface: blurred wallpaper backdrop + frost tint,
     *  restyled by update() as the controls move. */
    private FrameLayout glassSurface(int radiusDp) {
        FrameLayout f = new FrameLayout(activity);
        GradientDrawable clip = new GradientDrawable();
        clip.setCornerRadius(dp(radiusDp));
        clip.setColor(Color.TRANSPARENT);
        f.setBackground(clip);
        f.setClipToOutline(true);
        ImageView backdrop = new ImageView(activity);
        backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (wallpaper != null) backdrop.setImageBitmap(wallpaper);
        f.addView(backdrop, match());
        backdrops.add(backdrop);
        View tint = new View(activity);
        f.addView(tint, match());
        tints.add(tint);
        glass.add(f);
        f.setTag(radiusDp);
        return f;
    }

    /** Restyle every glass surface for mode + blur (0..100). */
    void update(String mode, int blur) {
        boolean solid = AkatsukiTheme.isSolid(mode, blur);
        int b = AkatsukiTheme.clampBlur(blur);
        // Frost tint: light touch at low blur, deep glass at max.
        int tintAlpha = solid ? 0xFF : Math.round(0xE6 - b * 1.15f);
        int scrimAlpha = solid ? 0xD9 : 0x40;
        scrim.setBackgroundColor(withAlpha(AkatsukiTheme.BACKGROUND,
                scrimAlpha));
        if (cloudMark != null) cloudMark.setAlpha(solid ? 0.35f : 0.9f);
        for (int i = 0; i < glass.size(); i++) {
            FrameLayout f = glass.get(i);
            int radiusDp = (Integer) f.getTag();
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(radiusDp));
            bg.setColor(withAlpha(AkatsukiTheme.SURFACE, tintAlpha));
            bg.setStroke(Math.max(1, dp(1)),
                    withAlpha(AkatsukiTheme.BORDER, solid ? 0xFF : 0xCC));
            // Tint layer between backdrop and content, so the
            // blurred wallpaper shows through but text stays crisp.
            tints.get(i).setBackground(bg);
            ImageView backdrop = backdrops.get(i);
            backdrop.setVisibility(solid ? View.GONE : View.VISIBLE);
            if (!solid && Build.VERSION.SDK_INT >= 31) {
                float radius = Math.max(0.1f, b / 100f * 28f * density);
                backdrop.setRenderEffect(RenderEffect.createBlurEffect(
                        radius, radius, Shader.TileMode.CLAMP));
            } else if (Build.VERSION.SDK_INT >= 31) {
                backdrop.setRenderEffect(null);
            }
        }
    }

    private FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
    }

    static int withAlpha(int argb, int alpha) {
        return (alpha << 24) | (argb & 0x00FFFFFF);
    }
}
