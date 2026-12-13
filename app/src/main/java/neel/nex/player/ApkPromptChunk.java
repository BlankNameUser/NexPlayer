package neel.nex.player;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Log;
import android.widget.Toast;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import java.io.File;

import jcifs.smb.SmbFile;

/**
 * v1.2: install an APK found in an SMB folder — so updating the app
 * on the TV is just "drop the APK in the share, tap it".
 *
 * Flow, all user-initiated, nothing silent:
 *  1. Tap an .apk row -> confirm dialog (name + size). Never installs
 *     without the tap + the confirm.
 *  2. "Install unknown apps" check: if NexPlayer is not allowed yet,
 *     explain in plain words and offer the system Settings screen
 *     (ACTION_MANAGE_UNKNOWN_APP_SOURCES for this package). The user
 *     allows it there, comes back, taps the APK again.
 *  3. Storage permission (only where the download path needs one):
 *     on Android 8 and below, writing the public Downloads folder
 *     needs WRITE_EXTERNAL_STORAGE — it is asked for first, in plain
 *     words, and a denial just falls back to the app-private
 *     Downloads dir (no permission needed there). Android 10+
 *     needs no storage permission for its own Downloads file.
 *     MANAGE_EXTERNAL_STORAGE / all-files access is never requested
 *     for this — the download does not need it.
 *  4. Download: the APK is copied from the share to the TV's
 *     internal storage FIRST (never installed from the SMB stream):
 *     a staging file in the app-private Downloads dir, sanity-checked
 *     (non-empty + PackageManager can read it as an APK), then copied
 *     into the public Downloads folder (MediaStore, Android 10+),
 *     and the system installer opens that copy. If the public copy
 *     fails, the installer opens the staging file instead. A
 *     "Downloading…" dialog shows meanwhile; the UI thread is never
 *     blocked.
 *  5. The copy is handed to Android's own installer via ACTION_VIEW
 *     + application/vnd.android.package-archive (MediaStore content
 *     URI, or a FileProvider URI for the staging file). NexPlayer
 *     never installs anything itself.
 *  6. Any failure shows the REAL reason (sign-in rejected / file
 *     gone / permission denied / download interrupted / not a valid
 *     APK) as a short toast, and stays in the folder — no crash, no
 *     lost position.
 *
 * v1.4 root cause (the v1.3-on-Haier failure): browsing works while
 * the download fails because the two engines keep SEPARATE logins.
 * libVLC keeps a successful login in its own keystore (VlcSmb
 * postLogin store=true), so a folder browses fine while
 * BrowserActivity's smbUser/smbPass are still empty — and JCIFS
 * then downloads as guest, which the router refuses. The confirm
 * dialog showed "Size: Unknown" for the same reason (the JCIFS stat
 * failed too). Fix: resolve the login before ANY JCIFS call — passed
 * credentials first, then the saved login for this host in Prefs —
 * and if there is no login on file at all, BrowserActivity asks the
 * user to sign in BEFORE downloading (pendingApkItem), instead of
 * failing with a generic toast.
 *
 * v1.5: that v1.4 fix did NOT change the symptom on the Haier —
 * "Size: Unknown" and the same download failure, and Neel cannot
 * get logcat from the TV. So v1.5 is a DIAGNOSTIC build: it does
 * not guess again. When the stat or the download fails it shows
 * the real failure ON THE TV SCREEN (exception, host/share/path,
 * which login was used and where it came from, whether a saved
 * login exists, the JCIFS config, and the outcome of trying the
 * likely variants: host as listed, host by IP, guest), and writes
 * the same text to Downloads/NexPlayer-apk-diagnostics.txt. A
 * variant that merely lists never installs anything — only a
 * fully downloaded, validated APK reaches the installer.
 */
/** Chunk of ApkInstaller — split for size only; behavior identical to the
 *  original single file. See ApkInstaller for the assembled class. */
abstract class ApkPromptChunk extends ApkDiagChunk {
    public static void promptInstall(final Activity activity, final MediaItem item,
                                     final String user, final String pass,
                                     final SmbClient smb) {
        if (activity == null || activity.isFinishing() || item == null) return;
        // v1.5: fresh diagnostics for this attempt.
        diagLines.setLength(0);
        diagStep = "";
        diagError = "";
        workingVariantUri = null;
        workingVariantUser = "";
        workingVariantPass = "";
        workingVariantLabel = "";
        final Creds creds = resolveCreds(activity, item.uri, user, pass);
        final String[] parts = uriParts(item.uri);
        diag("Login for this file: user '" + (creds == null ? "(none)" : creds.user)
                + "', source: " + (creds == null ? "none on file" : creds.source));
        // v1.7: the JCIFS-context line is NOT written here anymore.
        // The context now starts on a background thread, so at this
        // point (UI thread, before the stat runs) it may legitimately
        // still be starting — an eager "failed to start" here would
        // be wrong. The line is written in the background stat
        // thread below, after the stat/probes have waited for the
        // context, using the short one-line summary
        // (smb.contextStateLine()). The full exception text goes
        // only to the Downloads diagnostics file (see
        // showDiagDialog).
        boolean savedFound = false;
        try { savedFound = new Prefs(activity).credsFor(parts[0]) != null; } catch (Exception ignored) {}
        diag("Saved login for host '" + parts[0] + "': " + (savedFound ? "yes" : "no"));
        diag("Folder listing via JCIFS (.apk merge): "
                + (smb.lastApkMergeError == null || smb.lastApkMergeError.isEmpty()
                        ? (smb.lastApkMergeInfo == null || smb.lastApkMergeInfo.isEmpty()
                                ? "OK" : smb.lastApkMergeInfo)
                        : "FAILED — " + smb.lastApkMergeError));
        new Thread(new Runnable() {
            @Override public void run() {
                long size = item.size;
                if (size <= 0) {
                    // v2.0: a local file (internal storage / USB) is
                    // statted straight off the disk — no server, no
                    // login, no JCIFS, no variant probes.
                    if (isLocalFile(item)) {
                        try {
                            size = new File(item.uri).length();
                        } catch (Exception e) {
                            diag("Size check (local file): FAILED — " + errText(e));
                            Log.w(TAG, "APK stat failed for " + item.name + ": " + errText(e));
                        }
                    } else if (creds != null) {
                        try {
                            SmbFile f = smb.openFile(item.uri, creds.user, creds.pass);
                            size = f.length();
                        } catch (Exception e) {
                            // v1.4: was silently swallowed — this is
                            // exactly the "Size: Unknown" the v1.3
                            // video showed. v1.5: recorded for the
                            // on-screen diagnostics (class + message
                            // only — JCIFS messages never contain the
                            // password).
                            diag("Size check (as listed, login " + creds.source + "): FAILED — " + errText(e));
                            Log.w(TAG, "APK stat failed for " + item.name + ": " + errText(e));
                        }
                    } else {
                        diag("Size check: skipped — no login on file");
                    }
                    if (size <= 0 && !isLocalFile(item)) {
                        // v1.5: the direct stat failed — try the likely
                        // variants and record each outcome.
                        long probed = probeVariants(activity, item, creds, smb);
                        if (probed > 0) size = probed;
                    }
                }
                // v1.7: the context line, written here (background
                // thread) now that the stat/probes have waited for
                // the background construction — so it reports the
                // FINAL state (started / failed), never "still
                // starting". Short one-line form only; the full
                // exception text lives in the diagnostics file.
                diag(smb.contextStateLine());
                final long fSize = size;
                final boolean statFailed = size <= 0;
                if (statFailed) {
                    diagStep = "size check (stat)";
                    diagError = "all variants failed — see below";
                }
                activity.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (activity.isFinishing()) return;
                        String sizeText = fSize > 0
                                ? MediaItem.formatSize(fSize) : "Unknown";
                        AlertDialog.Builder b = new AlertDialog.Builder(activity)
                                .setTitle("Install " + item.name + "?")
                                .setMessage("File: " + item.name
                                        + "\nSize: " + sizeText
                                        + "\n\nThis opens the Android installer. "
                                        + "NexPlayer will not install anything by itself.")
                                .setPositiveButton(R.string.apk_install_install,
                                        new DialogInterface.OnClickListener() {
                                    @Override public void onClick(DialogInterface d, int which) {
                                        checkPermissionAndDownload(activity, item,
                                                creds == null ? "" : creds.user,
                                                creds == null ? "" : creds.pass, smb);
                                    }
                                })
                                .setNegativeButton(android.R.string.cancel, null);
                        if (statFailed && !isLocalFile(item)) {
                            // v1.5: the size check failed — offer the
                            // diagnostics on the spot, before any
                            // download is attempted. (SMB only — a
                            // local file has no JCIFS diagnostics.)
                            b.setNeutralButton(R.string.apk_diag_details,
                                    new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int which) {
                                    showDiagDialog(activity,
                                            buildDiagText(activity, item, diagStep, diagError), smb);
                                }
                            });
                        }
                        b.show();
                    }
                });
            }
        }).start();
    }

    /** Step 2: "Install unknown apps" gate, then step 3 (download). */
    protected static void checkPermissionAndDownload(final Activity activity, final MediaItem item,
                                                   final String user, final String pass,
                                                   final SmbClient smb) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !activity.getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(activity)
                    .setTitle(R.string.apk_install_allow_title)
                    .setMessage(R.string.apk_install_allow_msg)
                    .setPositiveButton(R.string.apk_install_open_settings,
                            new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int which) {
                            Intent i = new Intent(
                                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + activity.getPackageName()));
                            try { activity.startActivity(i); }
                            catch (ActivityNotFoundException e) {
                                Toast.makeText(activity,
                                        "Could not open Settings on this device.",
                                        Toast.LENGTH_SHORT).show();
                            }
                        }
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return;
        }
        // Step 3: storage permission — only where the download path
        // needs one. Android 10+ (MediaStore, own file): none.
        // Android 8 and below (public Downloads folder): ask first,
        // in plain words. A denial does NOT block the install — the
        // download falls back to the app-private Downloads dir,
        // which needs no permission at all.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                && ContextCompat.checkSelfPermission(activity,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        != PackageManager.PERMISSION_GRANTED) {
            pendingItem = item;
            pendingUser = user;
            pendingPass = pass;
            pendingSmb = smb;
            new AlertDialog.Builder(activity)
                    .setTitle(R.string.apk_install_storage_title)
                    .setMessage(R.string.apk_install_storage_msg)
                    .setPositiveButton(R.string.apk_install_storage_allow,
                            new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int which) {
                            ActivityCompat.requestPermissions(activity,
                                    new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},
                                    REQUEST_WRITE_STORAGE);
                        }
                    })
                    .setNegativeButton(android.R.string.cancel,
                            new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int which) {
                            // No permission, no problem: download into
                            // the app-private Downloads dir instead.
                            MediaItem it = pendingItem;
                            String u = pendingUser, p = pendingPass;
                            SmbClient s = pendingSmb;
                            clearPending();
                            if (it != null) ApkInstaller.downloadAndInstall(activity, it, u, p, s, false);
                        }
                    })
                    .show();
            return;
        }
        ApkInstaller.downloadAndInstall(activity, item, user, pass, smb, true);
    }

    /** Result of the storage-permission ask. Called from
     *  BrowserActivity.onRequestPermissionsResult. Granted: the
     *  download continues into the public Downloads folder. Denied:
     *  it goes ahead into the app-private Downloads dir instead. */
    public static void onStoragePermissionResult(Activity activity, int requestCode,
                                                 int[] grantResults) {
        if (requestCode != REQUEST_WRITE_STORAGE || pendingItem == null) return;
        MediaItem it = pendingItem;
        String u = pendingUser, p = pendingPass;
        SmbClient s = pendingSmb;
        clearPending();
        boolean granted = grantResults != null && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (activity == null || activity.isFinishing() || it == null) return;
        ApkInstaller.downloadAndInstall(activity, it, u, p, s, granted);
    }

    protected static void clearPending() {
        pendingItem = null;
        pendingUser = "";
        pendingPass = "";
        pendingSmb = null;
    }

    /** Steps 4–5: copy from the share to internal storage, sanity-check,
     *  copy into the public Downloads folder, hand to the system
     *  installer. Runs the copy off the UI thread. */
}
