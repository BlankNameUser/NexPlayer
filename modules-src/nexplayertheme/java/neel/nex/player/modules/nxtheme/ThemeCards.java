package neel.nex.player.modules.nxtheme;

import android.graphics.Bitmap;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import neel.nex.player.modules.host.ModuleHost;

/** The builder's control cards: Wallpaper & glass, Colours and
 *  Icons. Each control writes the draft, auto-saves and refreshes
 *  the realtime preview; structural changes (image picked or
 *  cleared, preset tapped) rebuild the screen so thumbnails and
 *  rows always tell the truth. */
final class ThemeCards {
    private final ThemeScreen screen;
    private final ThemeUi ui;
    private final ThemeDraft draft;

    ThemeCards(ThemeScreen screen) {
        this.screen = screen;
        this.ui = screen.ui;
        this.draft = screen.draft;
    }

    // Icon-row geometry (1.0.2): thumb + full label on line one,
    // Pick/Clear stacked underneath. The old single line
    // (48dp thumb + label + two wide buttons in ~325dp of card)
    // truncated every label ("Header l...", "Nav · Ho...").
    static final int ICON_THUMB_DP = 44;
    static final int ICON_LABEL_PAD_DP = 12;

    /** Label width left in a stacked icon row for a card content
     *  width: buttons no longer compete with the label. Pure,
     *  guard-tested at phone widths. */
    static int iconLabelWidthDp(int cardContentDp) {
        return cardContentDp - ICON_THUMB_DP - ICON_LABEL_PAD_DP;
    }

    // ---- 2. Wallpaper & glass ----
    View wallpaperGlassCard() {
        LinearLayout c = ui.card();
        c.addView(ui.cardLabel("WALLPAPER & GLASS"));
        c.addView(wallpaperRow());

        LinearLayout btnRow = ui.row();
        btnRow.setPadding(0, ui.dp(12), 0, 0);
        Button pick = ui.smallButton("Pick wallpaper", true,
                v -> screen.pickSlot(ModuleHost.SLOT_WALLPAPER));
        ((LinearLayout.LayoutParams) pick.getLayoutParams()).leftMargin = 0;
        btnRow.addView(pick);
        Button remove = ui.smallButton("Remove", false,
                v -> screen.clearSlot(ModuleHost.SLOT_WALLPAPER));
        ui.setEnabled(remove,
                ThemeDraft.hasSlot(screen.activity, ModuleHost.SLOT_WALLPAPER));
        btnRow.addView(remove);
        c.addView(btnRow);

        c.addView(ui.divider());

        final Button[] modeBtns = new Button[2];
        modeBtns[0] = ui.segmentButton("Blur", v -> setMode(
                ModuleHost.ThemeSpec.MODE_BLUR, modeBtns));
        modeBtns[1] = ui.segmentButton("Solid", v -> setMode(
                ModuleHost.ThemeSpec.MODE_SOLID, modeBtns));
        c.addView(ui.segmented(modeBtns));
        styleMode(modeBtns);

        final LinearLayout blurBlock = new LinearLayout(screen.activity);
        blurBlock.setOrientation(LinearLayout.VERTICAL);
        TextView[] out = new TextView[1];
        blurBlock.addView(ui.sliderLabelRow("Blur intensity", out));
        final TextView blurValue = out[0];
        blurValue.setText(draft.blurIntensity + "%");
        SeekBar blurSlider = ui.slider(100, draft.blurIntensity,
                new SeekBar.OnSeekBarChangeListener() {
                    @Override public void onProgressChanged(SeekBar bar,
                            int progress, boolean fromUser) {
                        if (!fromUser) return;
                        draft.blurIntensity = progress;
                        blurValue.setText(progress + "%");
                        screen.refreshPreviewOnly();
                    }
                    @Override public void onStartTrackingTouch(SeekBar bar) {}
                    @Override public void onStopTrackingTouch(SeekBar bar) {
                        screen.onDraftChanged();
                    }
                });
        blurBlock.addView(blurSlider);
        blurBlock.addView(endsRow("sharp", "max frost"));

        TextView styleLabel = ui.text("Blur style", ui.pal.text, 15, true);
        styleLabel.setPadding(0, ui.dp(16), 0, ui.dp(8));
        blurBlock.addView(styleLabel);
        final Button[] styleBtns = new Button[3];
        String[] styles = {ModuleHost.ThemeSpec.BLUR_FROST,
                ModuleHost.ThemeSpec.BLUR_SOFT,
                ModuleHost.ThemeSpec.BLUR_DEEP};
        String[] styleNames = {"Frost", "Soft", "Deep"};
        for (int i = 0; i < 3; i++) {
            final String style = styles[i];
            styleBtns[i] = ui.segmentButton(styleNames[i], v -> {
                draft.blurStyle = style;
                styleBlurStyle(styleBtns);
                screen.onDraftChanged();
            });
        }
        blurBlock.addView(ui.segmented(styleBtns));
        styleBlurStyle(styleBtns);
        c.addView(blurBlock);
        applyBlurEnabled(blurBlock, blurSlider, styleBtns);
        blurBlock.setTag(new Object[]{blurSlider, styleBtns});
        screen.blurBlock = blurBlock;

        c.addView(ui.sliderLabelRow("Corner radius", out));
        final TextView cornerValue = out[0];
        cornerValue.setText(draft.cornerRadius + " dp");
        SeekBar cornerSlider = ui.slider(36, draft.cornerRadius,
                new SeekBar.OnSeekBarChangeListener() {
                    @Override public void onProgressChanged(SeekBar bar,
                            int progress, boolean fromUser) {
                        if (!fromUser) return;
                        draft.cornerRadius = progress;
                        cornerValue.setText(progress + " dp");
                        screen.refreshPreviewOnly();
                    }
                    @Override public void onStartTrackingTouch(SeekBar bar) {}
                    @Override public void onStopTrackingTouch(SeekBar bar) {
                        screen.onDraftChanged();
                    }
                });
        c.addView(cornerSlider);
        return c;
    }

    private View wallpaperRow() {
        LinearLayout row = ui.row();
        Bitmap bmp = screen.slotBitmap(ModuleHost.SLOT_WALLPAPER);
        if (bmp != null) {
            ImageView thumb = new ImageView(screen.activity);
            thumb.setImageBitmap(bmp);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setBackground(ui.rounded(draft.surface, 12,
                    ThemeDraft.withAlpha(ui.pal.border, 0xAA)));
            thumb.setClipToOutline(true);
            row.addView(thumb,
                    new LinearLayout.LayoutParams(ui.dp(84), ui.dp(50)));
        } else {
            TextView placeholder = ui.text("No wallpaper",
                    ui.pal.secondary, 12, true);
            placeholder.setGravity(Gravity.CENTER);
            placeholder.setBackground(ui.rounded(
                    ThemeDraft.withAlpha(ui.pal.accentSoft, 0x99), 12,
                    ThemeDraft.withAlpha(ui.pal.border, 0xAA)));
            row.addView(placeholder,
                    new LinearLayout.LayoutParams(ui.dp(84), ui.dp(50)));
        }
        LinearLayout texts = new LinearLayout(screen.activity);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(ui.dp(14), 0, 0, 0);
        texts.addView(ui.text("Wallpaper", ui.pal.text, 15, true));
        texts.addView(ui.text(bmp != null
                        ? "Your image, behind the glass"
                        : "Pick your own image (max 8 MiB)",
                ui.pal.secondary, 12, false));
        row.addView(texts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    private void setMode(String mode, Button[] modeBtns) {
        draft.mode = mode;
        styleMode(modeBtns);
        if (screen.blurBlock != null) {
            Object[] tag = (Object[]) screen.blurBlock.getTag();
            applyBlurEnabled(screen.blurBlock, (SeekBar) tag[0],
                    (Button[]) tag[1]);
        }
        screen.onDraftChanged();
    }

    private void styleMode(Button[] modeBtns) {
        ui.styleSegment(modeBtns[0], !draft.solid());
        ui.styleSegment(modeBtns[1], draft.solid());
    }

    private void styleBlurStyle(Button[] styleBtns) {
        String[] styles = {ModuleHost.ThemeSpec.BLUR_FROST,
                ModuleHost.ThemeSpec.BLUR_SOFT,
                ModuleHost.ThemeSpec.BLUR_DEEP};
        for (int i = 0; i < 3; i++)
            ui.styleSegment(styleBtns[i], styles[i].equals(draft.blurStyle));
    }

    private void applyBlurEnabled(LinearLayout block, SeekBar slider,
                                  Button[] styleBtns) {
        boolean enabled = !draft.solid();
        block.setAlpha(enabled ? 1f : 0.4f);
        slider.setEnabled(enabled);
        for (Button b : styleBtns) b.setEnabled(enabled);
    }

    private View endsRow(String left, String right) {
        LinearLayout row = ui.row();
        TextView l = ui.text(left, ui.pal.secondary, 11, false);
        row.addView(l, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView r = ui.text(right, ui.pal.secondary, 11, false);
        r.setGravity(Gravity.END);
        row.addView(r, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    // ---- 3. Colours ----
    View coloursCard() {
        LinearLayout c = ui.card();
        c.addView(ui.cardLabel("COLOURS"));
        c.addView(presetRow());
        c.addView(ui.divider());
        for (int i = 0; i < ThemeDraft.ROLE_KEYS.length; i++) {
            c.addView(roleRow(ThemeDraft.ROLE_KEYS[i],
                    ThemeDraft.ROLE_LABELS[i]));
            if (i < ThemeDraft.ROLE_KEYS.length - 1)
                c.addView(thinDivider());
        }
        c.addView(ui.note("Tap a colour to edit it. The host keeps "
                + "text readable with a contrast guard when applied."));
        return c;
    }

    private View presetRow() {
        HorizontalScrollView scroll = new HorizontalScrollView(screen.activity);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = ui.row();
        for (ThemeDraft.Preset preset : ThemeDraft.PRESETS) {
            LinearLayout chip = ui.row();
            chip.setPadding(ui.dp(12), ui.dp(9), ui.dp(14), ui.dp(9));
            chip.setBackground(ui.rounded(preset.roles[1], 18,
                    ThemeDraft.withAlpha(preset.roles[6], 0xCC)));
            chip.addView(ui.swatch(preset.roles[4], 18));
            TextView name = ui.text("  " + preset.name, preset.roles[2],
                    13, true);
            chip.addView(name);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = ui.dp(10);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                draft.applyPreset(preset);
                screen.onDraftChanged();
                screen.rebuild();
            });
            row.addView(chip);
        }
        scroll.addView(row);
        return scroll;
    }

    private View roleRow(final String key, final String label) {
        LinearLayout row = ui.row();
        row.setPadding(0, ui.dp(7), 0, ui.dp(7));
        final View[] swatchHolder = new View[1];
        swatchHolder[0] = ui.swatch(displayColor(key), 34);
        row.addView(swatchHolder[0]);
        TextView name = ui.text("   " + label, ui.pal.text, 15, false);
        row.addView(name, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView hex = ui.text(hexLabel(key), ui.pal.secondary,
                13, false);
        row.addView(hex);
        row.addView(ui.text("  ›", ui.pal.secondary, 16, false));
        row.setOnClickListener(v -> screen.openColorPicker(key, label,
                () -> {
                    // Refresh this row's swatch + hex in place.
                    View fresh = ui.swatch(displayColor(key), 34);
                    int index = row.indexOfChild(swatchHolder[0]);
                    row.removeView(swatchHolder[0]);
                    row.addView(fresh, index);
                    swatchHolder[0] = fresh;
                    hex.setText(hexLabel(key));
                }));
        return row;
    }

    private int displayColor(String key) {
        int color = draft.roleColor(key);
        return color == 0 ? draft.surface : color;
    }

    private String hexLabel(String key) {
        int color = draft.roleColor(key);
        return color == 0 ? "Auto" : ThemeDraft.hex(color);
    }

    private View thinDivider() {
        View v = new View(screen.activity);
        v.setBackgroundColor(ThemeDraft.withAlpha(ui.pal.border, 0x44));
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ui.dp(1))));
        return v;
    }

    // ---- 4. Icons ----
    View iconsCard() {
        LinearLayout c = ui.card();
        c.addView(ui.cardLabel("ICONS"));
        c.addView(iconRow(ModuleHost.SLOT_HEADER, "Header logo"));
        c.addView(thinDivider());
        c.addView(iconRow(ModuleHost.SLOT_REFRESH, "Refresh"));
        c.addView(refreshInvertRow());
        c.addView(thinDivider());
        c.addView(iconRow(ModuleHost.SLOT_NAV_HOME, "Nav · Home"));
        c.addView(thinDivider());
        c.addView(iconRow(ModuleHost.SLOT_NAV_VIDEOS, "Nav · Videos"));
        c.addView(thinDivider());
        c.addView(iconRow(ModuleHost.SLOT_NAV_NETWORK, "Nav · Network"));
        c.addView(thinDivider());
        c.addView(iconRow(ModuleHost.SLOT_NAV_MODULES, "Nav · Modules"));
        c.addView(thinDivider());
        c.addView(iconRow(ModuleHost.SLOT_NAV_SETTINGS, "Nav · Settings"));
        c.addView(ui.note("Your images only (max 2 MiB each). "
                + "Clear a slot to keep the player's own icon."));
        return c;
    }

    private View iconRow(final String slot, String label) {
        LinearLayout col = new LinearLayout(screen.activity);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, ui.dp(8), 0, ui.dp(8));
        Bitmap bmp = screen.slotBitmap(slot);

        LinearLayout head = ui.row();
        if (bmp != null) {
            ImageView thumb = new ImageView(screen.activity);
            thumb.setImageBitmap(bmp);
            thumb.setScaleType(ImageView.ScaleType.FIT_CENTER);
            thumb.setBackground(ui.rounded(
                    ThemeDraft.withAlpha(ui.pal.accentSoft, 0x99), 12,
                    ThemeDraft.withAlpha(ui.pal.border, 0xAA)));
            thumb.setPadding(ui.dp(5), ui.dp(5), ui.dp(5), ui.dp(5));
            head.addView(thumb, new LinearLayout.LayoutParams(
                    ui.dp(ICON_THUMB_DP), ui.dp(ICON_THUMB_DP)));
        } else {
            TextView placeholder = ui.text("Default", ui.pal.secondary,
                    11, true);
            placeholder.setGravity(Gravity.CENTER);
            placeholder.setBackground(ui.rounded(
                    ThemeDraft.withAlpha(ui.pal.accentSoft, 0x66), 12,
                    ThemeDraft.withAlpha(ui.pal.border, 0x88)));
            head.addView(placeholder, new LinearLayout.LayoutParams(
                    ui.dp(ICON_THUMB_DP), ui.dp(ICON_THUMB_DP)));
        }
        LinearLayout texts = new LinearLayout(screen.activity);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(ui.dp(ICON_LABEL_PAD_DP), 0, 0, 0);
        // Full label, never ellipsised: the stacked layout gives
        // it the whole card width minus the thumb.
        texts.addView(ui.text(label, ui.pal.text, 15, false));
        texts.addView(ui.text(bmp != null ? "Your image"
                        : "Player's own icon",
                ui.pal.secondary, 12, false));
        head.addView(texts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(head);

        LinearLayout btnRow = ui.row();
        btnRow.setPadding(ui.dp(ICON_THUMB_DP + ICON_LABEL_PAD_DP),
                ui.dp(8), 0, 0);
        Button pick = ui.smallButton("Pick", false,
                v -> screen.pickSlot(slot));
        LinearLayout.LayoutParams pickLp = new LinearLayout.LayoutParams(
                0, ui.dp(38), 1f);
        pickLp.leftMargin = 0;
        pick.setLayoutParams(pickLp);
        btnRow.addView(pick);
        Button clear = ui.smallButton("Clear", false,
                v -> screen.clearSlot(slot));
        clear.setLayoutParams(new LinearLayout.LayoutParams(
                0, ui.dp(38), 1f));
        ui.setEnabled(clear, bmp != null);
        btnRow.addView(clear);
        col.addView(btnRow);
        return col;
    }

    private View refreshInvertRow() {
        LinearLayout row = ui.row();
        row.setPadding(ui.dp(ICON_THUMB_DP + ICON_LABEL_PAD_DP),
                ui.dp(2), 0, ui.dp(8));
        TextView label = ui.text("Invert refresh colours",
                ui.pal.secondary, 13, false);
        row.addView(label, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch toggle = new Switch(screen.activity);
        toggle.setChecked(draft.refreshInvert);
        toggle.setOnCheckedChangeListener((button, checked) -> {
            draft.refreshInvert = checked;
            screen.onDraftChanged();
        });
        row.addView(toggle);
        return row;
    }

}
