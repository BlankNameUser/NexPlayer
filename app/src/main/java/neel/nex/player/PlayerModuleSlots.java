package neel.nex.player;

import android.app.Activity;

import java.util.ArrayList;
import java.util.List;

import neel.nex.player.modules.host.NexModulePlayerControls;

/** 5.1: routes the player's module slots (vertical swipes, tool
 *  buttons) to modules implementing NexModulePlayerControls. */
final class PlayerModuleSlots {
    static final int MAX_BUTTONS_PER_MODULE = 3;

    interface FeatureCheck { boolean enabled(String moduleId, String featureId); }

    static final class Entry {
        final String moduleId;
        final NexModulePlayerControls controls;
        Entry(String moduleId, NexModulePlayerControls controls) {
            this.moduleId = moduleId; this.controls = controls;
        }
    }

    static final class Button {
        final Entry entry;
        final NexModulePlayerControls.ToolButton button;
        Button(Entry entry, NexModulePlayerControls.ToolButton button) {
            this.entry = entry; this.button = button;
        }
    }

    private PlayerModuleSlots() {}

    /** First module that handles swipes on this side with the gating
     *  feature switched on; null if none. */
    static Entry dragHandler(List<Entry> entries, int side, FeatureCheck check) {
        for (Entry e : entries) {
            String feature;
            try { feature = e.controls.playerDragFeature(side); }
            catch (Throwable t) { warn(e, t); continue; }
            if (feature != null && check.enabled(e.moduleId, feature)) return e;
        }
        return null;
    }

    static void dispatchDrag(Entry e, Activity player, int side, int phase, float fraction) {
        try { e.controls.onPlayerDrag(player, side, phase, fraction); }
        catch (Throwable t) { warn(e, t); }
    }

    static void dispatchButton(Button b, Activity player) {
        try { b.entry.controls.onToolButton(player, b.button.id); }
        catch (Throwable t) { warn(b.entry, t); }
    }

    /** Switched-on, well-formed buttons, at most
     *  MAX_BUTTONS_PER_MODULE per module so one module can't crowd
     *  the host's own tools off the row. */
    static List<Button> toolButtons(List<Entry> entries, FeatureCheck check) {
        List<Button> out = new ArrayList<>();
        for (Entry e : entries) {
            List<NexModulePlayerControls.ToolButton> list;
            try { list = e.controls.playerToolButtons(); }
            catch (Throwable t) { warn(e, t); continue; }
            if (list == null) continue;
            int n = 0;
            for (NexModulePlayerControls.ToolButton b : list) {
                if (n >= MAX_BUTTONS_PER_MODULE) break;
                if (b == null || b.id == null || !b.id.matches("[a-z0-9][a-z0-9_-]{0,31}")
                        || b.featureId == null || !check.enabled(e.moduleId, b.featureId))
                    continue;
                out.add(new Button(e, b));
                n++;
            }
        }
        return out;
    }

    static final long MAX_SUBTITLE_BYTES = 5L * 1024 * 1024;

    /** A module-supplied subtitle: a regular, non-empty file of at
     *  most 5 MiB with a subtitle extension. */
    static boolean acceptableSubtitle(String name, long length, boolean isFile) {
        if (name == null || !isFile || length <= 0 || length > MAX_SUBTITLE_BYTES) return false;
        return name.toLowerCase(java.util.Locale.ROOT).matches(".+\\.(srt|ass|ssa|vtt|sub)");
    }

    private static void warn(Entry e, Throwable t) {
        try { android.util.Log.w("NexModules", "player slot failed in " + e.moduleId, t); }
        catch (Throwable ignored) { /* JVM unit tests: android.util.Log is a stub */ }
    }
}
