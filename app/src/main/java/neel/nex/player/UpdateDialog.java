package neel.nex.player;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;
import androidx.core.view.ViewCompat;
import androidx.core.widget.ImageViewCompat;

import java.io.File;

/** Update dialog: version, APK size, scrollable changelog, download
 *  progress bar, and Install now once the APK is in Downloads.
 *  Dismissing never cancels the download; reopening shows current
 *  progress or Install now. Install asks for the unknown-apps
 *  permission first when it is missing. */
final class UpdateDialog {
    private final Activity activity;
    private final Prefs prefs;
    private AlertDialog dialog;
    private ProgressBar progress;
    private TextView status;
    private Button positive;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean polling;

    private UpdateDialog(Activity activity) {
        this.activity = activity;
        this.prefs = new Prefs(activity);
    }

    static void show(Activity activity) {
        new UpdateDialog(activity).build();
    }

    private void build() {
        String tag = prefs.updateTag();
        String versionName = UpdateChecker.currentVersion(activity);
        float d = activity.getResources().getDisplayMetrics().density;
        int pad = Math.round(24 * d);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);

        // 4.5.6: own header row — title + X cross top-right acting
        // as Cancel (dismiss only; download continues), replacing
        // the crowded stock Cancel button in the button bar.
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(pad, Math.round(14 * d), Math.round(12 * d), 0);
        TextView title = new TextView(activity);
        title.setText(activity.getString(R.string.about_update_available, tag));
        title.setTextSize(20f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Themes.color(activity, R.attr.nexText));
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        ViewCompat.setAccessibilityHeading(title, true);
        header.addView(title, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        ImageButton close = new ImageButton(activity);
        close.setImageResource(R.drawable.ic_close);
        ImageViewCompat.setImageTintList(close, ColorStateList.valueOf(
                Themes.color(activity, R.attr.nexText)));
        close.setBackgroundResource(R.drawable.ripple_oval);
        close.setContentDescription(activity.getString(android.R.string.cancel));
        int closeSize = Math.round(44 * d);
        close.setPadding(Math.round(10 * d), Math.round(10 * d),
                Math.round(10 * d), Math.round(10 * d));
        close.setOnClickListener(v -> { if (dialog != null) dialog.dismiss(); });
        header.addView(close, new LinearLayout.LayoutParams(closeSize, closeSize));
        root.addView(header);

        StringBuilder sb = new StringBuilder();
        sb.append(activity.getString(R.string.about_update_available_msg,
                tag, versionName));
        String apkName = prefs.updateApkName();
        long apkSize = prefs.updateApkSize();
        if (!apkName.isEmpty() && apkSize > 0) {
            sb.append("\n").append(activity.getString(R.string.about_update_size,
                    apkName, UpdateChecker.formatSize(apkSize)));
        } else if (!apkName.isEmpty()) {
            sb.append("\n").append(apkName);
        }
        String log = UpdateChecker.cleanChangelog(prefs.updateChangelog());
        sb.append("\n\n").append(log.isEmpty()
                ? activity.getString(R.string.about_update_no_changelog) : log);
        if (prefs.updateApkUrl().isEmpty()) {
            sb.append("\n\n").append(activity.getString(R.string.about_update_no_apk));
        }
        TextView text = new TextView(activity);
        text.setText(sb.toString());
        text.setTextSize(14f);
        text.setLineSpacing(0f, 1.25f);
        text.setTextColor(Themes.color(activity, R.attr.nexText));
        text.setPadding(pad, Math.round(8 * d), pad, Math.round(8 * d));
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(text);
        scroll.setVerticalFadingEdgeEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        int maxH = (int) (activity.getResources().getDisplayMetrics().heightPixels * 0.45f);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, maxH));
        root.addView(scroll);

        progress = new ProgressBar(activity, null,
                android.R.attr.progressBarStyleHorizontal);
        progress.setProgressDrawable(activity.getDrawable(R.drawable.progress_track));
        progress.setMax(100);
        progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.round(6 * d));
        pp.leftMargin = pad;
        pp.rightMargin = pad;
        pp.topMargin = Math.round(10 * d);
        progress.setLayoutParams(pp);
        root.addView(progress);

        status = new TextView(activity);
        status.setTextSize(13f);
        status.setTextColor(Themes.color(activity, R.attr.nexText2));
        status.setPadding(pad, Math.round(6 * d), pad, Math.round(4 * d));
        status.setVisibility(View.GONE);
        root.addView(status);

        AlertDialog.Builder b = new AlertDialog.Builder(activity)
                .setView(root)
                .setNeutralButton(R.string.about_update_open_release,
                        (dlg, w) -> openReleasePage());
        if (!prefs.updateApkUrl().isEmpty() && !apkName.isEmpty()) {
            b.setPositiveButton(R.string.about_update_download, null);
        }
        dialog = b.create();
        dialog.setOnDismissListener(dlg -> stopPolling());
        dialog.show();
        positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (positive != null) {
            positive.setOnClickListener(v -> onPositive());
        }
        refreshState();
    }

    private void openReleasePage() {
        String url = prefs.updateReleaseUrl();
        if (!url.startsWith("https://github.com/")) {
            url = UpdateChecker.RELEASES_PAGE;
        }
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(activity, R.string.about_update_failed_msg,
                    Toast.LENGTH_SHORT).show();
        }
    }

    private File downloadedFile() {
        String name = prefs.updateApkName();
        if (name.isEmpty()) return null;
        File f = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS),
                UpdateChecker.safeFileName(name));
        long size = prefs.updateApkSize();
        return f.isFile() && (size <= 0 || f.length() == size) ? f : null;
    }

    /** M1: filename+size are never enough. The file is installable
     *  only when its package equals this app's package AND its
     *  signing certificate matches the installed app's. */
    private File verifiedFile() {
        File f = downloadedFile();
        if (f == null) return null;
        return SecUtil.verifyUpdateApk(activity, f) == null ? f : null;
    }

    private String refusalReason() {
        File f = downloadedFile();
        return f == null ? null : SecUtil.verifyUpdateApk(activity, f);
    }

    /** Reflect download state: ready to install, downloading with
     *  progress, failed (retry), or ready to download. */
    private void refreshState() {
        if (positive == null) return;
        if (verifiedFile() != null) {
            showInstallReady();
            return;
        }
        String refusal = refusalReason();
        if (refusal != null) {
            showRefused(refusal);
            return;
        }
        long id = prefs.updateDownloadId();
        if (id >= 0 && pollDownload(id)) return;
        progress.setVisibility(View.GONE);
        status.setVisibility(View.GONE);
        positive.setText(R.string.about_update_download);
        positive.setEnabled(true);
    }

    private void showInstallReady() {
        stopPolling();
        progress.setVisibility(View.VISIBLE);
        progress.setProgress(100);
        status.setVisibility(View.VISIBLE);
        status.setText(R.string.about_update_download_complete);
        positive.setText(R.string.about_update_install);
        positive.setEnabled(true);
    }

    /** A downloaded file that fails verification: honest refusal,
     *  Install is never offered; the button deletes the bad file
     *  and downloads again. */
    private void showRefused(String reason) {
        stopPolling();
        progress.setVisibility(View.GONE);
        status.setVisibility(View.VISIBLE);
        status.setText(reason);
        positive.setText(R.string.update_apk_delete_redownload);
        positive.setEnabled(true);
    }

    private void onPositive() {
        if (verifiedFile() != null) {
            install();
        } else if (downloadedFile() != null) {
            // Refused file: delete it, then download fresh.
            try { downloadedFile().delete(); } catch (Exception ignored) {}
            prefs.setUpdateDownloadId(-1);
            startDownload();
        } else {
            startDownload();
        }
    }

    private void startDownload() {
        String url = prefs.updateApkUrl();
        String name = prefs.updateApkName();
        if (url.isEmpty() || name.isEmpty()) return;
        String fileName = UpdateChecker.safeFileName(name);
        try {
            DownloadManager dm = (DownloadManager)
                    activity.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) throw new IllegalStateException("no DownloadManager");
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            req.setTitle(fileName);
            req.setDescription(activity.getString(R.string.about_updates));
            req.setMimeType("application/vnd.android.package-archive");
            req.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS, fileName);
            req.setAllowedOverMetered(true);
            req.setAllowedOverRoaming(true);
            long id = dm.enqueue(req);
            prefs.setUpdateDownloadId(id);
            progress.setVisibility(View.VISIBLE);
            progress.setProgress(0);
            status.setVisibility(View.VISIBLE);
            status.setText(activity.getString(
                    R.string.about_update_downloading, fileName));
            positive.setEnabled(false);
            startPolling();
        } catch (Exception e) {
            NexLog.survived("start update download", e);
            status.setVisibility(View.VISIBLE);
            status.setText(R.string.about_update_download_failed);
            positive.setText(R.string.about_update_download);
            positive.setEnabled(true);
        }
    }

    private void startPolling() {
        if (polling) return;
        polling = true;
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                if (!polling || dialog == null || !dialog.isShowing()) return;
                long id = prefs.updateDownloadId();
                if (id < 0 || !pollDownload(id)) {
                    polling = false;
                    return;
                }
                handler.postDelayed(this, 500);
            }
        }, 500);
    }

    private void stopPolling() {
        polling = false;
        handler.removeCallbacksAndMessages(null);
    }

    /** True while the download is still running (progress shown). */
    private boolean pollDownload(long id) {
        DownloadManager dm = (DownloadManager)
                activity.getSystemService(Context.DOWNLOAD_SERVICE);
        if (dm == null) return false;
        Cursor c = null;
        try {
            c = dm.query(new DownloadManager.Query().setFilterById(id));
            if (c == null || !c.moveToFirst()) return false;
            int st = c.getInt(c.getColumnIndexOrThrow(
                    DownloadManager.COLUMN_STATUS));
            long done = c.getLong(c.getColumnIndexOrThrow(
                    DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
            long total = c.getLong(c.getColumnIndexOrThrow(
                    DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
            if (st == DownloadManager.STATUS_SUCCESSFUL) {
                refreshState(); // verifies before Install is offered
                return false;
            }
            if (st == DownloadManager.STATUS_FAILED) {
                stopPolling();
                progress.setVisibility(View.GONE);
                status.setVisibility(View.VISIBLE);
                status.setText(R.string.about_update_download_failed);
                positive.setText(R.string.about_update_download);
                positive.setEnabled(true);
                return false;
            }
            progress.setVisibility(View.VISIBLE);
            status.setVisibility(View.VISIBLE);
            if (total > 0) {
                int pct = (int) Math.min(100, done * 100 / total);
                progress.setIndeterminate(false);
                progress.setProgress(pct);
                status.setText(activity.getString(
                        R.string.about_update_downloading_progress,
                        pct, UpdateChecker.formatSize(done),
                        UpdateChecker.formatSize(total)));
            } else {
                progress.setIndeterminate(true);
                status.setText(activity.getString(
                        R.string.about_update_downloading,
                        UpdateChecker.safeFileName(prefs.updateApkName())));
            }
            positive.setText(R.string.about_update_download);
            positive.setEnabled(false);
            startPolling();
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            if (c != null) c.close();
        }
    }

    private void install() {
        // Permission first: without it the installer cannot run.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !activity.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(activity, R.string.about_update_install_permission,
                    Toast.LENGTH_LONG).show();
            try {
                Intent ask = new Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName()));
                activity.startActivity(ask);
            } catch (Exception e) {
                NexLog.survived("ask install permission", e);
            }
            return;
        }
        try {
            // Re-verify at install time (the file could have been
            // swapped since the dialog refreshed).
            File f = verifiedFile();
            if (f == null) {
                String reason = refusalReason();
                Toast.makeText(activity, reason == null
                        ? activity.getString(R.string.about_update_install_failed)
                        : reason, Toast.LENGTH_LONG).show();
                refreshState();
                return;
            }
            Uri uri = FileProvider.getUriForFile(activity,
                    ApkInstaller.PROVIDER_AUTHORITY, f);
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(uri,
                    "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(install);
        } catch (Exception e) {
            NexLog.survived("install update", e);
            Toast.makeText(activity, R.string.about_update_install_failed,
                    Toast.LENGTH_LONG).show();
        }
    }
}
