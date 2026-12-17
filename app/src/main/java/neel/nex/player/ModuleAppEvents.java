package neel.nex.player;

import android.app.Activity;
import android.content.Context;

import java.util.ArrayList;
import java.util.List;

import neel.nex.player.modules.host.ModuleHost;

/** 5.1: tells modules that implement ModuleHost.AppEvents that the
 *  app opened — every time Home or the launcher is created, only
 *  while Modules are on. Not once per process: a TV keeps NexPlayer's
 *  process for days, and a check that failed (no Wi-Fi yet) must
 *  retry on the next open. Modules dedupe themselves (the Updates
 *  module checks once a day with an in-flight guard). Each module is
 *  called in its own try/catch so one failing module never stops
 *  another. */
final class ModuleAppEvents {
    static final ModuleAppEvents DEFAULT = new ModuleAppEvents();

    /** True when it dispatched (Modules on). */
    boolean start(boolean modulesOn, List<?> modules, Context app) {
        if (!modulesOn || modules == null) return false;
        for (Object m : modules) {
            if (!(m instanceof ModuleHost.AppEvents)) continue;
            try {
                ((ModuleHost.AppEvents) m).onAppStart(app);
            } catch (Throwable t) {
                NexLog.survived("module onAppStart", t);
            }
        }
        return true;
    }

    static void appStarted(Activity a) {
        try {
            boolean on = new Prefs(a).modulesTabShown();
            if (!on) return;
            List<Object> mods = new ArrayList<>();
            for (ModuleLoader.Loaded l : ModuleLoader.installed(a)) mods.add(l.module);
            DEFAULT.start(true, mods, a.getApplicationContext());
        } catch (Throwable t) {
            NexLog.survived("module app start", t);
        }
    }
}
