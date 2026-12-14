package neel.nex.player.modules.nxtheme;

import android.app.Activity;
import android.content.Intent;
import android.view.View;

import java.io.File;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NexModule;

/** NexPlayer Theme entry: a neutral theme builder. Nothing is
 *  preloaded — the user picks their own wallpaper and icons,
 *  tunes colours and glass, previews live, and applies through
 *  the host's applyUserTheme. Deleting the module restores the
 *  previous theme and wipes the
 *  saved draft and picked images. */
public final class ThemeModule implements NexModule {
    private ModuleHost host;
    private ThemeScreen screen;

    @Override public void onLoad(ModuleHost host) { this.host = host; }
    ModuleHost host() { return host; }

    @Override public View createScreen(Activity activity) {
        screen = new ThemeScreen(this, activity);
        return screen.root();
    }

    @Override public void onScreenResume() {
        if (screen != null) screen.refreshStatus();
    }

    @Override public void onScreenPause() {
        if (screen != null) screen.saveDraft();
    }

    @Override public boolean onBackPressed() { return false; }

    @Override public void onActivityResult(int requestCode,
            int resultCode, Intent data) {
        if (screen != null)
            screen.onActivityResult(requestCode, resultCode, data);
    }

    @Override public String itemMenuLabel() { return null; }

    @Override public void onItemMenu(Activity activity, File root,
            boolean isDirectory, String displayName, Runnable onDone) {
        if (onDone != null) onDone.run();
    }

    @Override public String removalPrompt(Activity activity) {
        if (host != null && ThemeDraft.THEME_ID.equals(
                host.activeModuleThemeId(activity)))
            return "Your custom theme is applied. Deleting NexPlayer "
                    + "Theme restores your previous theme and the "
                    + "deletes your saved "
                    + "draft and picked images.";
        return "Delete NexPlayer Theme? Your saved draft and picked "
                + "images will be deleted.";
    }

    @Override public int[] onRemove(Activity activity,
            ModuleHost.Progress progress, String[] errorOut) {
        try {
            if (host != null) host.clearModuleTheme(activity);
        } catch (Throwable ignored) {
            // Host delete path also restores the previous theme.
        }
        ThemeDraft.wipe(activity);
        return new int[]{1, 0};
    }

    @Override public void lock() {}
}
