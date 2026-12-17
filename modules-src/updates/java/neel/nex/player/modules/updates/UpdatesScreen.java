package neel.nex.player.modules.updates;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;

import neel.nex.player.modules.host.ModuleHost;

/** The module's screen: installed / latest version, Check now, the
 *  changelog, Download or Install with progress, and the release
 *  page. Rebuilds itself after each change. */
final class UpdatesScreen {
    private UpdatesScreen() {}

    static View create(Activity a, ModuleHost host) {
        FrameLayout holder = new FrameLayout(a);
        fill(a, host, holder, null);
        return holder;
    }

    static int dp(Activity a, int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                a.getResources().getDisplayMetrics());
    }

    static TextView text(Activity a, ModuleHost.Palette p, String s, int sp, boolean bold) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(sp);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        if (p != null) t.setTextColor(bold ? p.text : p.secondary);
        t.setPadding(0, dp(a, 6), 0, dp(a, 6));
        return t;
    }

    private static void fill(final Activity a, final ModuleHost host, final FrameLayout holder,
                             final String note) {
        holder.removeAllViews();
        final ModuleHost.Palette p = host == null ? null : host.palette(a);
        final Runnable refresh = () -> fill(a, host, holder, null);
        final UpdateState s = new UpdateState(UpdateState.prefs(a));
        final String installed = UpdatesModule.installedVersion(a);
        // Installed caught up with the stored release: forget it.
        if (!s.tag().isEmpty() && !s.waiting(installed)) {
            s.clearRelease();
            UpdateDownloader.clearIfIdle(a);
            if (host != null) host.setAttention(a, false);
        }
        final boolean waiting = s.waiting(installed);
        final boolean installOn = host == null || host.featureEnabled(a, UpdatesModule.F_INSTALL);

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(a, 16);
        col.setPadding(pad, pad, pad, pad);
        if (p != null) col.setBackgroundColor(p.background);

        col.addView(text(a, p, "NexPlayer updates", 20, true));
        col.addView(text(a, p, "Installed: " + (installed.isEmpty() ? "unknown" : installed), 15, false));
        String latest;
        if (waiting) latest = "Latest: " + s.tag() + " \u2014 update available";
        else if (s.checkDay().isEmpty()) latest = "Not checked yet";
        else latest = "Up to date (checked " + s.checkDay() + ")";
        col.addView(text(a, p, latest, 15, waiting));
        if (note != null) col.addView(text(a, p, note, 14, true));

        Button check = new Button(a);
        check.setText("Check now");
        check.setOnClickListener(v -> {
            check.setEnabled(false);
            check.setText("Checking\u2026");
            new Thread(() -> {
                UpdateCheck.Result r = UpdateCheck.fetch(installed);
                a.runOnUiThread(() -> {
                    if (a.isFinishing()) return;
                    String msg;
                    if (!r.ok) {
                        msg = "Could not reach GitHub. Check the connection and try again.";
                    } else {
                        s.setCheckDay(new java.text.SimpleDateFormat("yyyy-MM-dd",
                                java.util.Locale.US).format(new java.util.Date()));
                        boolean newer = UpdateCheck.compareVersions(r.tag, installed) > 0;
                        if (newer) s.saveRelease(r); else s.clearRelease();
                        if (host != null) host.setAttention(a, newer);
                        msg = newer ? null : "You have the latest version.";
                    }
                    fill(a, host, holder, msg);
                });
            }, "nex-update-check").start();
        });
        col.addView(check);

        if (waiting) {
            String size = s.apkSize() > 0 ? " (" + UpdateCheck.formatSize(s.apkSize()) + ")" : "";
            if (installOn && !s.apkUrl().isEmpty()) {
                addDownloadRow(a, host, p, col, s, size, refresh, holder);
            } else if (s.apkUrl().isEmpty()) {
                col.addView(text(a, p, "This release has no APK to download. "
                        + "Use the release page.", 14, false));
            }
            String log = UpdateCheck.cleanChangelog(s.changelog());
            col.addView(text(a, p, "What's new in " + s.tag(), 16, true));
            col.addView(text(a, p, log.isEmpty() ? "No release notes." : log, 14, false));
        }

        Button page = new Button(a);
        page.setText("Open release page");
        page.setOnClickListener(v -> {
            String url = s.releaseUrl();
            if (!url.startsWith("https://github.com/")) url = UpdateCheck.RELEASES_PAGE;
            try {
                a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception e) {
                fill(a, host, holder, "No browser here. Open " + url + " on another device.");
            }
        });
        col.addView(page);

        ScrollView scroll = new ScrollView(a);
        scroll.addView(col);
        holder.addView(scroll);
    }

    private static void addDownloadRow(final Activity a, final ModuleHost host,
                                       final ModuleHost.Palette p, LinearLayout col,
                                       final UpdateState s, String size, final Runnable refresh,
                                       final FrameLayout holder) {
        final ProgressBar bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        final TextView status = text(a, p, "", 14, false);
        final Button act = new Button(a);
        col.addView(bar);
        col.addView(status);
        col.addView(act);

        final UpdateDownloader.State st = UpdateDownloader.STATE;
        File ready = UpdateDownloader.finished(a, s.apkName(), s.apkSize());
        if (st.running) {
            act.setText("Downloading\u2026");
            act.setEnabled(false);
            poll(a, holder, bar, status, refresh);
            return;
        }
        if (ready != null) {
            bar.setProgress(100);
            status.setText("Downloaded " + s.apkName() + size);
            act.setText("Install");
            act.setOnClickListener(v -> {
                String reason = host == null ? "Not available." : host.installAppUpdate(a,
                        UpdateDownloader.finished(a, s.apkName(), s.apkSize()));
                if (reason == null) return; // the system installer is open
                boolean bad = reason.contains("signed") || reason.contains("different app")
                        || reason.contains("not a readable") || reason.contains("could not be verified");
                if (bad) UpdateDownloader.clear(a);
                fill(a, host, holder, reason + (bad ? " The file was deleted; download again." : ""));
            });
            return;
        }
        bar.setVisibility(View.GONE);
        status.setText(st.error != null ? st.error : s.apkName() + size);
        act.setText(st.error != null ? "Download again" : "Download");
        act.setOnClickListener(v -> {
            UpdateDownloader.start(a, s.apkUrl(), s.apkName(), s.apkSize());
            refresh.run();
        });
    }

    private static void poll(final Activity a, final FrameLayout holder, final ProgressBar bar,
                             final TextView status, final Runnable refresh) {
        holder.postDelayed(new Runnable() {
            @Override public void run() {
                if (!holder.isAttachedToWindow() || a.isFinishing()) return;
                UpdateDownloader.State st = UpdateDownloader.STATE;
                if (!st.running) { refresh.run(); return; }
                long done = st.done, total = st.total;
                if (total > 0) {
                    bar.setIndeterminate(false);
                    bar.setProgress((int) Math.min(100, done * 100 / total));
                    status.setText(UpdateCheck.formatSize(done) + " of " + UpdateCheck.formatSize(total));
                } else {
                    bar.setIndeterminate(true);
                    status.setText(UpdateCheck.formatSize(done));
                }
                holder.postDelayed(this, 500);
            }
        }, 500);
    }
}
