package neel.nex.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Log;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.SocketTimeoutException;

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
public class ApkInstaller  extends ApkPromptChunk {
    @SuppressWarnings("deprecation") // getPackageArchiveInfo(String, int) still works on all API levels
    protected static void downloadAndInstall(final Activity activity, final MediaItem item,
                                           final String user, final String pass,
                                           final SmbClient smb, final boolean preferPublic) {
        // v2.0: a local file needs no login at all — it is copied
        // straight off the disk (see the copy thread below).
        final boolean localFile = isLocalFile(item);
        final Creds creds = localFile ? null : resolveCreds(activity, item.uri, user, pass);
        // v1.5: if a stat variant worked, download with that host +
        // login; otherwise the listed URI + resolved login.
        final String dlUri;
        final String dlUser;
        final String dlPass;
        if (localFile) {
            dlUri = item.uri;
            dlUser = "";
            dlPass = "";
            diag("Download: local file, no server login needed");
        } else if (workingVariantUri != null) {
            dlUri = workingVariantUri;
            dlUser = workingVariantUser;
            dlPass = workingVariantPass;
            diag("Download: using working variant " + workingVariantLabel
                    + " (host " + uriParts(dlUri)[0] + ")");
            // Copied to locals above: the static login is done.
            workingVariantUri = null;
            workingVariantUser = "";
            workingVariantPass = "";
            workingVariantLabel = "";
        } else if (creds != null) {
            dlUri = item.uri;
            dlUser = creds.user;
            dlPass = creds.pass;
            diag("Download: using listed URI, login " + creds.source);
        } else {
            dlUri = null;
            dlUser = "";
            dlPass = "";
        }
        if (!localFile && creds == null && dlUri == null) {
            // No login on file anywhere. BrowserActivity normally asks
            // to sign in before reaching here (pendingApkItem); this
            // is the safety net — a plain-words dialog, never a
            // generic "could not download" toast for a login problem.
            new AlertDialog.Builder(activity)
                    .setTitle(R.string.apk_install_signin_title)
                    .setMessage(R.string.apk_install_signin_msg)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }
        final ProgressDialog progress = new ProgressDialog(activity);
        progress.setMessage(activity.getString(R.string.apk_install_downloading)
                + " " + item.name + "…");
        progress.setIndeterminate(true);
        progress.setCancelable(false);
        progress.show();
        new Thread(new Runnable() {
            @Override public void run() {
                String error = null;
                Uri installUri = null;
                File staging = null;
                try {
                    // v2.0: a local file is read straight off the
                    // disk; an SMB file comes through JCIFS as before.
                    final InputStream in;
                    if (localFile) {
                        in = new FileInputStream(new File(dlUri));
                    } else {
                        SmbFile src = smb.openFile(dlUri, dlUser, dlPass);
                        in = src.getInputStream();
                    }
                    try {
                        File dir = stagingDir(activity);
                        if (dir == null) {
                            throw new java.io.IOException("no writable download folder");
                        }
                        diag("Staging folder: " + dir.getAbsolutePath());
                        if (!dir.mkdirs() && !dir.isDirectory()) {
                            throw new java.io.IOException("cannot create download folder");
                        }
                        // One stale file per name at most — clear old
                        // downloads so a failed run never leaves junk.
                        File[] old = dir.listFiles();
                        if (old != null) {
                            for (File o : old) { try { o.delete(); } catch (Exception ignored) {} }
                        }
                        String safe = item.name.replaceAll("[^A-Za-z0-9._-]", "_");
                        if (!safe.toLowerCase(java.util.Locale.US).endsWith(".apk")) {
                            safe += ".apk";
                        }
                        staging = new File(dir, safe);
                        FileOutputStream out = new FileOutputStream(staging);
                        try {
                            byte[] buf = new byte[DOWNLOAD_BUFFER_SIZE];
                            int n;
                            while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
                        } finally {
                            out.close();
                        }
                    } finally {
                        in.close();
                    }
                    if (staging.length() <= 0) {
                        throw new java.io.IOException("empty file");
                    }
                    PackageInfo info = activity.getPackageManager()
                            .getPackageArchiveInfo(staging.getAbsolutePath(), 0);
                    if (info == null) {
                        throw new java.io.IOException("not a valid APK");
                    }
                    // Staging file is a valid APK. v3.4: the installer
                    // ALWAYS opens the private staging copy (app cache,
                    // no other app can write it). The public Downloads
                    // copy (Android 10+) is still made for the user to
                    // keep, but it is never what gets installed —
                    // another app with storage access could swap it
                    // between the save and the install.
                    boolean published = false;
                    if (preferPublic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        published = publishToDownloads(activity, staging) != null;
                    }
                    installUri = FileProvider.getUriForFile(activity,
                            PROVIDER_AUTHORITY, staging);
                    String dest = published ? "private cache + public Downloads copy" : "private cache";
                    Log.i(TAG, "APK downloaded: " + item.name + " (" + dest + ")");
                } catch (Exception e) {
                    Log.e(TAG, "APK download failed for " + item.name + ": " + errText(e));
                    // v1.5: the download failed — record it and show
                    // the diagnostics on the TV, not just a toast.
                    diag("Download: FAILED — " + errText(e));
                    diagStep = "download";
                    diagError = errText(e);
                    error = classifyError(activity, e);
                    if (staging != null) { try { staging.delete(); } catch (Exception ignored) {} }
                    installUri = null;
                }
                final String fError = error;
                final Uri fUri = installUri;
                activity.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        try { progress.dismiss(); } catch (Exception ignored) {}
                        if (activity.isFinishing()) return;
                        if (fError != null) {
                            Toast.makeText(activity, fError, Toast.LENGTH_SHORT).show();
                            // v1.5: on-screen diagnostics — the TV
                            // tells Neel what failed, no logcat needed.
                            // (SMB only — a local file has no JCIFS
                            // diagnostics to show.)
                            if (!localFile) {
                                showDiagDialog(activity,
                                        buildDiagText(activity, item, diagStep, diagError), smb);
                            }
                            return;
                        }
                        launchInstaller(activity, fUri);
                    }
                });
            }
        }).start();
    }

    /** Staging dir. v3.4: the app's INTERNAL cache first — truly
     *  private on every Android version. (The external app dir used
     *  since v1.4 is writable by other apps with storage permission
     *  on Android 10 and older, so a staged APK could be swapped
     *  before install.) The external dir is only the fallback. Both
     *  are served to the installer by the FileProvider. */
    protected static File stagingDir(Activity activity) {
        try {
            File cache = activity.getCacheDir();
            if (cache != null) return new File(cache, "apk-install");
        } catch (Exception ignored) {}
        try {
            File ext = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (ext != null) return new File(ext, "apk-install");
        } catch (Exception ignored) {}
        return null;
    }

    /** Copy a validated APK into the public Downloads folder
     *  (MediaStore, Android 10+ — no storage permission needed for
     *  the app's own file). Returns the content URI, or null. */
    protected static Uri publishToDownloads(Activity activity, File apkFile) {
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, apkFile.getName());
            values.put(MediaStore.MediaColumns.MIME_TYPE,
                    "application/vnd.android.package-archive");
            values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS);
            ContentResolver resolver = activity.getContentResolver();
            Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) return null;
            OutputStream out = resolver.openOutputStream(uri);
            if (out == null) return null;
            FileInputStream in = new FileInputStream(apkFile);
            try {
                byte[] buf = new byte[DOWNLOAD_BUFFER_SIZE];
                int n;
                while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
            } finally {
                in.close();
                out.close();
            }
            return uri;
        } catch (Exception e) {
            Log.w(TAG, "publish to Downloads failed: "
                    + e.getClass().getSimpleName() + ": " + e.getMessage());
            return null;
        }
    }

    /** v1.4: the REAL reason, not "Could not download this file".
     *  Classified from the exception — never from a guess. */
    protected static String classifyError(Activity activity, Exception e) {
        String msg = e.getMessage() == null ? "" : e.getMessage();
        String low = msg.toLowerCase(java.util.Locale.US);
        String cls = e.getClass().getSimpleName();
        if ("not a valid APK".equals(e.getMessage())) {
            return activity.getString(R.string.apk_install_not_valid);
        }
        if ("SmbAuthException".equals(cls)
                || low.contains("logon failure") || low.contains("logon_failure")
                || low.contains("access is denied") || low.contains("access denied")
                || low.contains("nt_status_logon_failure") || low.contains("0xc000006d")
                || low.contains("0xc000006a")) {
            return activity.getString(R.string.apk_install_auth_failed);
        }
        if (e instanceof FileNotFoundException
                || low.contains("object_name_not_found") || low.contains("0xc0000034")
                || low.contains("no such file") || low.contains("not found")) {
            return activity.getString(R.string.apk_install_not_found);
        }
        if (e instanceof SecurityException || low.contains("permission")) {
            return activity.getString(R.string.apk_install_no_permission);
        }
        if (e instanceof InterruptedIOException || e instanceof SocketTimeoutException
                || low.contains("timed out") || low.contains("interrupted")
                || low.contains("connection reset") || low.contains("broken pipe")) {
            return activity.getString(R.string.apk_install_interrupted);
        }
        return activity.getString(R.string.apk_install_download_failed);
    }

    /** Step 5: the system installer takes it from here. */
    protected static void launchInstaller(Activity activity, Uri apkUri) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(apkUri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(i);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, R.string.apk_install_no_installer,
                    Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Log.e(TAG, "launch installer failed: "
                    + e.getClass().getSimpleName() + ": " + e.getMessage());
            Toast.makeText(activity, R.string.apk_install_download_failed,
                    Toast.LENGTH_SHORT).show();
        }
    }
}
