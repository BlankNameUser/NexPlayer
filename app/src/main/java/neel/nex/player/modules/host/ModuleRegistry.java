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
    }

    /** First installed module offering an item-menu entry, or null. */
    public static ModuleLoader.Loaded itemMenuModule(Context c) {
        for (ModuleLoader.Loaded l : ModuleLoader.installed(c))
            if (l.module.itemMenuLabel() != null) return l;
        return null;
    }

    public static void lockAll(Context c) {
        for (ModuleLoader.Loaded l : ModuleLoader.installed(c)) l.module.lock();
    }
}
