package neel.nex.player;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** One installed-module card on the Modules page. Layout inspired
 *  by module-manager cards (name / version / author / description,
 *  action pills along the bottom) but NexPlayer's own: a header
 *  partition with a round module image, and a frosted pill — the
 *  module's banner (or icon) zoomed and blurred behind a
 *  translucent theme surface, like the audio album-art card.
 *  No enable/disable toggle and no Open pill: the whole card
 *  opens the module; only a trash Delete pill remains. */
final class ModuleCardView {
    interface Actions {
        void open(ModuleLoader.Loaded l);
        void delete(ModuleLoader.Loaded l);
        /** 5.1: open the module's feature switches. */
        void features(ModuleLoader.Loaded l);
    }

    private ModuleCardView() {}

    static View build(Context ctx, ModuleLoader.Loaded l, Actions actions) {
        float d = ctx.getResources().getDisplayMetrics().density;
        int card = Themes.color(ctx, R.attr.nexCard);
        int text = Themes.color(ctx, R.attr.nexText);
        int text2 = Themes.color(ctx, R.attr.nexText2);
        int accent = accentOf(ctx, l);

        FrameLayout root = new FrameLayout(ctx);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (12 * d);
        root.setLayoutParams(lp);
        root.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), 24 * d);
            }
        });
        root.setClipToOutline(true);
        root.setClickable(true);
        root.setFocusable(true);
        root.setContentDescription("Open " + l.manifest.name + " module");
        root.setOnClickListener(v -> actions.open(l));

        // Frosted backdrop: module artwork zoomed + blurred.
        Bitmap art = decode(l.banner != null ? l.banner : l.icon);
        if (art != null) {
            ImageView bg = new ImageView(ctx);
            bg.setImageBitmap(art);
            bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
            bg.setLayoutParams(new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            if (Build.VERSION.SDK_INT >= 31) {
                bg.setRenderEffect(RenderEffect.createBlurEffect(
                        60f, 60f, Shader.TileMode.CLAMP));
            }
            root.addView(bg);
        }
        // Translucent theme surface over the blur = frosted glass.
        View scrim = new View(ctx);
        scrim.setBackgroundColor(withAlpha(card, art != null ? 0xC8 : 0xFF));
        scrim.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(scrim);
        if (art == null) {
            // No artwork: soft accent wash so the pill still reads
            // as the module's own colour.
            View wash = new View(ctx);
            wash.setBackgroundColor(withAlpha(accent, 0x26));
            wash.setLayoutParams(new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            root.addView(wash);
        }

        LinearLayout body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding((int) (18 * d), (int) (16 * d),
                (int) (18 * d), (int) (14 * d));
        root.addView(body);

        // Header partition: round module image + name/version/author.
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(roundImage(ctx, l, accent, d));

        LinearLayout titles = new LinearLayout(ctx);
        titles.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = (int) (14 * d);
        titles.setLayoutParams(tp);
        TextView name = new TextView(ctx);
        name.setText(l.manifest.name);
        name.setTextSize(18);
        name.setTextColor(text);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        titles.addView(name);
        TextView meta = new TextView(ctx);
        meta.setText("Version: v" + l.manifest.version
                + "\nAuthor: " + l.manifest.author
                + (l.official ? " · Official" : " · Community"));
        meta.setTextSize(13);
        meta.setTextColor(text2);
        meta.setLineSpacing(0, 1.15f);
        titles.addView(meta);
        header.addView(titles);
        body.addView(header);

        if (!l.manifest.description.isEmpty()) {
            TextView desc = new TextView(ctx);
            desc.setText(l.manifest.description);
            desc.setTextSize(14);
            desc.setTextColor(text);
            desc.setLineSpacing(0, 1.2f);
            LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            dp2.topMargin = (int) (12 * d);
            desc.setLayoutParams(dp2);
            body.addView(desc);
        }

        View divider = new View(ctx);
        divider.setBackgroundColor(withAlpha(text2, 0x33));
        LinearLayout.LayoutParams dv = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, (int) d));
        dv.topMargin = (int) (14 * d);
        dv.bottomMargin = (int) (12 * d);
        divider.setLayoutParams(dv);
        body.addView(divider);

        // Bottom row: trash Delete pill only, bottom-right. The
        // whole card opens the module, so an Open pill is redundant.
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        View spacer = new View(ctx);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(
                0, 1, 1f));
        row.addView(spacer);
        // 5.1: modules that declare switchable features or offer a
        // settings page get one pill; switches + page open in a sheet.
        String label = settingsPillLabel(!l.manifest.features.isEmpty(),
                l.module instanceof neel.nex.player.modules.host.NexModuleSettings);
        if (label != null) {
            View features = pill(ctx, d, R.drawable.ic_tune, label,
                    accent, l.manifest.name + " " + label.toLowerCase(java.util.Locale.ROOT),
                    v -> actions.features(l));
            LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            fp.rightMargin = (int) (8 * d);
            features.setLayoutParams(fp);
            row.addView(features);
        }
        row.addView(deletePill(ctx, d, v -> actions.delete(l)));
        body.addView(row);
        // 5.1: this module asked for attention -> red dot, top-end.
        if (ModuleAttention.prefs(ctx).get(l.manifest.id)) {
            View dot = new View(ctx);
            dot.setBackgroundResource(R.drawable.update_dot);
            dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(
                    (int) (10 * d), (int) (10 * d), android.view.Gravity.TOP | android.view.Gravity.END);
            dlp.topMargin = (int) (14 * d);
            dlp.rightMargin = (int) (14 * d);
            root.addView(dot, dlp);
            root.setContentDescription(root.getContentDescription() + ", needs attention");
        }
        return root;
    }

    private static View roundImage(Context ctx, ModuleLoader.Loaded l,
            int accent, float d) {
        int size = (int) (56 * d);
        FrameLayout frame = new FrameLayout(ctx);
        frame.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        Bitmap icon = decode(l.icon);
        if (icon != null) {
            ImageView iv = new ImageView(ctx);
            iv.setImageBitmap(icon);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setLayoutParams(new FrameLayout.LayoutParams(size, size));
            iv.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) {
                    o.setOval(0, 0, v.getWidth(), v.getHeight());
                }
            });
            iv.setClipToOutline(true);
            frame.addView(iv);
        } else {
            // Fallback: generated initial avatar in the accent.
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(accent);
            View bg = new View(ctx);
            bg.setBackground(circle);
            bg.setLayoutParams(new FrameLayout.LayoutParams(size, size));
            frame.addView(bg);
            TextView initial = new TextView(ctx);
            String n = l.manifest.name.trim();
            initial.setText(n.isEmpty() ? "?" : n.substring(0, 1).toUpperCase());
            initial.setTextSize(24);
            initial.setTypeface(Typeface.DEFAULT_BOLD);
            initial.setTextColor(0xFFFFFFFF);
            initial.setGravity(Gravity.CENTER);
            initial.setLayoutParams(new FrameLayout.LayoutParams(size, size));
            frame.addView(initial);
        }
        return frame;
    }

    /** 5.1: label of the card's settings pill, or null for none. */
    static String settingsPillLabel(boolean hasFeatures, boolean hasSettings) {
        if (hasSettings) return "Settings";
        return hasFeatures ? "Features" : null;
    }

    private static View deletePill(Context ctx, float d,
            View.OnClickListener click) {
        return pill(ctx, d, R.drawable.ic_delete, "Delete", 0xFFBD6868,
                "Delete module", click);
    }

    private static View pill(Context ctx, float d, int iconRes, String text,
            int color, String description, View.OnClickListener click) {
        LinearLayout pill = new LinearLayout(ctx);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding((int) (16 * d), (int) (9 * d), (int) (18 * d), (int) (9 * d));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(999 * d);
        g.setColor(withAlpha(color, 0x26));
        pill.setBackground(g);
        pill.setClickable(true);
        pill.setFocusable(true);
        pill.setContentDescription(description);
        pill.setOnClickListener(click);
        ImageView trash = new ImageView(ctx);
        trash.setImageResource(iconRes);
        trash.setColorFilter(color);
        int s = (int) (18 * d);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(s, s);
        ip.rightMargin = (int) (7 * d);
        trash.setLayoutParams(ip);
        pill.addView(trash);
        TextView label = new TextView(ctx);
        label.setText(text);
        label.setTextSize(14);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setTextColor(color);
        pill.addView(label);
        return pill;
    }

    private static Bitmap decode(byte[] png) {
        if (png == null) return null;
        try { return BitmapFactory.decodeByteArray(png, 0, png.length); }
        catch (Exception e) { return null; }
    }

    private static int accentOf(Context ctx, ModuleLoader.Loaded l) {
        try {
            if (l.manifest.accent != null && !l.manifest.accent.isEmpty())
                return Color.parseColor(l.manifest.accent);
        } catch (Exception ignored) {}
        return Themes.color(ctx, R.attr.nexAccent);
    }

    private static int withAlpha(int color, int alpha) {
        return (alpha << 24) | (color & 0x00FFFFFF);
    }
}
