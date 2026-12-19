package neel.nex.player.modules.skipintro;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Saved skip times: one JSON string per folder in module-private
 *  SharedPreferences, keyed by {@link SkipMarks#key}. */
final class SkipStore {
    static final String PREFS = "nexplayer_skipintro";

    private final SharedPreferences prefs;

    SkipStore(Context c) {
        prefs = c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** null when nothing (or nothing readable) is saved for the folder. */
    SkipMarks get(String folder) {
        if (folder == null || folder.isEmpty()) return null;
        return SkipMarks.fromJson(prefs.getString(SkipMarks.key(folder), null));
    }

    /** Saves, or removes the entry when no time is left. */
    void put(SkipMarks m) {
        if (m == null || m.folder == null || m.folder.isEmpty()) return;
        String k = SkipMarks.key(m.folder);
        if (m.isEmpty()) prefs.edit().remove(k).apply();
        else prefs.edit().putString(k, m.toJson()).apply();
    }

    void remove(String folder) {
        if (folder == null || folder.isEmpty()) return;
        prefs.edit().remove(SkipMarks.key(folder)).apply();
    }

    /** Every readable entry, sorted by name (case ignored). */
    List<SkipMarks> all() {
        List<SkipMarks> out = new ArrayList<>();
        for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
            if (!(e.getValue() instanceof String)) continue;
            SkipMarks m = SkipMarks.fromJson((String) e.getValue());
            if (m != null) out.add(m);
        }
        Collections.sort(out, (a, b) -> a.name.compareToIgnoreCase(b.name));
        return out;
    }

    int count() {
        return all().size();
    }

    void wipe() {
        prefs.edit().clear().commit();
    }
}
