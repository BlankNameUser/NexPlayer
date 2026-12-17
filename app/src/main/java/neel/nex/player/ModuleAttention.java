package neel.nex.player;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Collection;

/** 5.1: a module can ask for the user's attention (e.g. an update is
 *  waiting). Stored per module id in host prefs; shown as a red dot
 *  on the Modules tab and on that module's card. Only modules that are
 *  installed AND loaded count, so a stale flag never shows a dot. */
final class ModuleAttention {
    private ModuleAttention() {}
    static final String PREFIX = "module_attention_";

    interface Store {
        boolean get(String id);
        void set(String id, boolean on);
    }

    static Store prefs(Context c) {
        final SharedPreferences sp = c.getApplicationContext()
                .getSharedPreferences("nexplayer", Context.MODE_PRIVATE);
        return new Store() {
            @Override public boolean get(String id) {
                try { return sp.getBoolean(PREFIX + id, false); }
                catch (ClassCastException e) { return false; }
            }
            @Override public void set(String id, boolean on) {
                if (on) sp.edit().putBoolean(PREFIX + id, true).apply();
                else sp.edit().remove(PREFIX + id).apply();
            }
        };
    }

    static boolean any(Store s, Collection<String> loadedIds) {
        if (s == null || loadedIds == null) return false;
        for (String id : loadedIds) if (id != null && s.get(id)) return true;
        return false;
    }

    static boolean anyLoaded(Context c) {
        try {
            java.util.List<String> ids = new java.util.ArrayList<>();
            for (ModuleLoader.Loaded l : ModuleLoader.installed(c)) ids.add(l.manifest.id);
            return any(prefs(c), ids);
        } catch (Throwable t) {
            return false;
        }
    }

    static void clear(Context c, String id) {
        if (c != null && id != null) prefs(c).set(id, false);
    }
}
