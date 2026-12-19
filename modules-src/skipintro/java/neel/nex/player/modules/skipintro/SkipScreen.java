package neel.nex.player.modules.skipintro;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.util.List;

import neel.nex.player.modules.host.ModuleHost;

/** The module screen: one card per saved folder (times, Auto-skip,
 *  Edit, Clear), or how to start when nothing is saved. Rebuilds itself
 *  after each change. */
final class SkipScreen {
    private SkipScreen() {}

    /** Clears a bottom nav (~64dp) plus breathing room. */
    private static final int BOTTOM_CLEARANCE_DP = 136;

    static final String HOW = "Play an episode. When the intro starts, tap the Skip intro "
            + "button on the player and choose Intro starts here. When it ends, tap it again "
            + "and choose Intro ends here. Every episode in that folder then skips it.";
    static final String LIMIT = "Shows whose intro starts at a different time in each "
            + "episode can't be skipped reliably. Turn Auto-skip off for those.";

    static View create(Activity a, ModuleHost host, SkipStore store) {
        FrameLayout holder = new FrameLayout(a);
        fill(a, host, store, holder);
        return holder;
    }

    private static void fill(final Activity a, final ModuleHost host, final SkipStore store,
                             final FrameLayout holder) {
        holder.removeAllViews();
        final ModuleHost.Palette p = SkipUi.orDefault(host == null ? null : host.palette(a));
        final Runnable refresh = () -> fill(a, host, store, holder);
        holder.setBackgroundColor(p.background);

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        int side = SkipUi.dp(a, 20);
        col.setPadding(side, SkipUi.dp(a, 24), side, SkipUi.dp(a, BOTTOM_CLEARANCE_DP));

        col.addView(SkipUi.text(a, "Skip Intro", 26, p.text, true));
        TextView sub = SkipUi.text(a, "Skips the intro and credits you marked", 14,
                p.secondary, false);
        sub.setPadding(0, SkipUi.dp(a, 3), 0, 0);
        col.addView(sub);

        List<SkipMarks> all = store.all();
        if (all.isEmpty()) {
            LinearLayout how = SkipUi.card(a, p, col, "How to start");
            TextView t = SkipUi.text(a, HOW, 14, p.text, false);
            t.setLineSpacing(0, 1.3f);
            how.addView(t);
        }
        for (SkipMarks m : all) addFolderCard(a, p, store, col, m, refresh);

        TextView limit = SkipUi.text(a, LIMIT, 12, p.secondary, false);
        limit.setPadding(SkipUi.dp(a, 2), SkipUi.dp(a, 16), 0, 0);
        col.addView(limit);

        ScrollView scroll = new ScrollView(a);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.addView(col);
        holder.addView(scroll);
    }

    private static void addFolderCard(final Activity a, final ModuleHost.Palette p,
                                      final SkipStore store, LinearLayout col,
                                      final SkipMarks m, final Runnable refresh) {
        LinearLayout card = SkipUi.card(a, p, col, null);
        card.addView(SkipUi.text(a, m.name.isEmpty() ? SkipMarks.displayName(m.folder) : m.name,
                16, p.text, true));
        TextView times = SkipUi.text(a, m.summary(), 14, p.secondary, false);
        times.setPadding(0, SkipUi.dp(a, 4), 0, 0);
        card.addView(times);

        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, SkipUi.dp(a, 6), 0, 0);
        row.addView(SkipUi.text(a, "Auto-skip", 15, p.text, false),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = SkipUi.toggle(a, p);
        sw.setChecked(m.auto);
        sw.setOnCheckedChangeListener((b, on) -> {
            // Re-read: marks may have changed on the player since this
            // card was built; change only the switch.
            SkipMarks latest = store.get(m.folder);
            if (latest == null) return;
            latest.auto = on;
            m.auto = on;
            store.put(latest);
        });
        row.addView(sw);
        card.addView(row, SkipUi.full());

        LinearLayout buttons = new LinearLayout(a);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        TextView edit = SkipUi.soft(a, p, "Edit");
        edit.setOnClickListener(v -> editDialog(a, store, m, refresh));
        TextView clear = SkipUi.soft(a, p, "Clear");
        ((LinearLayout.LayoutParams) clear.getLayoutParams()).leftMargin = SkipUi.dp(a, 10);
        clear.setOnClickListener(v -> new AlertDialog.Builder(a)
                .setMessage("Clear the skip times for " + m.name + "?")
                .setPositiveButton("Clear", (d, w) -> {
                    store.remove(m.folder);
                    refresh.run();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show());
        buttons.addView(edit);
        buttons.addView(clear);
        card.addView(buttons);
    }

    private static EditText field(Activity a, LinearLayout box, String label, long ms) {
        TextView l = new TextView(a);
        l.setText(label);
        l.setPadding(0, SkipUi.dp(a, 10), 0, 0);
        box.addView(l);
        EditText e = new EditText(a);
        e.setSingleLine(true);
        e.setHint("m:ss");
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        if (ms >= 0) e.setText(SkipMarks.formatTime(ms));
        box.addView(e);
        return e;
    }

    private static void editDialog(final Activity a, final SkipStore store, final SkipMarks m,
                                   final Runnable refresh) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = SkipUi.dp(a, 20);
        box.setPadding(pad, SkipUi.dp(a, 4), pad, 0);
        final EditText start = field(a, box, "Intro start", m.startMs);
        final EditText end = field(a, box, "Intro end", m.endMs);
        final EditText credits = field(a, box, "Credits start", m.creditsMs);
        final TextView error = new TextView(a);
        error.setTextColor(0xFFE5484D);
        error.setPadding(0, SkipUi.dp(a, 8), 0, 0);
        box.addView(error);

        final AlertDialog d = new AlertDialog.Builder(a)
                .setTitle(m.name)
                .setView(box)
                .setPositiveButton("Save", null)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        d.setOnShowListener(x -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            SkipMarks latest = store.get(m.folder);
            if (latest == null) latest = m;
            String problem = apply(latest, start.getText().toString(),
                    end.getText().toString(), credits.getText().toString());
            if (problem != null) {
                error.setText(problem);
                return;
            }
            store.put(latest);
            d.dismiss();
            refresh.run();
        }));
        d.show();
    }

    /** Validates and applies the three typed times; returns the problem,
     *  or null when saved into {@code m}. Blank means unset. */
    static String apply(SkipMarks m, String startText, String endText, String creditsText) {
        long s = parseOrBlank(startText), e = parseOrBlank(endText), c = parseOrBlank(creditsText);
        if (s == BAD || e == BAD || c == BAD) return "Use m:ss, for example 1:05";
        if (e >= 0 && (s < 0 || e < s + SkipMarks.MIN_INTRO_MS)) {
            return "Intro end must be at least 5 s after the start";
        }
        m.startMs = s;
        m.endMs = e;
        m.creditsMs = c;
        return null;
    }

    private static final long BAD = -2;

    private static long parseOrBlank(String t) {
        if (t == null || t.trim().isEmpty()) return -1;
        long v = SkipMarks.parseTime(t);
        return v < 0 ? BAD : v;
    }
}
