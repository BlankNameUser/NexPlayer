package neel.nex.player;

import static org.junit.Assert.*;

import android.content.SharedPreferences;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.junit.Test;

public class UpdatesMovedNoteTest {
    /** Minimal in-memory SharedPreferences: contains + remove only. */
    static final class FakePrefs implements SharedPreferences {
        final Map<String, Object> m = new HashMap<>();
        @Override public Map<String, ?> getAll() { return m; }
        @Override public String getString(String k, String d) { Object v = m.get(k); return v == null ? d : (String) v; }
        @Override public Set<String> getStringSet(String k, Set<String> d) { return d; }
        @Override public int getInt(String k, int d) { return d; }
        @Override public long getLong(String k, long d) { return d; }
        @Override public float getFloat(String k, float d) { return d; }
        @Override public boolean getBoolean(String k, boolean d) { return d; }
        @Override public boolean contains(String k) { return m.containsKey(k); }
        @Override public Editor edit() {
            final Set<String> rm = new HashSet<>();
            return new Editor() {
                @Override public Editor putString(String k, String v) { m.put(k, v); return this; }
                @Override public Editor putStringSet(String k, Set<String> v) { return this; }
                @Override public Editor putInt(String k, int v) { return this; }
                @Override public Editor putLong(String k, long v) { m.put(k, v); return this; }
                @Override public Editor putFloat(String k, float v) { return this; }
                @Override public Editor putBoolean(String k, boolean v) { return this; }
                @Override public Editor remove(String k) { rm.add(k); return this; }
                @Override public Editor clear() { m.clear(); return this; }
                @Override public boolean commit() { apply(); return true; }
                @Override public void apply() { for (String k : rm) m.remove(k); }
            };
        }
        @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
        @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
    }

    @Test public void upgraderSeesNoteOnce() {
        FakePrefs sp = new FakePrefs();
        sp.m.put("update_tag", "v5.0.4");
        assertTrue(UpdatesMovedNote.consume(sp));
        assertFalse(UpdatesMovedNote.consume(sp));
    }

    @Test public void freshInstallNoNote() {
        assertFalse(UpdatesMovedNote.consume(new FakePrefs()));
    }

    @Test public void allLegacyKeysRemoved() {
        FakePrefs sp = new FakePrefs();
        for (String k : UpdatesMovedNote.LEGACY_KEYS) sp.m.put(k, "x");
        sp.m.put("keep_me", "y");
        assertEquals(8, UpdatesMovedNote.LEGACY_KEYS.length);
        assertTrue(UpdatesMovedNote.consume(sp));
        for (String k : UpdatesMovedNote.LEGACY_KEYS) assertFalse(k, sp.contains(k));
        assertTrue(sp.contains("keep_me"));
    }
}
