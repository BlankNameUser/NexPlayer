package neel.nex.player.modules.nxtheme;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

import neel.nex.player.modules.host.ModuleHost;

/** NexPlayer Theme builder screen: realtime preview, wallpaper
 *  & glass, colours, icons and actions, in frosted cards wearing
 *  the host palette. The draft auto-saves on every change; Apply
 *  hands palette + the user's own image bytes to the host, which
 *  validates and applies app-wide. Nothing here is preloaded. */
final class ThemeScreen {
    private static final int REQ_BASE = 7100;

    final Activity activity;
    final ThemeUi ui;
    final ThemeDraft draft;
    /** Blur controls block, so the mode toggle can dim it. */
    LinearLayout blurBlock;

    private final ThemeModule module;
    private ScrollView scroll;
    private LinearLayout column;
    private LinearLayout previewHolder;
    private TextView status;
    private Button applyBtn, removeBtn, loadPresetBtn;
    private final Map<String, Bitmap> bitmapCache = new HashMap<>();

    ThemeScreen(ThemeModule module, Activity activity) {
        this.module = module;
        this.activity = activity;
        ModuleHost.Palette pal = null;
        try {
            pal = module.host().palette(activity);
        } catch (Throwable ignored) {}
        if (pal == null)
            pal = new ModuleHost.Palette(0xFF16181D, 0xFF23262D,
                    0xFFF2F3F5, 0xFFA8ADB8, 0xFF7C8DA6, 0xFF9DB2CC,
                    0xFF3A3F49, 0xFF2A3038, 0xFFFFFFFF);
        this.ui = new ThemeUi(activity, pal);
        this.draft = ThemeDraft.load(activity);
    }

    View root() {
        FrameLayout frame = new FrameLayout(activity);
        frame.setBackgroundColor(ui.pal.background);
        scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(ui.dp(20), ui.dp(28), ui.dp(20), ui.dp(48));
        scroll.addView(column, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        frame.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        buildContent();
        return frame;
    }

    private void buildContent() {
        column.removeAllViews();
        ThemeCards cards = new ThemeCards(this);

        TextView title = ui.text("NexPlayer Theme", ui.pal.text, 30, true);
        column.addView(title);
        TextView subtitle = ui.text("Build your own theme — your "
                + "wallpaper, your icons, your colours. Nothing is "
                + "preloaded; the preview follows every change.",
                ui.pal.secondary, 14, false);
        subtitle.setPadding(0, ui.dp(6), 0, ui.dp(18));
        column.addView(subtitle);

        column.addView(previewCard());
        column.addView(cards.wallpaperGlassCard());
        column.addView(cards.coloursCard());
        column.addView(cards.iconsCard());
        column.addView(actionsCard());
        refreshStatus();
    }

    /** Structural rebuild (image/preset/reset), keeping scroll. */
    void rebuild() {
        final int y = scroll != null ? scroll.getScrollY() : 0;
        bitmapCache.clear();
        buildContent();
        if (scroll != null) scroll.post(() -> scroll.scrollTo(0, y));
    }

    private View previewCard() {
        LinearLayout c = ui.card();
        c.addView(ui.cardLabel("PREVIEW"));
        previewHolder = new LinearLayout(activity);
        previewHolder.setOrientation(LinearLayout.VERTICAL);
        c.addView(previewHolder);
        refreshPreviewOnly();
        status = ui.text("", ui.pal.secondary, 13, true);
        status.setPadding(0, ui.dp(12), 0, 0);
        c.addView(status);
        return c;
    }

    void refreshPreviewOnly() {
        if (previewHolder == null) return;
        Map<String, Bitmap> images = new HashMap<>();
        for (String slot : ThemeDraft.SLOTS) {
            Bitmap bmp = slotBitmap(slot);
            if (bmp != null) images.put(slot, bmp);
        }
        previewHolder.removeAllViews();
        previewHolder.addView(
                new ThemePreview(activity, draft, images).root());
    }

    /** Draft changed: auto-save, preview, status. */
    void onDraftChanged() {
        draft.save(activity);
        refreshPreviewOnly();
        refreshStatus();
    }

    void saveDraft() {
        draft.save(activity);
    }

    void refreshStatus() {
        if (status == null) return;
        boolean active = false;
        try {
            active = ThemeDraft.THEME_ID.equals(
                    module.host().activeModuleThemeId(activity));
        } catch (Throwable ignored) {}
        boolean dirty = draft.dirty(activity);
        if (!active) {
            status.setText("○ Not applied"
                    + (dirty ? " — draft saved on this device" : ""));
            status.setTextColor(ui.pal.secondary);
        } else if (dirty) {
            status.setText("● Applied — draft changed, tap Update theme");
            status.setTextColor(ui.pal.focus);
        } else {
            status.setText("● Applied — every screen wears your theme");
            status.setTextColor(ui.pal.focus);
        }
        if (applyBtn != null) {
            applyBtn.setText(!active ? "Apply theme"
                    : dirty ? "Update theme" : "Applied ✓");
            ui.setEnabled(applyBtn, !active || dirty);
        }
        if (removeBtn != null) ui.setEnabled(removeBtn, active);
        if (loadPresetBtn != null)
            ui.setEnabled(loadPresetBtn, draft.hasPreset(activity));
    }

    // ---- actions ----
    private View actionsCard() {
        LinearLayout c = ui.card();
        c.addView(ui.cardLabel("ACTIONS"));
        applyBtn = ui.primaryButton("Apply theme", v -> applyTheme());
        c.addView(applyBtn);
        removeBtn = ui.ghostButton("Remove theme", v -> removeTheme());
        c.addView(removeBtn);

        LinearLayout presetRow = ui.row();
        Button savePreset = ui.smallButton("Save preset", false,
                v -> savePreset());
        ((LinearLayout.LayoutParams) savePreset.getLayoutParams())
                .leftMargin = 0;
        ((LinearLayout.LayoutParams) savePreset.getLayoutParams())
                .topMargin = ui.dp(12);
        presetRow.addView(savePreset, new LinearLayout.LayoutParams(
                0, ui.dp(46), 1f));
        loadPresetBtn = ui.smallButton("Load preset", false,
                v -> loadPreset());
        ((LinearLayout.LayoutParams) loadPresetBtn.getLayoutParams())
                .topMargin = ui.dp(12);
        presetRow.addView(loadPresetBtn, new LinearLayout.LayoutParams(
                0, ui.dp(46), 1f));
        c.addView(presetRow);

        Button reset = ui.ghostButton("Reset draft", v -> confirmReset());
        c.addView(reset);
        c.addView(ui.note("The draft auto-saves as you edit. Save "
                + "preset keeps a separate snapshot you can load "
                + "back. Removing the theme restores your previous "
                + "theme."));
        return c;
    }

    private void applyTheme() {
        Map<String, byte[]> assets = new HashMap<>();
        for (String slot : ThemeDraft.SLOTS) {
            byte[] data = ThemeDraft.readSlot(activity, slot);
            if (data == null) continue;
            // Repair drafts saved before normalization existed:
            // downscale/re-encode instead of refusing at Apply.
            byte[] norm = ThemeImageNorm.normalize(slot, data);
            if (norm == null) {
                toast(ThemeImageNorm.slotLabel(slot)
                        + " is not a readable image — pick it again");
                return;
            }
            if (norm != data) ThemeDraft.writeSlot(activity, slot, norm);
            assets.put(slot, norm);
        }
        draft.launcherAlias = ModuleHost.ThemeSpec.LAUNCHER_DEFAULT;
        ModuleHost.ThemeSpec spec = new ModuleHost.ThemeSpec.Builder(
                ThemeDraft.THEME_ID, ThemeDraft.THEME_NAME, draft.palette())
                .wallpaper(assets.containsKey(ModuleHost.SLOT_WALLPAPER)
                        ? "user" : "")
                .accent("")
                .cornerRadiusDp(draft.cornerRadius)
                .mode(draft.mode)
                .blurIntensity(draft.blurIntensity)
                .blurStyle(draft.blurStyle)
                .headerIcon(assets.containsKey(ModuleHost.SLOT_HEADER)
                        ? "user" : "")
                .refreshIcon(assets.containsKey(ModuleHost.SLOT_REFRESH)
                        ? "user" : "")
                .navHomeIcon(assets.containsKey(ModuleHost.SLOT_NAV_HOME)
                        ? "user" : "")
                .navVideosIcon(assets.containsKey(
                        ModuleHost.SLOT_NAV_VIDEOS) ? "user" : "")
                .navNetworkIcon(assets.containsKey(
                        ModuleHost.SLOT_NAV_NETWORK) ? "user" : "")
                .navModulesIcon(assets.containsKey(
                        ModuleHost.SLOT_NAV_MODULES) ? "user" : "")
                .navSettingsIcon(assets.containsKey(
                        ModuleHost.SLOT_NAV_SETTINGS) ? "user" : "")
                .refreshInvert(draft.refreshInvert)
                .navColor(draft.navColor)
                .launcherAlias(draft.launcherAlias)
                .build();
        String error;
        try {
            error = module.host().applyUserThemeDetailed(
                    activity, spec, assets);
        } catch (Throwable t) {
            toast("This player version cannot apply user themes yet");
            return;
        }
        if (error == null) {
            draft.markApplied(activity);
            toast("Your theme is applied");
        } else {
            Toast.makeText(activity, error, Toast.LENGTH_LONG).show();
        }
        refreshStatus();
    }

    private void removeTheme() {
        boolean ok = false;
        try {
            ok = module.host().clearModuleTheme(activity);
        } catch (Throwable ignored) {}
        toast(ok ? "Previous theme restored"
                : "No custom theme to remove");
        refreshStatus();
    }

    private void savePreset() {
        boolean ok = draft.savePreset(activity);
        toast(ok ? "Preset saved" : "Preset could not be saved");
        refreshStatus();
    }

    private void loadPreset() {
        if (draft.loadPreset(activity)) {
            toast("Preset loaded into the draft");
            rebuild();
        } else {
            toast("No saved preset yet");
        }
    }

    private void confirmReset() {
        new AlertDialog.Builder(activity)
                .setTitle("Reset draft?")
                .setMessage("Colours and glass return to the neutral "
                        + "defaults and picked images are removed "
                        + "from the draft. Your saved preset and any "
                        + "applied theme stay untouched.")
                .setPositiveButton("Reset", (d, w) -> {
                    draft.resetToDefaults();
                    for (String slot : ThemeDraft.SLOTS)
                        ThemeDraft.clearSlot(activity, slot);
                    draft.save(activity);
                    toast("Draft reset");
                    rebuild();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ---- colour picking ----
    void openColorPicker(final String key, String label,
                         final Runnable rowRefresh) {
        final int original = draft.roleColor(key);
        final int[] originalDerived = {draft.accentSoft, draft.onAccent};
        ColorPicker.show(activity, ui, label, original,
                "nav".equals(key), new ColorPicker.Listener() {
                    @Override public void onLive(int argb) {
                        draft.setRoleColor(key, argb);
                        refreshPreviewOnly();
                        if (rowRefresh != null) rowRefresh.run();
                    }
                    @Override public void onDone(boolean accepted) {
                        if (!accepted) {
                            draft.setRoleColor(key, original);
                            draft.accentSoft = originalDerived[0];
                            draft.onAccent = originalDerived[1];
                            refreshPreviewOnly();
                            if (rowRefresh != null) rowRefresh.run();
                        } else {
                            onDraftChanged();
                            if (rowRefresh != null) rowRefresh.run();
                        }
                    }
                });
    }

    // ---- image picking ----
    void pickSlot(String slot) {
        int index = slotIndex(slot);
        if (index < 0) return;
        try {
            module.host().pickImage(activity, REQ_BASE + index);
        } catch (Throwable t) {
            toast("This player version cannot pick images yet");
        }
    }

    void clearSlot(String slot) {
        ThemeDraft.clearSlot(activity, slot);
        bitmapCache.remove(slot);
        draft.save(activity);
        rebuild();
    }

    void onActivityResult(int requestCode, int resultCode, Intent data) {
        int index = requestCode - REQ_BASE;
        if (index < 0 || index >= ThemeDraft.SLOTS.length) return;
        if (resultCode != Activity.RESULT_OK || data == null
                || data.getData() == null) return;
        String slot = ThemeDraft.SLOTS[index];
        Uri uri = data.getData();
        boolean wallpaper = ModuleHost.SLOT_WALLPAPER.equals(slot);
        // Read generously, then downscale — a big photo/icon is
        // resized to fit, never refused for size alone.
        long cap = 32L * 1024 * 1024;
        byte[] bytes;
        try {
            bytes = readCapped(uri, cap);
        } catch (Exception e) {
            toast("That image could not be read");
            return;
        }
        if (bytes == null) {
            toast(ThemeImageNorm.slotLabel(slot)
                    + " is too large to read — pick a smaller file");
            return;
        }
        bytes = ThemeImageNorm.normalize(slot, bytes);
        if (bytes == null) {
            toast(ThemeImageNorm.slotLabel(slot)
                    + " is not a readable image — pick a PNG, "
                    + "JPEG, WebP or GIF");
            return;
        }
        if (!ThemeDraft.writeSlot(activity, slot, bytes)) {
            toast("Image could not be saved");
            return;
        }
        bitmapCache.remove(slot);
        draft.save(activity);
        toast(wallpaper ? "Wallpaper set" : "Icon set");
        rebuild();
    }

    /** Read at most cap+1 bytes; null when over the cap. */
    private byte[] readCapped(Uri uri, long cap) throws Exception {
        try (InputStream in = activity.getContentResolver()
                .openInputStream(uri)) {
            if (in == null) throw new IllegalStateException("no stream");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            long total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > cap) return null;
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    private int slotIndex(String slot) {
        for (int i = 0; i < ThemeDraft.SLOTS.length; i++)
            if (ThemeDraft.SLOTS[i].equals(slot)) return i;
        return -1;
    }

    /** Sampled decode for thumbnails/preview; bytes stay as-is. */
    Bitmap slotBitmap(String slot) {
        if (bitmapCache.containsKey(slot)) return bitmapCache.get(slot);
        Bitmap bmp = null;
        byte[] data = ThemeDraft.readSlot(activity, slot);
        if (data != null) {
            int maxDim = ModuleHost.SLOT_WALLPAPER.equals(slot) ? 1024 : 256;
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            int sample = 1;
            while (bounds.outWidth / (sample * 2) >= maxDim
                    || bounds.outHeight / (sample * 2) >= maxDim)
                sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            bmp = BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        }
        bitmapCache.put(slot, bmp);
        return bmp;
    }

    void toast(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
    }
}
