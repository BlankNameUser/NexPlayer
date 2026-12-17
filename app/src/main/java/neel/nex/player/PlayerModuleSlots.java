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

    /** Where module buttons go on the tool row: each replacing button
     *  in the place of the player button it names, the rest after the
     *  player's own buttons. */
    static final class ToolLayout {
        final java.util.Map<String, Button> replacements = new java.util.LinkedHashMap<>();
        final List<Button> extras = new ArrayList<>();
    }

    /** Sorts switched-on buttons into host-slot replacements and
     *  extras. The first module to claim a player button gets it; a
     *  button naming an unknown or taken player button is dropped, and
     *  so is an extra with no icon (a text button would crowd the row). */
    static ToolLayout arrange(List<Button> buttons, java.util.Set<String> hostTools) {
        ToolLayout l = new ToolLayout();
        for (Button b : buttons) {
            String slot = b.button.replaces;
            if (slot != null) {
                if (hostTools.contains(slot) && !l.replacements.containsKey(slot))
                    l.replacements.put(slot, b);
            } else if (b.button.iconAsset != null) {
                l.extras.add(b);
            }
        }
        return l;
    }

    /** Whether the player's own tool button shows. A replaced one never
     *  does (the module button sits in its place); the lock is a module's
     *  job on phones, TV keeps it. */
    static boolean hostToolShown(String tool, boolean tv, boolean replaced) {
        if (replaced) return false;
        return tv || !"lock".equals(tool);
    }

    /** Kinds playerShowLevel draws. */
    static boolean levelKind(String kind) {
        return "brightness".equals(kind) || "volume".equals(kind);
    }

    /** 0..1, or -1 for NaN (refused). */
    static float clampLevel(float level) {
        if (Float.isNaN(level)) return -1f;
        return Math.max(0f, Math.min(1f, level));
    }

    static final long MAX_SUBTITLE_BYTES = 5L * 1024 * 1024;

    /** A module-supplied subtitle: a regular, non-empty file of at
     *  most 5 MiB with a subtitle extension. */
    static boolean acceptableSubtitle(String name, long length, boolean isFile) {
        if (name == null || !isFile || length <= 0 || length > MAX_SUBTITLE_BYTES) return false;
        return name.toLowerCase(java.util.Locale.ROOT).matches(".+\\.(srt|ass|ssa|vtt|sub)");
    }

    /** True when {@code file} lies inside {@code dir} (canonical paths,
     *  so "..", links and look-alike sibling folders don't pass). */
    static boolean insideDir(java.io.File file, java.io.File dir) {
        if (file == null || dir == null) return false;
        try {
            String d = dir.getCanonicalPath() + java.io.File.separator;
            return file.getCanonicalPath().startsWith(d);
        } catch (java.io.IOException e) {
            return false;
        }
    }

    private static void warn(Entry e, Throwable t) {
        try { android.util.Log.w("NexModules", "player slot failed in " + e.moduleId, t); }
        catch (Throwable ignored) { /* JVM unit tests: android.util.Log is a stub */ }
    }
}
