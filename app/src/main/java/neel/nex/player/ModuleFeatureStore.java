package neel.nex.player;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashMap;
import java.util.Map;

import neel.nex.player.modules.host.ModuleFeatures;
import neel.nex.player.modules.host.ModuleHost;

/** 5.1: host side of per-module feature switches. State lives in its
 *  own private prefs file ("module_features"), one value per module,
 *  parsed by {@link ModuleFeatures}; deleting a module wipes it. A
 *  module may register one listener to hear about switch changes. */
public final class ModuleFeatureStore {
    private static final String PREFS = "module_features";
    private static final Map<String, ModuleHost.FeatureEvents> LISTENERS = new HashMap<>();

    private ModuleFeatureStore() {}

    private static ModuleFeatures.Store store(Context c) {
        final SharedPreferences sp = c.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return new ModuleFeatures.Store() {
            @Override public String get(String key) { return sp.getString(key, null); }
            @Override public void put(String key, String value) { sp.edit().putString(key, value).apply(); }
            @Override public void remove(String key) { sp.edit().remove(key).apply(); }
        };
    }

    /** False for an unknown module or a feature its manifest doesn't declare. */
    public static boolean enabled(Context c, String moduleId, String featureId) {
        ModuleLoader.Loaded l = ModuleLoader.byId(c, moduleId);
        return l != null && ModuleFeatures.isEnabled(store(c), l.manifest, featureId);
    }

    /** Called by the Features switches; tells the module afterwards. */
    public static void set(Context c, ModuleLoader.Loaded l, String featureId, boolean on) {
        ModuleFeatures.setEnabled(store(c), l.manifest, featureId, on);
        ModuleHost.FeatureEvents ev;
        synchronized (LISTENERS) { ev = LISTENERS.get(l.manifest.id); }
        if (ev == null) return;
        try { ev.onFeatureToggled(featureId, on); }
        catch (Throwable t) {
            android.util.Log.w("NexModules", "feature listener failed in " + l.manifest.id, t);
        }
    }

    static void register(String moduleId, ModuleHost.FeatureEvents events) {
        synchronized (LISTENERS) {
            if (events == null) LISTENERS.remove(moduleId);
            else LISTENERS.put(moduleId, events);
        }
    }

    static void wipe(Context c, String moduleId) {
        register(moduleId, null);
        ModuleFeatures.wipe(store(c), moduleId);
    }
}
