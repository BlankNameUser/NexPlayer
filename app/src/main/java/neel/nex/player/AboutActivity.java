package neel.nex.player;

import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** About screen — 4.1 redesign (docs/DESIGN_SPEC.md §4.19). The version
 *  is still set DYNAMICALLY at runtime (v11 fix 6) from
 *  BuildConfig.VERSION_NAME / VERSION_CODE, so About can never go stale.
 *  Rows: What's new, Check for updates (explains the APK-in-a-folder
 *  update path; no network call), Open-source licenses, Share debug log
 *  (shares a copy of cache/vlc.log after a warning, since the log can
 *  hold logins). */
public class AboutActivity extends ThemedActivity {
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_about);
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        String version = BuildConfig.VERSION_NAME;
        if (version == null || version.isEmpty()) {
            try {
                PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
                version = info.versionName;
            } catch (Exception ignored) {}
        }
        if (version == null || version.isEmpty()) version = "unknown";
        ((TextView) findViewById(R.id.tvVersion)).setText(
                "Version " + version + " (" + BuildConfig.VERSION_CODE + ")");

        row(R.id.rowWhatsNew, R.string.about_whats_new, version,
                v -> info(R.string.about_whats_new, R.string.about_whats_new_text));
        row(R.id.rowUpdates, R.string.about_updates, "",
                v -> info(R.string.about_updates, R.string.about_updates_text));
        row(R.id.rowLicenses, R.string.about_licenses, "",
                v -> info(R.string.about_licenses, R.string.about_licenses_text));
        row(R.id.rowLog, R.string.about_log, logFile().exists() ? "vlc.log" : "",
                v -> shareLog());
    }

    private void row(int id, int label, String value, View.OnClickListener tap) {
        View row = findViewById(id);
        ((TextView) row.findViewById(R.id.rowLabel)).setText(label);
        ((TextView) row.findViewById(R.id.rowValue)).setText(value);
        row.setMinimumHeight(Math.round(52 * getResources().getDisplayMetrics().density));
        row.setOnClickListener(tap);
    }

    private void info(int title, int text) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(text)
                .setPositiveButton(android.R.string.ok, null).show();
    }

    private File logFile() { return new File(getCacheDir(), "vlc.log"); }

    private void shareLog() {
        if (!logFile().exists() || logFile().length() == 0) {
            info(R.string.about_log, R.string.about_log_none);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.about_log)
                .setMessage(R.string.about_log_warn)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.about_log_share, (d, w) -> doShareLog())
                .show();
    }

    private void doShareLog() {
        try {
            File dir = new File(getCacheDir(), "shared-log");
            if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("mkdir");
            File copy = new File(dir, "vlc.log");
            try (InputStream in = new FileInputStream(logFile());
                 OutputStream out = new FileOutputStream(copy)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            Uri uri = FileProvider.getUriForFile(this, ApkInstaller.PROVIDER_AUTHORITY, copy);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.putExtra(Intent.EXTRA_SUBJECT, "NexPlayer debug log");
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, getString(R.string.about_log)));
        } catch (Exception e) {
            NexLog.survived("share vlc.log", e);
            Toast.makeText(this, "Couldn’t share the log", Toast.LENGTH_SHORT).show();
        }
    }
}
