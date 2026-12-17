package neel.nex.player;

import static org.junit.Assert.*;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import org.junit.Test;

public class ModuleAttentionTest {
    static final class MapStore implements ModuleAttention.Store {
        final Map<String, Boolean> m = new HashMap<>();
        @Override public boolean get(String id) { Boolean b = m.get(id); return b != null && b; }
        @Override public void set(String id, boolean on) { m.put(id, on); }
    }

    @Test public void setThenAny() {
        MapStore s = new MapStore();
        s.set("a", true);
        assertTrue(ModuleAttention.any(s, Arrays.asList("a", "b")));
    }

    @Test public void clearedIsOff() {
        MapStore s = new MapStore();
        s.set("a", true);
        s.set("a", false);
        assertFalse(ModuleAttention.any(s, Arrays.asList("a")));
    }

    @Test public void unloadedModuleNotCounted() {
        MapStore s = new MapStore();
        s.set("gone", true);
        assertFalse(ModuleAttention.any(s, Arrays.asList("a")));
    }

    @Test public void emptyIdsFalse() {
        MapStore s = new MapStore();
        s.set("a", true);
        assertFalse(ModuleAttention.any(s, Collections.<String>emptyList()));
        assertFalse(ModuleAttention.any(s, null));
    }
}
