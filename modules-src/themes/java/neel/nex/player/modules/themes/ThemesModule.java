package neel.nex.player.modules.themes;

import android.app.Activity;
import android.content.Intent;
import android.view.View;

import java.io.File;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NexModule;

/** Themes module entry: supplies theme specs + signed artwork to
 *  the host theme engine. Deleting the module restores the
 *  previous host theme (host delete path also guarantees it). */
public final class ThemesModule implements NexModule {
    private ModuleHost host;
    private ThemesScreen screen;

    @Override public void onLoad(ModuleHost host) { this.host = host; }
    ModuleHost host() { return host; }

    @Override public View createScreen(Activity activity) {
        screen = new ThemesScreen(this, activity);
        return screen.root();
    }

    @Override public void onScreenResume() { if (screen != null) screen.refresh(); }
    @Override public void onScreenPause() {}
    @Override public boolean onBackPressed() { return false; }
    @Override public void onActivityResult(int requestCode, int resultCode, Intent data) {}

    @Override public String itemMenuLabel() { return null; }
    @Override public void onItemMenu(Activity activity, File root,
            boolean isDirectory, String displayName, Runnable onDone) {
        if (onDone != null) onDone.run();
    }

    @Override public String removalPrompt(Activity activity) {
        if (AkatsukiTheme.THEME_ID.equals(host.activeModuleThemeId(activity)))
            return "Akatsuki theme is applied. Deleting Themes restores "
                    + "your previous theme first.";
        return "Delete the Themes module?";
    }

    @Override public int[] onRemove(Activity activity,
            ModuleHost.Progress progress, String[] errorOut) {
        host.clearModuleTheme(activity);
        return new int[]{1, 0};
    }

    @Override public void lock() {}
}
