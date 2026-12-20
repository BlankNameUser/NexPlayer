package neel.nex.player.modules.mediainfo;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

import neel.nex.player.modules.host.ModuleHost;

/** The MX-style bottom sheet: file name, summary, hardware line, one
 *  card per section, Copy and Close. Opens at once in a "Reading
 *  file…" state; filled by show() or error(). Only ever given the
 *  file's display name. */
final class InfoSheet implements MediaInfoModule.Sheets {
    static final String READING = "Reading file\u2026";

    private final ModuleHost host;
    private final java.util.List<Sheet> open = new java.util.ArrayList<>();

    InfoSheet(ModuleHost host) {
        this.host = host;
    }

    /** The views of one open sheet. */
    private static final class Sheet {
        Activity a;
        ModuleHost.Palette p;
        Dialog dialog;
        TextView summary, hw, status;
        ProgressBar progress;
        LinearLayout sections;
        TextView copy, again;
    }

    @Override public Object open(Activity a, String name) {
        final Sheet s = new Sheet();
        s.a = a;
        s.p = MiUi.orDefault(host == null ? null : host.palette(a));
        ModuleHost.Palette p = s.p;

        LinearLayout panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        int side = MiUi.dp(a, 20);
        panel.setPadding(side, MiUi.dp(a, 10), side, MiUi.dp(a, 16));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(p.background);
        float r = MiUi.dp(a, 24);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        panel.setBackground(bg);

        View grip = new View(a);
        grip.setBackground(MiUi.shape(MiUi.alpha(p.secondary, 0x66), MiUi.dp(a, 3), 0, 0));
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(MiUi.dp(a, 40), MiUi.dp(a, 4));
        gl.gravity = Gravity.CENTER_HORIZONTAL;
        gl.bottomMargin = MiUi.dp(a, 12);
        panel.addView(grip, gl);

        TextView title = MiUi.text(a, name == null ? "" : name, 18, p.text, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        panel.addView(title);
        s.summary = MiUi.text(a, "", 15, p.focus, true);
        s.summary.setPadding(0, MiUi.dp(a, 4), 0, 0);
        s.summary.setVisibility(View.GONE);
        panel.addView(s.summary);
        s.hw = MiUi.text(a, "", 13, p.secondary, false);
        s.hw.setPadding(0, MiUi.dp(a, 4), 0, 0);
        s.hw.setVisibility(View.GONE);
        panel.addView(s.hw);

        s.progress = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        s.progress.setIndeterminate(true);
        s.progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(p.accent));
        LinearLayout.LayoutParams pl = MiUi.full();
        pl.topMargin = MiUi.dp(a, 14);
        panel.addView(s.progress, pl);
        s.status = MiUi.text(a, READING, 14, p.secondary, false);
        s.status.setPadding(0, MiUi.dp(a, 6), 0, 0);
        panel.addView(s.status);

        s.sections = new LinearLayout(a);
        s.sections.setOrientation(LinearLayout.VERTICAL);
        final int maxH = (int) (a.getResources().getDisplayMetrics().heightPixels * 0.55f);
        ScrollView scroll = new ScrollView(a) {
            @Override protected void onMeasure(int w, int h) {
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST));
            }
        };
        scroll.addView(s.sections);
        panel.addView(scroll, MiUi.full());

        LinearLayout buttons = new LinearLayout(a);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        buttons.setPadding(0, MiUi.dp(a, 16), 0, 0);
        s.again = MiUi.soft(a, p, "Try again");
        s.again.setVisibility(View.GONE);
        s.copy = MiUi.soft(a, p, "Copy");
        s.copy.setVisibility(View.GONE);
        TextView close = MiUi.soft(a, p, "Close");
        buttons.addView(s.again);
        addGap(a, buttons);
        buttons.addView(s.copy);
        addGap(a, buttons);
        buttons.addView(close);
        panel.addView(buttons, MiUi.full());

        s.dialog = new Dialog(a);
        s.dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        s.dialog.setContentView(panel);
        s.dialog.setCanceledOnTouchOutside(true);
        close.setOnClickListener(v -> s.dialog.dismiss());
        Window w = s.dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        // A player that is closing can't show a window (BadTokenException).
        if (!a.isFinishing() && !a.isDestroyed()) {
            s.dialog.setOnDismissListener(d -> open.remove(s));
            open.add(s);
            s.dialog.show();
        }
        return s;
    }

    private static void addGap(Activity a, LinearLayout row) {
        row.addView(new View(a), new LinearLayout.LayoutParams(MiUi.dp(a, 10), 1));
    }

    @Override public void show(Object o, final String name, final String summary,
                               final String hwLine, final List<MediaFacts.Section> sections) {
        final Sheet s = (Sheet) o;
        if (!isOpen(s)) return;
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
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("Media info",
                        MediaFacts.copyText(name, summary, hwLine, sections)));
                Toast.makeText(s.a, "Copied", Toast.LENGTH_SHORT).show();
            }
        });
    }

    @Override public void error(Object o, String text, final Runnable again) {
        final Sheet s = (Sheet) o;
        if (!isOpen(s)) return;
        s.progress.setVisibility(View.GONE);
        s.status.setVisibility(View.VISIBLE);
        s.status.setText(text);
        s.status.setTextColor(s.p.text);
        s.again.setVisibility(again == null ? View.GONE : View.VISIBLE);
        s.again.setOnClickListener(again == null ? null : v -> {
            s.again.setVisibility(View.GONE);
            s.progress.setVisibility(View.VISIBLE);
            s.status.setText(READING);
            s.status.setTextColor(s.p.secondary);
            again.run();
        });
    }

    /** The player stopped: close every sheet it has open. */
    @Override public void dismissAll() {
        for (Sheet s : new java.util.ArrayList<>(open)) {
            try {
                if (s.dialog.isShowing()) s.dialog.dismiss();
            } catch (RuntimeException ignored) {
                // its window is already gone
            }
        }
        open.clear();
    }

    @Override public boolean isOpen(Object o) {
        Sheet s = (Sheet) o;
        return s != null && s.dialog != null && s.dialog.isShowing()
                && !s.a.isFinishing() && !s.a.isDestroyed();
    }
}
