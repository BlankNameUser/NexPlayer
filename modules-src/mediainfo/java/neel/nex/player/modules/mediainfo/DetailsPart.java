package neel.nex.player.modules.mediainfo;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

import neel.nex.player.modules.host.ModuleHost;

/** The module's part under the rows of the file Details screen: a
 *  "MEDIA INFO" heading, a card with the summary and hardware line (or
 *  "Reading file…" / an error with Try again), then one card per
 *  section and Copy. Only ever given the file's display name. */
final class DetailsPart implements MediaInfoModule.Parts {
    private final ModuleHost host;

    DetailsPart(ModuleHost host) {
        this.host = host;
    }

    private static final class Part {
        Activity a;
        ModuleHost.Palette p;
        LinearLayout root, sections;
        TextView summary, hw, status, copy, again;
        ProgressBar progress;
        volatile boolean gone;
    }

    @Override public Object create(Activity a, String name) {
        final Part s = new Part();
        s.a = a;
        s.p = MiUi.orDefault(host == null ? null : host.palette(a));
        ModuleHost.Palette p = s.p;

        s.root = new LinearLayout(a);
        s.root.setOrientation(LinearLayout.VERTICAL);
        // "Gone" only after it was on screen and left it; a result that
        // lands before the first layout is still shown.
        s.root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {}
            @Override public void onViewDetachedFromWindow(View v) { s.gone = true; }
        });

        TextView head = MiUi.text(a, "MEDIA INFO", 12, p.focus, true);
        head.setLetterSpacing(0.06f);
        head.setPadding(MiUi.dp(a, 4), 0, 0, 0);
        s.root.addView(head);

        LinearLayout top = MiUi.card(a, p, s.root, null);
        ((LinearLayout.LayoutParams) top.getLayoutParams()).topMargin = MiUi.dp(a, 8);
        s.summary = MiUi.text(a, "", 16, p.text, true);
        s.summary.setVisibility(View.GONE);
        top.addView(s.summary);
        s.hw = MiUi.text(a, "", 13, p.secondary, false);
        s.hw.setPadding(0, MiUi.dp(a, 4), 0, 0);
        s.hw.setVisibility(View.GONE);
        top.addView(s.hw);
        s.progress = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        s.progress.setIndeterminate(true);
        s.progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(p.accent));
        top.addView(s.progress, MiUi.full());
        s.status = MiUi.text(a, InfoSheet.READING, 14, p.secondary, false);
        s.status.setPadding(0, MiUi.dp(a, 4), 0, 0);
        top.addView(s.status);

        s.sections = new LinearLayout(a);
        s.sections.setOrientation(LinearLayout.VERTICAL);
        s.root.addView(s.sections, MiUi.full());

        LinearLayout buttons = new LinearLayout(a);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        buttons.setPadding(0, MiUi.dp(a, 12), 0, MiUi.dp(a, 4));
        s.again = MiUi.soft(a, p, "Try again");
        s.again.setVisibility(View.GONE);
        s.copy = MiUi.soft(a, p, "Copy");
        s.copy.setVisibility(View.GONE);
        buttons.addView(s.again);
        buttons.addView(new View(a), new LinearLayout.LayoutParams(MiUi.dp(a, 10), 1));
        buttons.addView(s.copy);
        s.root.addView(buttons, MiUi.full());
        return s;
    }

    @Override public View view(Object o) {
        return ((Part) o).root;
    }

    @Override public void show(Object o, final String name, final String summary,
                               final String hwLine, final List<MediaFacts.Section> sections) {
        final Part s = (Part) o;
        if (!isAlive(s)) return;
        ModuleHost.Palette p = s.p;
        s.progress.setVisibility(View.GONE);
        s.status.setVisibility(View.GONE);
        s.again.setVisibility(View.GONE);
        s.summary.setText(summary);
        s.summary.setVisibility(summary == null || summary.isEmpty() ? View.GONE : View.VISIBLE);
        s.hw.setText(hwLine == null ? "" : hwLine);
        s.hw.setTextColor(HwCheck.HW_LINE.equals(hwLine) ? p.focus : p.secondary);
        s.hw.setVisibility(hwLine == null ? View.GONE : View.VISIBLE);
        s.sections.removeAllViews();
        for (MediaFacts.Section sec : sections) {
            LinearLayout card = MiUi.card(s.a, p, s.sections, sec.title);
            for (String line : sec.lines) {
                TextView t = MiUi.text(s.a, line, 14, p.text, false);
                t.setPadding(0, MiUi.dp(s.a, 2), 0, MiUi.dp(s.a, 2));
                card.addView(t);
            }
        }
        s.copy.setVisibility(View.VISIBLE);
        s.copy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) s.a.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return;
            cm.setPrimaryClip(ClipData.newPlainText("Media info",
                    MediaFacts.copyText(name, summary, hwLine, sections)));
            Toast.makeText(s.a, "Copied", Toast.LENGTH_SHORT).show();
        });
    }

    @Override public void error(Object o, String text, final Runnable again) {
        final Part s = (Part) o;
        if (!isAlive(s)) return;
        s.progress.setVisibility(View.GONE);
        s.status.setVisibility(View.VISIBLE);
        s.status.setText(text);
        s.status.setTextColor(s.p.text);
        s.again.setVisibility(again == null ? View.GONE : View.VISIBLE);
        s.again.setOnClickListener(again == null ? null : v -> {
            s.again.setVisibility(View.GONE);
            s.progress.setVisibility(View.VISIBLE);
            s.status.setText(InfoSheet.READING);
            s.status.setTextColor(s.p.secondary);
            again.run();
        });
    }

    @Override public boolean isAlive(Object o) {
        Part s = (Part) o;
        return s != null && !s.gone && !s.a.isFinishing() && !s.a.isDestroyed();
    }
}
