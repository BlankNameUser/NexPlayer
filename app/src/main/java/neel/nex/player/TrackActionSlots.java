package neel.nex.player;

import android.app.Activity;

import java.util.ArrayList;
import java.util.List;

import neel.nex.player.modules.host.NexModuleTrackActions;

/** 5.1: routes module rows in the player's subtitle panel
 *  (NexModuleTrackActions). Only switched-on features show; a module
 *  that throws is skipped whole and never breaks the panel. */
final class TrackActionSlots {
    static final int MAX_LABEL_CHARS = 40;

    static final class Entry {
        final String moduleId;
        final NexModuleTrackActions module;
        Entry(String moduleId, NexModuleTrackActions module) {
            this.moduleId = moduleId; this.module = module;
        }
    }

    static final class Row {
        final Entry entry;
        final NexModuleTrackActions.TrackAction action;
        Row(Entry entry, NexModuleTrackActions.TrackAction action) {
            this.entry = entry; this.action = action;
        }
    }

    private TrackActionSlots() {}

    /** Rows to show, in module order. Labels come back trimmed and cut
     *  to {@link #MAX_LABEL_CHARS}. */
    static List<Row> rows(List<Entry> entries, PlayerModuleSlots.FeatureCheck check) {
        List<Row> out = new ArrayList<>();
        if (entries == null) return out;
        for (Entry e : entries) {
            List<Row> mine = new ArrayList<>();
            try {
                List<NexModuleTrackActions.TrackAction> list = e.module.subtitleActions();
                if (list == null) continue;
                for (NexModuleTrackActions.TrackAction a : list) {
                    if (a == null || a.id == null || !a.id.matches("[a-z0-9_-]{1,32}")) continue;
                    String label = a.label == null ? "" : a.label.trim();
                    if (label.isEmpty() || a.featureId == null) continue;
                    if (!check.enabled(e.moduleId, a.featureId)) continue;
                    if (label.length() > MAX_LABEL_CHARS) label = label.substring(0, MAX_LABEL_CHARS);
                    mine.add(new Row(e, new NexModuleTrackActions.TrackAction(a.id, label, a.featureId)));
                }
            } catch (Throwable t) {
                warn(e.moduleId, t);
                continue;
            }
            out.addAll(mine);
        }
        return out;
    }

    /** Runs a tapped row; module errors are logged and swallowed. */
    static void run(Row r, Activity player) {
        try { r.entry.module.onTrackAction(player, r.action.id); }
        catch (Throwable t) { warn(r.entry.moduleId, t); }
    }

    private static void warn(String moduleId, Throwable t) {
        try { android.util.Log.w("NexModules", "subtitle panel row failed in " + moduleId, t); }
        catch (Throwable ignored) { /* JVM unit tests: android.util.Log is a stub */ }
    }
}
