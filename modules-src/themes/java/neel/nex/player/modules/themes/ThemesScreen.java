package neel.nex.player.modules.themes;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

/** Themes module screen: Akatsuki live preview over its own
 *  wallpaper, glass controls (Blur/Solid mode toggle + blur
 *  intensity slider, 0 = solid/no blur, max = full frost),
 *  palette swatches, Apply / Update / Remove. Colours are the
 *  theme's own (maker's taste); once applied, the host palette
 *  contract makes every other screen match. */
final class ThemesScreen {
    private final ThemesModule module;
    private final Activity activity;
    private final float density;
    private final ThemeSettings settings;
    private ThemesPreview preview;
    private TextView status;
    private TextView blurLabel;
    private Button applyBtn, removeBtn, blurModeBtn, solidModeBtn;
    private SeekBar blurSlider;
    private LinearLayout sliderBlock;

    ThemesScreen(ThemesModule module, Activity activity) {
        this.module = module;
        this.activity = activity;
        this.density = activity.getResources().getDisplayMetrics().density;
        this.settings = ThemeSettings.load(activity);
    }

    private int dp(int v) { return Math.round(v * density); }

    View root() {
        FrameLayout frame = new FrameLayout(activity);
        frame.setBackgroundColor(AkatsukiTheme.BACKGROUND);
        ImageView wall = new ImageView(activity);
        wall.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Bitmap bmp = assetBitmap("wallpaper.jpg");
        if (bmp != null) wall.setImageBitmap(bmp);
        wall.setColorFilter(0x660D1017, android.graphics.PorterDuff.Mode.SRC_OVER);
        frame.addView(wall, match());

        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(28), dp(20), dp(48));
        scroll.addView(col, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        frame.addView(scroll, match());

        col.addView(titleRow());
        col.addView(subtitle("Module themes restyle the whole player — "
                + "wallpaper, frosted cards, nav and controls."));
        col.addView(previewCard());
        col.addView(glassCard());
        col.addView(paletteCard());
        col.addView(actionCard());
        syncControls();
        refresh();
        return frame;
    }

    private FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private View titleRow() {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(activity);
        t.setText("Themes");
        t.setTextColor(AkatsukiTheme.TEXT);
        t.setTextSize(30);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        row.addView(t);
        ImageView cloud = new ImageView(activity);
        Bitmap bmp = assetBitmap("cloud.png");
        if (bmp != null) cloud.setImageBitmap(bmp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(54), dp(35));
        lp.leftMargin = dp(10);
        row.addView(cloud, lp);
        return row;
    }

    private TextView subtitle(String s) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setTextColor(AkatsukiTheme.SECONDARY);
        t.setTextSize(14);
        t.setPadding(0, dp(6), 0, dp(18));
        return t;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(activity);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(18), dp(16), dp(18), dp(16));
        GradientDrawable g = new GradientDrawable();
        g.setColor(ThemesPreview.withAlpha(AkatsukiTheme.SURFACE, 0xB8));
        g.setCornerRadius(dp(22));
        g.setStroke(Math.max(1, dp(1)),
                ThemesPreview.withAlpha(AkatsukiTheme.BORDER, 0xCC));
        c.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(16);
        c.setLayoutParams(lp);
        return c;
    }

    private TextView cardLabel(String s) {
        TextView label = new TextView(activity);
        label.setText(s);
        label.setTextColor(AkatsukiTheme.FOCUS);
        label.setTextSize(12);
        label.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        label.setPadding(0, 0, 0, dp(12));
        return label;
    }

    private View previewCard() {
        LinearLayout c = card();
        preview = new ThemesPreview(activity, assetBitmap("wallpaper.jpg"),
                assetBitmap("cloud.png"), assetBitmap("shuriken.png"));
        c.addView(preview.root());
        TextView name = new TextView(activity);
        name.setText("Akatsuki");
        name.setTextColor(AkatsukiTheme.TEXT);
        name.setTextSize(22);
        name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        name.setPadding(0, dp(14), 0, dp(4));
        c.addView(name);
        TextView desc = new TextView(activity);
        desc.setText("Red moon, black cloak, Akatsuki cloud. Frosted "
                + "maroon glass over the wallpaper on every screen; "
                + "cream text stays readable with a contrast guard. "
                + "The preview above follows the glass controls live.");
        desc.setTextColor(AkatsukiTheme.SECONDARY);
        desc.setTextSize(14);
        c.addView(desc);
        status = new TextView(activity);
        status.setTextSize(13);
        status.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        status.setPadding(0, dp(10), 0, 0);
        c.addView(status);
        return c;
    }

    /** Mode toggle (Blur | Solid) + blur intensity slider. */
    private View glassCard() {
        LinearLayout c = card();
        c.addView(cardLabel("GLASS"));

        LinearLayout segmented = new LinearLayout(activity);
        segmented.setOrientation(LinearLayout.HORIZONTAL);
        segmented.setPadding(dp(4), dp(4), dp(4), dp(4));
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(ThemesPreview.withAlpha(AkatsukiTheme.BACKGROUND, 0x99));
        pill.setCornerRadius(dp(24));
        pill.setStroke(Math.max(1, dp(1)),
                ThemesPreview.withAlpha(AkatsukiTheme.BORDER, 0xCC));
        segmented.setBackground(pill);
        blurModeBtn = segmentButton("Blur", AkatsukiTheme.MODE_BLUR);
        solidModeBtn = segmentButton("Solid", AkatsukiTheme.MODE_SOLID);
        segmented.addView(blurModeBtn);
        segmented.addView(solidModeBtn);
        c.addView(segmented);

        sliderBlock = new LinearLayout(activity);
        sliderBlock.setOrientation(LinearLayout.VERTICAL);
        LinearLayout labelRow = new LinearLayout(activity);
        labelRow.setOrientation(LinearLayout.HORIZONTAL);
        labelRow.setGravity(Gravity.CENTER_VERTICAL);
        labelRow.setPadding(0, dp(16), 0, dp(2));
        ImageView shuriken = new ImageView(activity);
        Bitmap shBmp = assetBitmap("shuriken.png");
        if (shBmp != null) shuriken.setImageBitmap(shBmp);
        shuriken.setColorFilter(0xCCF5E9DC,
                android.graphics.PorterDuff.Mode.SRC_IN);
        labelRow.addView(shuriken,
                new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView label = new TextView(activity);
        label.setText("  Blur intensity");
        label.setTextColor(AkatsukiTheme.TEXT);
        label.setTextSize(15);
        label.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        labelRow.addView(label, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        blurLabel = new TextView(activity);
        blurLabel.setTextColor(AkatsukiTheme.FOCUS);
        blurLabel.setTextSize(15);
        blurLabel.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        labelRow.addView(blurLabel);
        sliderBlock.addView(labelRow);

        blurSlider = new SeekBar(activity);
        blurSlider.setMax(AkatsukiTheme.MAX_BLUR);
        blurSlider.setProgress(settings.blur);
        blurSlider.setProgressTintList(
                ColorStateList.valueOf(AkatsukiTheme.ACCENT));
        blurSlider.setProgressBackgroundTintList(ColorStateList.valueOf(
                ThemesPreview.withAlpha(AkatsukiTheme.BORDER, 0x99)));
        if (shBmp != null) {
            Bitmap thumb = Bitmap.createScaledBitmap(shBmp, dp(30), dp(30), true);
            blurSlider.setThumb(new BitmapDrawable(
                    activity.getResources(), thumb));
            blurSlider.setThumbOffset(dp(15));
        } else {
            blurSlider.setThumbTintList(
                    ColorStateList.valueOf(AkatsukiTheme.FOCUS));
        }
        blurSlider.setPadding(dp(16), dp(10), dp(16), dp(6));
        blurSlider.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    @Override public void onProgressChanged(
                            SeekBar bar, int progress, boolean fromUser) {
                        if (!fromUser) return;
                        settings.blur = progress;
                        syncControls();
                        refresh();
                    }
                    @Override public void onStartTrackingTouch(SeekBar bar) {}
                    @Override public void onStopTrackingTouch(SeekBar bar) {
                        settings.save(activity);
                    }
                });
        sliderBlock.addView(blurSlider);

        LinearLayout ends = new LinearLayout(activity);
        ends.setOrientation(LinearLayout.HORIZONTAL);
        ends.addView(endLabel("0 · solid, no blur", Gravity.START));
        ends.addView(endLabel("max frost", Gravity.END));
        sliderBlock.addView(ends);
        c.addView(sliderBlock);
        return c;
    }

    private TextView endLabel(String s, int gravity) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setTextColor(AkatsukiTheme.SECONDARY);
        t.setTextSize(11);
        t.setGravity(gravity);
        t.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return t;
    }

    private Button segmentButton(String text, String mode) {
        Button b = new Button(activity);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        b.setLayoutParams(new LinearLayout.LayoutParams(
                0, dp(44), 1f));
        b.setOnClickListener(v -> {
            settings.mode = mode;
            settings.save(activity);
            syncControls();
            refresh();
        });
        return b;
    }

    private void styleSegment(Button b, boolean selected) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(20));
        g.setColor(selected ? AkatsukiTheme.ACCENT
                : android.graphics.Color.TRANSPARENT);
        b.setBackground(g);
        b.setTextColor(selected ? AkatsukiTheme.ON_ACCENT
                : AkatsukiTheme.SECONDARY);
    }

    /** Push settings into toggle, slider, label and preview. */
    private void syncControls() {
        boolean solidMode = AkatsukiTheme.MODE_SOLID.equals(settings.mode);
        if (blurModeBtn != null) styleSegment(blurModeBtn, !solidMode);
        if (solidModeBtn != null) styleSegment(solidModeBtn, solidMode);
        if (blurSlider != null && blurSlider.getProgress() != settings.blur)
            blurSlider.setProgress(settings.blur);
        if (sliderBlock != null) {
            sliderBlock.setAlpha(solidMode ? 0.4f : 1f);
            if (blurSlider != null) blurSlider.setEnabled(!solidMode);
        }
        if (blurLabel != null) {
            blurLabel.setText(solidMode ? "solid"
                    : settings.blur == 0 ? "0 · solid"
                    : settings.blur + "%");
        }
        if (preview != null) preview.update(settings.mode, settings.blur);
    }

    private View paletteCard() {
        LinearLayout c = card();
        c.addView(cardLabel("PALETTE"));
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        int[] colors = {AkatsukiTheme.BACKGROUND, AkatsukiTheme.SURFACE,
                AkatsukiTheme.ACCENT, AkatsukiTheme.FOCUS,
                AkatsukiTheme.BORDER, AkatsukiTheme.TEXT};
        String[] names = {"Night", "Glass", "Cloud", "Moon", "Maroon", "Cream"};
        for (int i = 0; i < colors.length; i++) {
            LinearLayout cell = new LinearLayout(activity);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            View swatch = new View(activity);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(colors[i]);
            g.setStroke(Math.max(1, dp(1)),
                    ThemesPreview.withAlpha(AkatsukiTheme.BORDER, 0xAA));
            swatch.setBackground(g);
            swatch.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38)));
            cell.addView(swatch);
            TextView n = new TextView(activity);
            n.setText(names[i]);
            n.setTextColor(AkatsukiTheme.SECONDARY);
            n.setTextSize(11);
            n.setGravity(Gravity.CENTER);
            n.setPadding(0, dp(6), 0, 0);
            cell.addView(n);
            row.addView(cell);
        }
        c.addView(row);
        return c;
    }

    private View actionCard() {
        LinearLayout c = card();
        applyBtn = new Button(activity);
        applyBtn.setAllCaps(false);
        applyBtn.setTextSize(16);
        applyBtn.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        applyBtn.setTextColor(AkatsukiTheme.ON_ACCENT);
        GradientDrawable g = new GradientDrawable();
        g.setColor(AkatsukiTheme.ACCENT);
        g.setCornerRadius(dp(22));
        applyBtn.setBackground(g);
        applyBtn.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54)));
        applyBtn.setOnClickListener(v -> {
            boolean ok = module.host().applyModuleTheme(activity,
                    AkatsukiTheme.spec(settings.mode, settings.blur));
            if (ok) {
                settings.markApplied();
                settings.save(activity);
            }
            Toast.makeText(activity, ok ? "Akatsuki theme applied"
                    : "Theme could not be applied", Toast.LENGTH_SHORT).show();
            refresh();
        });
        c.addView(applyBtn);

        removeBtn = new Button(activity);
        removeBtn.setText("Remove theme");
        removeBtn.setAllCaps(false);
        removeBtn.setTextSize(15);
        removeBtn.setTextColor(AkatsukiTheme.FOCUS);
        GradientDrawable ghost = new GradientDrawable();
        ghost.setColor(ThemesPreview.withAlpha(AkatsukiTheme.SURFACE, 0x99));
        ghost.setCornerRadius(dp(22));
        ghost.setStroke(Math.max(1, dp(1)),
                ThemesPreview.withAlpha(AkatsukiTheme.BORDER, 0xCC));
        removeBtn.setBackground(ghost);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        lp.topMargin = dp(12);
        removeBtn.setLayoutParams(lp);
        removeBtn.setOnClickListener(v -> {
            boolean ok = module.host().clearModuleTheme(activity);
            Toast.makeText(activity, ok ? "Previous theme restored"
                    : "No module theme to remove", Toast.LENGTH_SHORT).show();
            refresh();
        });
        c.addView(removeBtn);

        TextView note = new TextView(activity);
        note.setText("Solid mode — or blur at 0 — makes every surface "
                + "opaque with no frost. Deleting this module also "
                + "restores your previous theme. Artwork is "
                + "personal-use fan art inside this module only.");
        note.setTextColor(AkatsukiTheme.SECONDARY);
        note.setTextSize(12);
        note.setPadding(0, dp(14), 0, 0);
        c.addView(note);
        return c;
    }

    void refresh() {
        if (status == null) return;
        boolean active = AkatsukiTheme.THEME_ID.equals(
                module.host().activeModuleThemeId(activity));
        boolean dirty = active && settings.dirty();
        status.setText(!active ? "○ Not applied"
                : dirty ? "● Applied — glass changed, tap Update"
                : "● Applied — every screen wears Akatsuki");
        status.setTextColor(active ? AkatsukiTheme.FOCUS
                : AkatsukiTheme.SECONDARY);
        if (applyBtn != null) {
            applyBtn.setText(!active ? "Apply Akatsuki theme"
                    : dirty ? "Update theme" : "Applied ✓");
            boolean enabled = !active || dirty;
            applyBtn.setEnabled(enabled);
            applyBtn.setAlpha(enabled ? 1f : 0.55f);
        }
        if (removeBtn != null) {
            removeBtn.setEnabled(active);
            removeBtn.setAlpha(active ? 1f : 0.55f);
        }
    }

    private Bitmap assetBitmap(String name) {
        byte[] data = module.host().moduleAsset(name);
        return data == null ? null
                : BitmapFactory.decodeByteArray(data, 0, data.length);
    }
}
