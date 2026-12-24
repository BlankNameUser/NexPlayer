package neel.nex.player;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** One installed-module row on the Modules page (5.3.3).
 *  Plain row on the page background — no card, no tinted surface;
 *  the ONLY accent-soft surface is the icon tile. Hairline
 *  dividers between rows are added by ModulesActivity.
 *  The tile glyph is the module's own signed icon.png from its
 *  .nx (white alpha mask), tinted nexAccentInk by the host so it
 *  follows the theme; a module with no icon (or a bad one) gets
 *  the host's generic glyph. The host ships no per-module icons.
 *  Tapping the row opens the module detail page; Delete lives
 *  inside the detail, never on the list. */
final class ModuleRowView {
    interface Actions {
        void detail(ModuleLoader.Loaded l);
    }

    private ModuleRowView() {}

    static float dp(Context ctx, float v) {
        return v * ctx.getResources().getDisplayMetrics().density;
    }

    /** Uniform tile: nexAccentSoft fill, glyph tinted nexAccentInk.
     *  Same size/radius on list and detail (detail passes bigger). */
    static View tile(Context ctx, ModuleLoader.Loaded l, int sizeDp) {
        float d = ctx.getResources().getDisplayMetrics().density;
        int size = (int) (sizeDp * d);
        FrameLayout frame = new FrameLayout(ctx);
        frame.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(12 * d);
        bg.setColor(Themes.color(ctx, R.attr.nexAccentSoft));
        frame.setBackground(bg);
        ImageView glyph = new ImageView(ctx);
        Bitmap icon = moduleIcon(l.icon);
        if (icon != null) glyph.setImageBitmap(icon);
        else glyph.setImageResource(R.drawable.ic_module_generic);
        glyph.setColorFilter(Themes.color(ctx, R.attr.nexAccentInk));
        int g = (int) (sizeDp * 0.55f * d);
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(g, g);
        glp.gravity = Gravity.CENTER;
        glyph.setLayoutParams(glp);
        glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        frame.addView(glyph);
        return frame;
    }

    /** The module's signed icon.png decoded near tile size, or null
     *  when absent/undecodable (caller shows the generic glyph).
     *  NxPackage already validated it as a PNG at install/load. */
    static Bitmap moduleIcon(byte[] png) {
        if (png == null || png.length == 0) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(png, 0, png.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = 1;
            while (bounds.outWidth / (opts.inSampleSize * 2) >= 96
                    && bounds.outHeight / (opts.inSampleSize * 2) >= 96)
                opts.inSampleSize *= 2;
            return BitmapFactory.decodeByteArray(png, 0, png.length, opts);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Short one-liner for the list row: host wording for known
     *  modules, short enough to finish without truncation at
     *  phone width. The detail page keeps the module's full
     *  manifest description. Unknown modules fall back to their
     *  own description. */
    static String shortLine(ModuleLoader.Loaded l) {
        switch (l.manifest.id) {
            case "neel.nex.abrepeat": return "Loop part of a video exactly";
            case "neel.nex.cast": return "Chromecast / built-in TV cast";
            case "neel.nex.dlna": return "DLNA servers on your Wi-Fi";
            case "neel.nex.mediainfo": return "Quality and codecs in Details";
            case "neel.nex.playercontrols": return "Brightness, volume and lock";
            case "neel.nex.playertheme": return "Build your own theme";
            case "neel.nex.skipintro": return "Skip intros and credits";
            case "neel.nex.smbserver": return "Share a folder over SMB";
            case "neel.nex.subtitles": return "Online subtitle search";
            case "neel.nex.themes": return "Themes for the whole player";
            case "neel.nex.updates": return "Daily check, one-tap install";
            case "neel.nex.vault": return "Biometric encrypted files";
            default: return l.manifest.description;
        }
    }

    static View build(Context ctx, ModuleLoader.Loaded l, Actions actions) {
        int text = Themes.color(ctx, R.attr.nexText);
        int text2 = Themes.color(ctx, R.attr.nexText2);

        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight((int) dp(ctx, 68));
        // Page padding (16dp) is the list's; the row itself adds
        // none horizontally, so tile and version/chevron sit on
        // the same 16dp edges as the title and buttons.
        row.setPadding(0, (int) dp(ctx, 12), 0, (int) dp(ctx, 12));
        TypedValue ripple = new TypedValue();
        if (ctx.getTheme().resolveAttribute(
                android.R.attr.selectableItemBackground, ripple, true))
            row.setBackgroundResource(ripple.resourceId);
        row.setClickable(true);
        row.setFocusable(true);
        boolean attention = ModuleAttention.prefs(ctx).get(l.manifest.id);
        row.setContentDescription(l.manifest.name + " module, version "
                + l.manifest.version + (attention ? ", needs attention" : ""));
        row.setOnClickListener(v -> actions.detail(l));

        row.addView(tile(ctx, l, 44));

        LinearLayout titles = new LinearLayout(ctx);
        titles.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = (int) dp(ctx, 14);
        tp.rightMargin = (int) dp(ctx, 12);
        titles.setLayoutParams(tp);
        TextView name = new TextView(ctx);
        name.setText(l.manifest.name);
        name.setTextSize(16);
        name.setTextColor(text);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(name);
        String line = shortLine(l);
        if (!line.isEmpty()) {
            TextView desc = new TextView(ctx);
            desc.setText(line);
            desc.setTextSize(13);
            desc.setTextColor(text2);
            desc.setMaxLines(1);
            desc.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            dlp.topMargin = (int) dp(ctx, 2);
            desc.setLayoutParams(dlp);
            titles.addView(desc);
        }
        row.addView(titles);

        if (attention) {
            View dot = new View(ctx);
            dot.setBackgroundResource(R.drawable.update_dot);
            dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            int s = (int) dp(ctx, 9);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(s, s);
            dlp.rightMargin = (int) dp(ctx, 10);
            dot.setLayoutParams(dlp);
            row.addView(dot);
        }

        TextView version = new TextView(ctx);
        version.setText(l.manifest.version);
        version.setTextSize(13);
        version.setTextColor(text2);
        version.setMaxLines(1);
        row.addView(version);

        ImageView chevron = new ImageView(ctx);
        chevron.setImageResource(R.drawable.ic_chevron_right);
        chevron.setColorFilter(text2);
        int cs = (int) dp(ctx, 20);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(cs, cs);
        clp.leftMargin = (int) dp(ctx, 4);
        chevron.setLayoutParams(clp);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(chevron);

        row.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return row;
    }
}
