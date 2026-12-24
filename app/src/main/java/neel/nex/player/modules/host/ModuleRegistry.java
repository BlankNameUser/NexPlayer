package neel.nex.player.modules.host;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;

import java.util.List;

import neel.nex.player.ModuleLoader;
import neel.nex.player.ModuleScreenActivity;

/** Host slot hooks into installed .nx modules. Main player code
 *  (Modules screen, item menu, Settings) calls only this registry
 *  — never module internals. With no module installed every hook
 *  is inert and the player is exactly the plain player. */
public final class ModuleRegistry {
    private ModuleRegistry() {}

    public static List<ModuleLoader.Loaded> installed(Context c) {
        return ModuleLoader.installed(c);
    }

    /** Modules toggle may only turn off at zero installed. */
    public static int installedCount(Context c) {
        return ModuleLoader.installedCount(c);
    }

    public static void open(Activity activity, String moduleId) {
        Intent i = new Intent(activity, ModuleScreenActivity.class);
        i.putExtra(ModuleScreenActivity.EXTRA_MODULE_ID, moduleId);
        activity.startActivity(i);
        // No window transition into a module page (5.4 ghost
        // fix): the theme's slide/fade drew the Modules screen
        // under the fading-in module UI (old + new overlap)
        // while the bottom bar also slid away. Single tree,
        // like tab switches — the bar slide is the only motion.
        activity.overridePendingTransition(0, 0);
    }

    /** 5.2: every installed module offering a (legacy) item-menu
     *  entry, install order. 5.1 showed only the first. */
    public static java.util.List<ModuleLoader.Loaded> itemMenuModules(Context c) {
        return neel.nex.player.ItemActionSlots.withMenuLabel(
                ModuleLoader.installed(c), l -> l.module.itemMenuLabel());
    }

    public static void lockAll(Context c) {
        for (ModuleLoader.Loaded l : ModuleLoader.installed(c)) l.module.lock();
    }
}
