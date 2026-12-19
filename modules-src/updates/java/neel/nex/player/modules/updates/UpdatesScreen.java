package neel.nex.player.modules.updates;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;

import neel.nex.player.modules.host.ModuleHost;

/** The module's screen: a version card (installed / latest, Check now),
 *  an update card (Download, progress, Install), the changelog, and the
 *  release page link. Styled by {@link UpdatesUi} to match the app's
 *  module screens. Rebuilds itself after each change. */
final class UpdatesScreen {
    private UpdatesScreen() {}

    /** Clears a bottom nav (~64dp) plus breathing room. */
    private static final int BOTTOM_CLEARANCE_DP = 136;

    static View create(Activity a, ModuleHost host) {
        FrameLayout holder = new FrameLayout(a);
        fill(a, host, holder, null);
        return holder;
    }

    static int dp(Activity a, int v) {
        return UpdatesUi.dp(a, v);
    }

    private static void fill(final Activity a, final ModuleHost host, final FrameLayout holder,
                             final String note) {
        holder.removeAllViews();
        final ModuleHost.Palette p = UpdatesUi.orDefault(host == null ? null : host.palette(a));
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
        int side = dp(a, 20);
        col.setPadding(side, dp(a, 24), side, dp(a, BOTTOM_CLEARANCE_DP));
        holder.setBackgroundColor(p.background);

        col.addView(UpdatesUi.text(a, "Updates", 26, p.text, true));
        TextView sub = UpdatesUi.text(a, "Keep NexPlayer up to date", 14, p.secondary, false);
        sub.setPadding(0, dp(a, 3), 0, 0);
        col.addView(sub);

        // ---- Version card
        LinearLayout ver = UpdatesUi.card(a, p, col, "This device");
        UpdatesUi.row(a, p, ver, "Installed", installed.isEmpty() ? "Unknown" : installed);
        if (waiting) {
            TextView latest = UpdatesUi.row(a, p, ver, "Latest", s.tag());
            latest.setTextColor(p.focus);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            blp.topMargin = dp(a, 4);
            ver.addView(UpdatesUi.badge(a, p, "Update available"), blp);
        } else {
            UpdatesUi.row(a, p, ver, "Status", s.checkDay().isEmpty() ? "Not checked yet" : "Up to date");
        }
        if (!s.checkDay().isEmpty()) {
            TextView when = UpdatesUi.text(a, "Last checked " + s.checkDay(), 12, p.secondary, false);
            when.setPadding(0, dp(a, 6), 0, 0);
            ver.addView(when);
        }
        final TextView check = UpdatesUi.soft(a, p, "Check now");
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
        ver.addView(check);

        if (note != null) col.addView(UpdatesUi.note(a, p, note));

        if (waiting) {
            String size = s.apkSize() > 0 ? UpdateCheck.formatSize(s.apkSize()) : "";
            if (installOn && !s.apkUrl().isEmpty()) {
                addUpdateCard(a, host, p, col, s, size, refresh, holder);
            } else if (s.apkUrl().isEmpty()) {
                col.addView(UpdatesUi.note(a, p, "This release has no APK to download. "
                        + "Use the release page."));
            }
            String log = UpdateCheck.cleanChangelog(s.changelog());
            LinearLayout news = UpdatesUi.card(a, p, col, "What's new in " + s.tag());
            TextView body = UpdatesUi.text(a, log.isEmpty() ? "No release notes." : log,
                    14, p.text, false);
            body.setLineSpacing(0, 1.3f);
            news.addView(body);
        }

        TextView page = UpdatesUi.link(a, p, "Open release page on GitHub");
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
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.addView(col);
        holder.addView(scroll);
    }

    private static void addUpdateCard(final Activity a, final ModuleHost host,
                                      final ModuleHost.Palette p, LinearLayout col,
                                      final UpdateState s, String size, final Runnable refresh,
                                      final FrameLayout holder) {
        LinearLayout card = UpdatesUi.card(a, p, col, "Update");
        TextView file = UpdatesUi.text(a, s.apkName(), 15, p.text, true);
        card.addView(file);
        if (!size.isEmpty()) {
            TextView sz = UpdatesUi.text(a, size, 13, p.secondary, false);
            sz.setPadding(0, dp(a, 2), 0, 0);
            card.addView(sz);
        }

        final UpdateDownloader.State st = UpdateDownloader.STATE;
        File ready = UpdateDownloader.finished(a, s.apkName(), s.apkSize());
        if (st.running) {
            final ProgressBar bar = UpdatesUi.progress(a, p);
            bar.setIndeterminate(true);
            LinearLayout line = new LinearLayout(a);
            line.setOrientation(LinearLayout.HORIZONTAL);
            final TextView label = UpdatesUi.text(a, "Downloading\u2026", 13, p.secondary, false);
            final TextView pct = UpdatesUi.text(a, "", 13, p.focus, true);
            pct.setGravity(Gravity.END);
            line.addView(label, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            line.addView(pct);
            card.addView(bar);
            card.addView(line, UpdatesUi.full());
            showProgress(bar, label, pct);
            poll(a, holder, bar, label, pct, refresh);
            return;
        }
        if (ready != null) {
            TextView ok = UpdatesUi.text(a, "\u2713  Downloaded and ready to install", 14,
                    p.focus, true);
            ok.setPadding(0, dp(a, 12), 0, 0);
            card.addView(ok);
            TextView act = UpdatesUi.primary(a, p, "Install update");
            act.setOnClickListener(v -> {
                String reason = host == null ? "Not available." : host.installAppUpdate(a,
                        UpdateDownloader.finished(a, s.apkName(), s.apkSize()));
                if (reason == null) return; // the system installer is open
                boolean bad = reason.contains("signed") || reason.contains("different app")
                        || reason.contains("not a readable") || reason.contains("could not be verified");
                if (bad) UpdateDownloader.clear(a);
                fill(a, host, holder, reason + (bad ? " The file was deleted; download again." : ""));
            });
            card.addView(act);
            return;
        }
        if (st.error != null) {
            TextView err = UpdatesUi.text(a, st.error, 14, p.text, false);
            err.setPadding(0, dp(a, 10), 0, 0);
            card.addView(err);
        }
        TextView act = UpdatesUi.primary(a, p, (st.error != null ? "Download again" : "Download")
                + (size.isEmpty() ? "" : "  \u00B7  " + size));
        act.setOnClickListener(v -> {
            UpdateDownloader.start(a, s.apkUrl(), s.apkName(), s.apkSize());
            refresh.run();
        });
        card.addView(act);
    }

    private static void showProgress(ProgressBar bar, TextView label, TextView pct) {
        UpdateDownloader.State st = UpdateDownloader.STATE;
        long done = st.done, total = st.total;
        if (total > 0) {
            int percent = (int) Math.min(100, done * 100 / total);
            bar.setIndeterminate(false);
            bar.setProgress(percent);
            label.setText(UpdateCheck.formatSize(done) + " of " + UpdateCheck.formatSize(total));
            pct.setText(percent + "%");
        } else {
            bar.setIndeterminate(true);
            label.setText(done > 0 ? "Downloading\u2026 " + UpdateCheck.formatSize(done)
                    : "Starting download\u2026");
            pct.setText("");
        }
    }

    private static void poll(final Activity a, final FrameLayout holder, final ProgressBar bar,
                             final TextView label, final TextView pct, final Runnable refresh) {
        holder.postDelayed(new Runnable() {
            @Override public void run() {
                if (!holder.isAttachedToWindow() || a.isFinishing()) return;
                if (!UpdateDownloader.STATE.running) { refresh.run(); return; }
                showProgress(bar, label, pct);
                holder.postDelayed(this, 400);
            }
        }, 400);
    }
}
