package neel.nex.player.modules.host;

import java.util.LinkedHashMap;
import java.util.Map;

/** Per-module feature switches (contract v1 addition, 5.1). The host
 *  owns the on/off state so a module can't ignore the user's choice
 *  for host slots; defaults come from the manifest "features" list.
 *  Pure Java: the host passes its SharedPreferences in as a Store.
 *
 *  Stored as one value per module, "id=1;id=0", so deleting the
 *  module wipes it with a single remove. Anything unreadable falls
 *  back to the manifest default. */
public final class ModuleFeatures {

    /** Key-value storage the host provides. */
    public interface Store {
        String get(String key);
        void put(String key, String value);
        void remove(String key);
    }

    private ModuleFeatures() {}

    public static String key(String moduleId) {
        return "module_features_" + moduleId;
    }

    public static boolean isEnabled(Store s, NxPackage.Manifest m, String featureId) {
        NxPackage.Feature f = declared(m, featureId);
        if (f == null) return false;
        Boolean stored = read(s, m.id).get(featureId);
        return stored != null ? stored : f.enabledByDefault;
    }

    public static void setEnabled(Store s, NxPackage.Manifest m, String featureId, boolean on) {
        if (declared(m, featureId) == null)
            throw new IllegalArgumentException("Feature not declared by " + m.id + ": " + featureId);
        Map<String, Boolean> state = read(s, m.id);
        state.put(featureId, on);
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Boolean> e : state.entrySet()) {
            if (declared(m, e.getKey()) == null) continue; // drop stale ids
            if (sb.length() > 0) sb.append(';');
            sb.append(e.getKey()).append('=').append(e.getValue() ? '1' : '0');
        }
        s.put(key(m.id), sb.toString());
    }

    public static void wipe(Store s, String moduleId) {
        s.remove(key(moduleId));
    }

    private static NxPackage.Feature declared(NxPackage.Manifest m, String featureId) {
        for (NxPackage.Feature f : m.features)
            if (f.id.equals(featureId)) return f;
        return null;
    }

    private static Map<String, Boolean> read(Store s, String moduleId) {
        Map<String, Boolean> out = new LinkedHashMap<>();
        String raw = s.get(key(moduleId));
        if (raw == null) return out;
        for (String part : raw.split(";")) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            String v = part.substring(eq + 1);
            if (v.equals("1")) out.put(part.substring(0, eq), true);
            else if (v.equals("0")) out.put(part.substring(0, eq), false);
        }
        return out;
    }
}
