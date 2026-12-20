package neel.nex.player;

import android.app.Activity;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import neel.nex.player.modules.host.NexModuleItemActions;

/** 5.2: routes the file ⋮ menu's module rows to modules implementing
 *  NexModuleItemActions. All rules (feature switch, files/folders,
 *  malformed rows, crash isolation, login-free URIs) live here. */
public final class ItemActionSlots {
    static final String PERMISSION = "item-actions";

    static final class Entry {
        final String moduleId;
        final NexModuleItemActions module;
        Entry(String moduleId, NexModuleItemActions module) {
            this.moduleId = moduleId; this.module = module;
        }
    }

    static final class Row {
        final Entry entry;
        final NexModuleItemActions.ItemAction action;
        Row(Entry entry, NexModuleItemActions.ItemAction action) {
            this.entry = entry; this.action = action;
        }
    }

    private ItemActionSlots() {}

    /** Well-formed, switched-on rows for a file or folder, in module
     *  order then each module's list order. */
    static List<Row> rows(List<Entry> entries, PlayerModuleSlots.FeatureCheck check,
                          boolean isDirectory) {
        List<Row> out = new ArrayList<>();
        for (Entry e : entries) {
            List<NexModuleItemActions.ItemAction> list;
            try { list = e.module.itemActions(); }
            catch (Throwable t) { warn(e, t); continue; }
            if (list == null) continue;
            for (NexModuleItemActions.ItemAction a : list) {
                if (a == null || a.id == null || !a.id.matches("[a-z0-9_-]{1,32}")
                        || a.label == null || a.label.trim().isEmpty() || a.featureId == null)
                    continue;
                if (isDirectory ? !a.folders : !a.files) continue;
                if (!check.enabled(e.moduleId, a.featureId)) continue;
                out.add(new Row(e, a));
            }
        }
        return out;
    }

    /** What the module is given: SMB URIs lose login, query, fragment. */
    static String moduleUri(String itemUri, boolean isSmb) {
        return isSmb ? PlayerEventHub.sanitize(itemUri) : itemUri;
    }

    static void run(Row r, Activity a, String uri, boolean isDirectory, String name,
                    Runnable onDone) {
        try { r.entry.module.onItemAction(a, r.action.id, uri, isDirectory, name, onDone); }
        catch (Throwable t) { warn(r.entry, t); }
    }

    /** Legacy rows: every module with an itemMenuLabel, install order. */
    public static <T> List<T> withMenuLabel(List<T> modules, Function<T, String> label) {
        List<T> out = new ArrayList<>();
        for (T m : modules) {
            String l;
            try { l = label.apply(m); } catch (Throwable t) { continue; }
            if (l != null) out.add(m);
        }
        return out;
    }

    private static void warn(Entry e, Throwable t) {
        try { android.util.Log.w("NexModules", "item action failed in " + e.moduleId, t); }
        catch (Throwable ignored) { /* JVM unit tests: android.util.Log is a stub */ }
    }
}
