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

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** About screen — 4.1 redesign (docs/DESIGN_SPEC.md §4.19). The version
 *  is still set DYNAMICALLY at runtime (v11 fix 6) from
 *  BuildConfig.VERSION_NAME / VERSION_CODE, so About can never go stale.
 *  Rows: What's new, Check for updates (real check against the GitHub
 *  releases API), Open-source licenses, Share debug log (shares a copy
 *  of cache/vlc.log after a warning, since the log can hold logins;
 *  the shared copy is cleaned up on a later About visit). */
public class AboutActivity extends ThemedActivity {
    private static final String LATEST_RELEASE_API =
            "https://api.github.com/repos/BlankNameUser/NexPlayer/releases/latest";
    private static final String RELEASES_PAGE =
            "https://github.com/BlankNameUser/NexPlayer/releases/latest";

    private String versionName;
    private TextView updateValue;
    private boolean updateChecking = false;
    private String updateAvailableTag;
    private String updateReleaseUrl;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_about);
        cleanupSharedLog();
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        String version = BuildConfig.VERSION_NAME;
        if (version == null || version.isEmpty()) {
            try {
                PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
                version = info.versionName;
            } catch (Exception ignored) {}
        }
        if (version == null || version.isEmpty()) {
            version = getString(R.string.about_version_unknown);
        }
        versionName = version;
        ((TextView) findViewById(R.id.tvVersion)).setText(
                getString(R.string.about_version, version, BuildConfig.VERSION_CODE));

        row(R.id.rowWhatsNew, R.string.about_whats_new, version,
                v -> info(R.string.about_whats_new, R.string.about_whats_new_text));
        View updatesRow = row(R.id.rowUpdates, R.string.about_updates, "",
                v -> onUpdatesTap());
        updateValue = updatesRow.findViewById(R.id.rowValue);
        row(R.id.rowLicenses, R.string.about_licenses, "",
                v -> info(R.string.about_licenses, R.string.about_licenses_text));
        row(R.id.rowLog, R.string.about_log, logFile().exists() ? "vlc.log" : "",
                v -> shareLog());
    }

    private View row(int id, int label, String value, View.OnClickListener tap) {
        View row = findViewById(id);
        ((TextView) row.findViewById(R.id.rowLabel)).setText(label);
        ((TextView) row.findViewById(R.id.rowValue)).setText(value);
        row.setMinimumHeight(Math.round(52 * getResources().getDisplayMetrics().density));
        row.setOnClickListener(tap);
        return row;
    }

    // ------------------------------------------------------------ updates

    private void onUpdatesTap() {
        if (updateAvailableTag != null) {
            // An update is waiting: tap opens the release page.
            String url = updateReleaseUrl != null
                    && updateReleaseUrl.startsWith("https://github.com/")
                    ? updateReleaseUrl : RELEASES_PAGE;
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception e) {
                Toast.makeText(this, R.string.about_update_failed_msg,
                        Toast.LENGTH_SHORT).show();
            }
            return;
        }
        checkForUpdates();
    }

    /** Real update check: GitHub's latest-release API, no auth. */
    private void checkForUpdates() {
        if (updateChecking) return;
        updateChecking = true;
        if (updateValue != null) updateValue.setText(R.string.about_update_checking);
        new Thread(new Runnable() {
            @Override public void run() {
                String tag = null;
                String htmlUrl = null;
                boolean ok = false;
                HttpURLConnection conn = null;
                try {
                    conn = (HttpURLConnection) new URL(LATEST_RELEASE_API).openConnection();
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(8000);
                    conn.setRequestProperty("Accept", "application/vnd.github+json");
                    conn.setRequestProperty("User-Agent", "NexPlayer/" + versionName);
                    if (conn.getResponseCode() == HttpURLConnection.HTTP_OK) {
                        String body = readAll(conn.getInputStream());
                        JSONObject json = new JSONObject(body);
                        tag = json.optString("tag_name", null);
                        htmlUrl = json.optString("html_url", null);
                        ok = tag != null && !tag.trim().isEmpty();
                    }
                } catch (Exception ignored) {
                    ok = false;
                } finally {
                    if (conn != null) conn.disconnect();
                }
                final boolean success = ok;
                final String latestTag = tag == null ? null : tag.trim();
                final String releaseUrl = htmlUrl;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        updateChecking = false;
                        if (isFinishing() || isDestroyed()) return;
                        if (!success) {
                            updateAvailableTag = null;
                            if (updateValue != null) {
                                updateValue.setText(R.string.about_update_failed);
                            }
                            info(R.string.about_updates,
                                    R.string.about_update_failed_msg);
                            return;
                        }
                        if (compareVersions(latestTag, versionName) > 0) {
                            updateAvailableTag = latestTag;
                            updateReleaseUrl = releaseUrl;
                            if (updateValue != null) {
                                updateValue.setText(getString(
                                        R.string.about_update_available, latestTag));
                            }
                            new AlertDialog.Builder(AboutActivity.this)
                                    .setTitle(R.string.about_updates)
                                    .setMessage(getString(
                                            R.string.about_update_available_msg,
                                            latestTag, versionName))
                                    .setNegativeButton(android.R.string.cancel, null)
                                    .setPositiveButton(R.string.about_update_open_release,
                                            (d, w) -> onUpdatesTap())
                                    .show();
                        } else {
                            updateAvailableTag = null;
                            if (updateValue != null) {
                                updateValue.setText(getString(
                                        R.string.about_update_up_to_date, versionName));
                            }
                        }
                    }
                });
            }
        }).start();
    }

    private static String readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        // Release JSON is small; cap the read so a bad response can
        // never balloon memory.
        while ((n = in.read(buf)) > 0 && out.size() < 512 * 1024) {
            out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    /**
     * Numeric version compare: "v4.2" &gt; "4.1.0", "4.10" &gt; "4.9".
     * Leading v stripped, missing parts count as 0, any non-numeric
     * suffix on a part (e.g. "-beta") is ignored.
     */
    static int compareVersions(String a, String b) {
        int[] pa = versionParts(a);
        int[] pb = versionParts(b);
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int x = i < pa.length ? pa[i] : 0;
            int y = i < pb.length ? pb[i] : 0;
            if (x != y) return x < y ? -1 : 1;
        }
        return 0;
    }

    private static int[] versionParts(String v) {
        if (v == null) return new int[0];
        String s = v.trim();
        if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1);
        String[] raw = s.split("[.\\-_+]");
        int[] parts = new int[raw.length];
        for (int i = 0; i < raw.length; i++) {
            int value = 0;
            for (int j = 0; j < raw[i].length(); j++) {
                char c = raw[i].charAt(j);
                if (c < '0' || c > '9') break;
                value = value * 10 + (c - '0');
            }
            parts[i] = value;
        }
        return parts;
    }

    private void info(int title, int text) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(text)
                .setPositiveButton(android.R.string.ok, null).show();
    }

    private File logFile() { return new File(getCacheDir(), "vlc.log"); }

    private File sharedLogDir() { return new File(getCacheDir(), "shared-log"); }

    /**
     * Delete the shared-log copy left behind by an earlier share.
     * Done on About entry, and only once the copy is over an hour
     * old: the receiving app may read the file long after the
     * chooser returns (e.g. a mail compose reads the attachment at
     * send time), so deleting the moment the chooser closes could
     * break the share. The copy also never accumulates — every
     * share replaces the same single file.
     */
    private void cleanupSharedLog() {
        try {
            File dir = sharedLogDir();
            File[] copies = dir.listFiles();
            if (copies == null) return;
            long cutoff = System.currentTimeMillis() - 60L * 60L * 1000L;
            for (File copy : copies) {
                if (copy.isFile() && copy.lastModified() < cutoff) {
                    copy.delete();
                }
            }
        } catch (Exception ignored) {}
    }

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
            File dir = sharedLogDir();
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
            send.putExtra(Intent.EXTRA_SUBJECT, getString(R.string.about_log_subject));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, getString(R.string.about_log)));
        } catch (Exception e) {
            NexLog.survived("share vlc.log", e);
            Toast.makeText(this, R.string.about_log_share_failed, Toast.LENGTH_SHORT).show();
        }
    }
}
