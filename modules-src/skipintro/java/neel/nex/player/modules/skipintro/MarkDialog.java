package neel.nex.player.modules.skipintro;

import android.app.Activity;
import android.app.AlertDialog;

import neel.nex.player.modules.host.ModuleHost;

/** The player's "Skip intro" button menu: mark intro start, intro end
 *  or credits start at the position the button was tapped, or clear
 *  the folder. Confirms each change with a chip. */
final class MarkDialog {
    private MarkDialog() {}

    static void show(final Activity player, final ModuleHost host, final SkipStore store,
                     final String folder, final long posMs, final Runnable onSaved) {
        SkipMarks saved = store.get(folder);
        final SkipMarks m = saved != null ? saved : fresh(folder);
        String[] items = {
                "Intro starts here" + savedNote(m.startMs),
                "Intro ends here" + savedNote(m.endMs),
                "Credits start here" + savedNote(m.creditsMs),
                "Clear this folder"
        };
        new AlertDialog.Builder(player)
                .setTitle("At " + SkipMarks.formatTime(posMs) + " \u00B7 "
                        + SkipMarks.displayName(folder))
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0: markStart(player, host, store, m, posMs); break;
                        case 1: markEnd(player, host, store, m, posMs); break;
                        case 2: markCredits(player, host, store, m, posMs); break;
                        default:
                            store.remove(folder);
                            host.playerShowChip(player, "Skip times cleared");
                            break;
                    }
                    if (onSaved != null) onSaved.run();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private static SkipMarks fresh(String folder) {
        SkipMarks m = new SkipMarks();
        m.folder = folder;
        m.name = SkipMarks.displayName(folder);
        return m;
    }

    private static String savedNote(long ms) {
        return ms >= 0 ? " (saved " + SkipMarks.formatTime(ms) + ")" : "";
    }

    private static void markStart(Activity p, ModuleHost host, SkipStore store, SkipMarks m,
                                  long pos) {
        m.startMs = pos;
        if (m.endMs >= 0 && m.endMs < pos + SkipMarks.MIN_INTRO_MS) m.endMs = -1;
        save(store, m);
        host.playerShowChip(p, "Intro start " + SkipMarks.formatTime(pos));
    }

    private static void markEnd(Activity p, ModuleHost host, SkipStore store, SkipMarks m,
                                long pos) {
        if (m.startMs < 0) {
            host.playerShowChip(p, "Mark where the intro starts first");
            return;
        }
        if (pos < m.startMs + SkipMarks.MIN_INTRO_MS) {
            host.playerShowChip(p, "Intro end must be after the start");
            return;
        }
        m.endMs = pos;
        save(store, m);
        host.playerShowChip(p, "Intro " + SkipMarks.formatTime(m.startMs) + "\u2013"
                + SkipMarks.formatTime(pos) + " saved");
    }

    private static void markCredits(Activity p, ModuleHost host, SkipStore store, SkipMarks m,
                                    long pos) {
        m.creditsMs = pos;
        save(store, m);
        host.playerShowChip(p, "Credits start " + SkipMarks.formatTime(pos));
    }

    private static void save(SkipStore store, SkipMarks m) {
        m.name = SkipMarks.displayName(m.folder);
        store.put(m);
    }
}
