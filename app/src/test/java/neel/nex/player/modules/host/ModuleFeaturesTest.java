package neel.nex.player.modules.host;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

/** Per-module feature switches (MODULES_PLAN 2.6): the host owns the
 *  state, defaults come from the manifest, delete wipes it. */
public class ModuleFeaturesTest {

    /** In-memory stand-in for the host's SharedPreferences. */
    private static final class MapStore implements ModuleFeatures.Store {
        final Map<String, String> map = new HashMap<>();
        @Override public String get(String key) { return map.get(key); }
        @Override public void put(String key, String value) { map.put(key, value); }
        @Override public void remove(String key) { map.remove(key); }
    }

    private static NxPackage.Manifest manifest(String id) {
        NxPackage.Manifest m = new NxPackage.Manifest();
        m.id = id;
        m.features.add(new NxPackage.Feature("brightness", "Brightness swipe", true));
        m.features.add(new NxPackage.Feature("volume", "Volume swipe", true));
        m.features.add(new NxPackage.Feature("lock", "Lock button", false));
        return m;
    }

    private final MapStore store = new MapStore();
    private final NxPackage.Manifest pc = manifest("neel.nex.playercontrols");

    @Test public void manifestDefaultAppliesWhenNothingStored() {
        assertTrue(ModuleFeatures.isEnabled(store, pc, "brightness"));
        assertFalse(ModuleFeatures.isEnabled(store, pc, "lock"));
    }

    @Test public void userChoiceOverridesDefault() {
        ModuleFeatures.setEnabled(store, pc, "brightness", false);
        ModuleFeatures.setEnabled(store, pc, "lock", true);
        assertFalse(ModuleFeatures.isEnabled(store, pc, "brightness"));
        assertTrue(ModuleFeatures.isEnabled(store, pc, "lock"));
        assertTrue(ModuleFeatures.isEnabled(store, pc, "volume"));
    }

    @Test public void undeclaredFeatureIsNeverEnabled() {
        assertFalse(ModuleFeatures.isEnabled(store, pc, "camera"));
    }

    @Test public void settingUndeclaredFeatureRefused() {
        try {
            ModuleFeatures.setEnabled(store, pc, "camera", true);
            fail("only manifest-declared features can be switched");
        } catch (IllegalArgumentException expected) {
            // refused
        }
    }

    @Test public void wipeRestoresDefaults() {
        ModuleFeatures.setEnabled(store, pc, "brightness", false);
        ModuleFeatures.wipe(store, pc.id);
        assertTrue(store.map.isEmpty());
        assertTrue(ModuleFeatures.isEnabled(store, pc, "brightness"));
    }

    @Test public void modulesDoNotShareState() {
        NxPackage.Manifest other = manifest("neel.nex.other");
        ModuleFeatures.setEnabled(store, pc, "volume", false);
        assertTrue(ModuleFeatures.isEnabled(store, other, "volume"));
    }

    @Test public void corruptStoredStateFallsBackToDefaults() {
        store.put(ModuleFeatures.key(pc.id), "brightness=;;=1;volume=maybe");
        assertTrue(ModuleFeatures.isEnabled(store, pc, "brightness"));
        assertTrue(ModuleFeatures.isEnabled(store, pc, "volume"));
        assertFalse(ModuleFeatures.isEnabled(store, pc, "lock"));
    }

    @Test public void storedStateSurvivesRoundTrip() {
        ModuleFeatures.setEnabled(store, pc, "volume", false);
        ModuleFeatures.setEnabled(store, pc, "lock", true);
        assertEquals(1, store.map.size());
        MapStore copy = new MapStore();
        copy.map.putAll(store.map);
        assertFalse(ModuleFeatures.isEnabled(copy, pc, "volume"));
        assertTrue(ModuleFeatures.isEnabled(copy, pc, "lock"));
    }
}
