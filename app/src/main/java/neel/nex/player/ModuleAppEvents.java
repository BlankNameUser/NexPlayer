package neel.nex.player;

import android.app.Activity;
import android.content.Context;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import neel.nex.player.modules.host.ModuleHost;

/** 5.1: tells modules that implement ModuleHost.AppEvents that the
 *  app opened — once per process, only while Modules are on (a start
 *  with Modules off does not use up the once). Each module is called
 *  in its own try/catch so one failing module never stops another. */
final class ModuleAppEvents {
    static final ModuleAppEvents DEFAULT = new ModuleAppEvents();
    private final AtomicBoolean started = new AtomicBoolean();

    /** True only on the call that dispatched. */
    boolean start(boolean modulesOn, List<?> modules, Context app) {
        if (!modulesOn || modules == null) return false;
        if (!started.compareAndSet(false, true)) return false;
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
