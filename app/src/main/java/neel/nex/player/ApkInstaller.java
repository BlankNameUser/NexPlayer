package neel.nex.player;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Log;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;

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
public final class ApkInstaller {
    private static final String TAG = "ApkInstaller";
    /** Must match the FileProvider authority in AndroidManifest.xml. */
    public static final String PROVIDER_AUTHORITY = "neel.nex.player.fileprovider";
    /** Runtime storage-permission request code (Android 8 and below). */
    public static final int REQUEST_WRITE_STORAGE = 1401;

    /** v2.5.3: stream buffer for the APK download + MediaStore copy,
     *  64 KB (the v2.5.1 256 KB is reverted with the JCIFS uncap —
     *  see SmbClient: the SMB layer chunks every request to ~64 KB
     *  anyway, and a bigger Java buffer buys nothing. The read path
     *  was never broken by the Java buffer size — SmbFileInputStream
     *  chunks reads internally — but the known-good 2.5 value is
     *  restored. One bounded 64 KB array; the APK is never loaded
     *  into RAM. */
    private static final int DOWNLOAD_BUFFER_SIZE = 64 * 1024;

    /** Pending download while the storage permission is being asked
     *  for (Android 8 and below only). No Activity is held here —
     *  the activity that gets the result supplies itself. */
    private static MediaItem pendingItem;
    private static String pendingUser = "";
    private static String pendingPass = "";
    private static SmbClient pendingSmb;

    /** v1.5 diagnostic state for the current APK attempt. Reset at
     *  the start of promptInstall; the on-screen dialog and the
     *  diagnostics file are built from it. No password is ever
     *  stored here — only the username and where it came from. */
    private static final StringBuilder diagLines = new StringBuilder();
    private static String diagStep = "";
    private static String diagError = "";
    /** First variant whose stat worked (host + login), so the
     *  download can use it. Null when no variant worked. */
    private static String workingVariantUri = null;
    private static String workingVariantUser = "";
    private static String workingVariantPass = "";
    private static String workingVariantLabel = "";

    /** v1.5: a login plus where it came from — the diagnosis needs
     *  the source, not just the values. */
    private static final class Creds {
        final String user;
        final String pass;
        final String source;
        Creds(String u, String p, String s) { user = u; pass = p; source = s; }
    }

    private ApkInstaller() {}

    /** 4.5.0: forget a server — drop any pending/working-variant
     *  APK state (item, login, diagnostics) belonging to it, so a
     *  forgotten login cannot be reused by a later install step.
     *  Other hosts' state is untouched. */
    static void purgeHostMemory(java.util.Set<String> normalizedHosts) {
        boolean hit = false;
        if (pendingItem != null
                && DataWipe.keyMatchesHosts(pendingItem.uri, normalizedHosts)) {
            pendingItem = null;
            pendingUser = "";
            pendingPass = "";
            pendingSmb = null;
            hit = true;
        }
        if (workingVariantUri != null
                && DataWipe.keyMatchesHosts(workingVariantUri, normalizedHosts)) {
            workingVariantUri = null;
            workingVariantUser = "";
            workingVariantPass = "";
            workingVariantLabel = "";
            hit = true;
        }
        if (hit) {
            diagLines.setLength(0);
            diagStep = "";
            diagError = "";
        }
    }

    /** v2.0: a local file (internal storage or a USB volume) — not
     *  an smb:// URI. Local APKs need no server, no login and no
     *  JCIFS: the file is read straight off the disk. */
    private static boolean isLocalFile(MediaItem item) {
        return item != null && item.uri != null && !item.uri.startsWith("smb://");
    }

    /** v1.5: one diagnostics line. Never call with a password. */
    private static void diag(String line) {
        diagLines.append(line).append('\n');
    }

    /** v1.5: "Class: message" for an exception (message may be null). */
    private static String errText(Exception e) {
        String m = e.getMessage();
        return e.getClass().getSimpleName() + (m == null ? "" : ": " + m);
    }

    /** v1.5: split a smb:// URI (credentials stripped) into
     *  [host, share, path]. Never contains a password. */
    private static String[] uriParts(String uri) {
        String[] out = new String[]{"", "", ""};
        try {
            String rest = SmbClient.stripCredentials(uri).substring("smb://".length());
            int slash = rest.indexOf('/');
            if (slash < 0) { out[0] = rest; return out; }
            out[0] = rest.substring(0, slash);
            String after = rest.substring(slash + 1);
            int slash2 = after.indexOf('/');
            if (slash2 < 0) { out[1] = after; return out; }
            out[1] = after.substring(0, slash2);
            out[2] = "/" + after.substring(slash2 + 1);
        } catch (Exception ignored) {}
        return out;
    }

    /** v1.5: host names with a saved login in Prefs (names only —
     *  never usernames or passwords). */
    private static String savedHosts(Activity activity) {
        try {
            List<String> hosts = new ArrayList<>(new Prefs(activity).savedHosts());
            java.util.Collections.sort(hosts);
            if (hosts.isEmpty()) return "(none)";
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < hosts.size(); i++) {
                if (i > 0) b.append(", ");
                b.append(hosts.get(i));
            }
            return b.toString();
        } catch (Exception ignored) {
            return "(unknown)";
        }
    }

    /** v1.5: the full diagnostics text for the dialog + file. */
    private static String buildDiagText(Activity activity, MediaItem item,
                                        String step, String error) {
        String[] parts = uriParts(item.uri);
        StringBuilder b = new StringBuilder();
        b.append("NexPlayer ").append(BuildConfig.VERSION_NAME)
                .append(" (code ").append(BuildConfig.VERSION_CODE).append(")")
                .append(" — Android API ").append(Build.VERSION.SDK_INT).append('\n');
        b.append("Step that failed: ").append(step).append('\n');
        b.append("File: ").append(item.name).append('\n');
        b.append("Host: ").append(parts[0]).append('\n');
        b.append("Share: ").append(parts[1]).append('\n');
        b.append("Path: ").append(parts[2]).append('\n');
        if (error != null && !error.isEmpty()) b.append("Error: ").append(error).append('\n');
        b.append('\n').append(diagLines.toString());
        b.append("\nSaved servers in Prefs: ").append(savedHosts(activity)).append('\n');
        boolean preferSmb1 = false;
        try { preferSmb1 = new Prefs(activity).preferSmb1(); } catch (Exception ignored) {}
        b.append("JCIFS: ").append(SmbClient.jcifsConfigSummary(preferSmb1)).append('\n');
        b.append("\nNo password is shown here or saved anywhere.\n");
        b.append("Photo this screen, or open Downloads/NexPlayer-apk-diagnostics.txt\n");
        return b.toString();
    }

    /** v1.5: show the diagnostics on the TV — scrollable, D-pad
     *  usable, one OK button. Safe to call from any thread.
     *  v1.7: the DIALOG shows the SHORT text (it must fit a TV
     *  screen — Neel: the v1.6 dialog was "much big error"); the
     *  FILE gets the full text plus the complete JCIFS
     *  construction detail (frames + cause) when the context
     *  never started. */
    private static void showDiagDialog(final Activity activity, final String text,
                                       final SmbClient smb) {
        String fileText = text;
        if (smb != null && !smb.jcifsStarted()
                && smb.contextStartError() != null && !smb.contextStartError().isEmpty()) {
            fileText = text + "\n--- Full JCIFS construction detail ---\n"
                    + smb.contextStartError() + "\n";
        }
        writeDiagFile(activity, fileText);
        activity.runOnUiThread(new Runnable() {
            @Override public void run() {
                if (activity.isFinishing()) return;
                ScrollView scroll = new ScrollView(activity);
                TextView tv = new TextView(activity);
                tv.setText(text);
                tv.setTypeface(Typeface.MONOSPACE);
                tv.setTextSize(13);
                int pad = (int) (16 * activity.getResources().getDisplayMetrics().density);
                tv.setPadding(pad, pad, pad, pad);
                scroll.addView(tv);
                scroll.setFocusable(true);
                new AlertDialog.Builder(activity)
                        .setTitle(R.string.apk_diag_title)
                        .setView(scroll)
                        .setPositiveButton(android.R.string.ok, null)
                        .show();
            }
        });
    }

    /** v1.5: the same diagnostics as a plain-text file in the public
     *  Downloads folder (overwritten on each attempt). Falls back to
     *  the app-private Downloads dir. No passwords in it. */
    private static void writeDiagFile(Activity activity, String text) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentResolver resolver = activity.getContentResolver();
                Uri collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
                // Delete any previous diagnostics file with this name,
                // so the file always holds the latest attempt.
                try {
                    Cursor c = resolver.query(collection,
                            new String[]{MediaStore.MediaColumns._ID},
                            MediaStore.MediaColumns.DISPLAY_NAME + "=?",
                            new String[]{"NexPlayer-apk-diagnostics.txt"}, null);
                    if (c != null) {
                        try {
                            while (c.moveToNext()) {
                                long id = c.getLong(0);
                                resolver.delete(ContentUris.withAppendedId(collection, id),
                                        null, null);
                            }
                        } finally { c.close(); }
                    }
                } catch (Exception ignored) {}
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME,
                        "NexPlayer-apk-diagnostics.txt");
                values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
                values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS);
                Uri uri = resolver.insert(collection, values);
                if (uri != null) {
                    OutputStream out = resolver.openOutputStream(uri);
                    if (out != null) {
                        try { out.write(text.getBytes("UTF-8")); } finally { out.close(); }
                        return;
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "diag file to public Downloads failed: " + errText(e));
        }
        try {
            File dir = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (dir != null) {
                File f = new File(dir, "NexPlayer-apk-diagnostics.txt");
                FileOutputStream out = new FileOutputStream(f);
                try { out.write(text.getBytes("UTF-8")); } finally { out.close(); }
            }
        } catch (Exception ignored) {}
    }

    /** v1.5: when the direct stat fails, try the likely variants and
     *  record each outcome. Returns the size from the first variant
     *  that works (>0), or -1. A working variant is remembered so the
     *  download can use the same host + login — but only a fully
     *  downloaded, validated APK ever reaches the installer. */
    private static long probeVariants(Activity activity, MediaItem item,
                                      Creds creds, SmbClient smb) {
        String cleanUri = SmbClient.stripCredentials(item.uri);
        String[] parts = uriParts(item.uri);
        String host = parts[0];
        // (a) Host as listed, with the resolved login.
        if (creds != null) {
            try {
                SmbFile f = smb.openFile(cleanUri, creds.user, creds.pass);
                long len = f.length();
                if (len > 0) {
                    diag("Variant A — host as listed (" + host + "), login " + creds.source + ": OK, size " + len);
                    rememberVariant(cleanUri, creds.user, creds.pass, "A");
                    return len;
                }
                diag("Variant A — host as listed (" + host + "), login " + creds.source + ": length 0");
            } catch (Exception e) {
                diag("Variant A — host as listed (" + host + "), login " + creds.source + ": FAILED — " + errText(e));
            }
        } else {
            diag("Variant A — skipped (no login on file)");
        }
        // (b) Host replaced by its IP address.
        String ip = null;
        try { ip = smb.resolveHostToIp(host); } catch (Exception ignored) {}
        if (ip != null && !ip.equals(host)) {
            String ipUri = "smb://" + ip + cleanUri.substring(("smb://" + host).length());
            if (creds != null) {
                try {
                    SmbFile f = smb.openFile(ipUri, creds.user, creds.pass);
                    long len = f.length();
                    if (len > 0) {
                        diag("Variant B — host by IP (" + ip + "), login " + creds.source + ": OK, size " + len);
                        rememberVariant(ipUri, creds.user, creds.pass, "B");
                        return len;
                    }
                    diag("Variant B — host by IP (" + ip + "), login " + creds.source + ": length 0");
                } catch (Exception e) {
                    diag("Variant B — host by IP (" + ip + "), login " + creds.source + ": FAILED — " + errText(e));
                }
            } else {
                diag("Variant B — skipped (no login on file)");
            }
        } else if (ip != null) {
            diag("Variant B — skipped (host is already an IP)");
        } else {
            diag("Variant B — skipped (host name did not resolve to an IP)");
        }
        // (c) Guest — only to record whether the share answers at all.
        try {
            SmbFile f = smb.openFile(cleanUri, "", "");
            long len = f.length();
            if (len > 0) {
                diag("Variant C — guest (no login): OK, size " + len);
                rememberVariant(cleanUri, "", "", "C");
                return len;
            }
            diag("Variant C — guest (no login): length 0");
        } catch (Exception e) {
            diag("Variant C — guest (no login): FAILED — " + errText(e));
        }
        return -1;
    }

    private static void rememberVariant(String uri, String user, String pass, String label) {
        workingVariantUri = uri;
        workingVariantUser = user;
        workingVariantPass = pass;
        workingVariantLabel = label;
    }

    /** v1.4: the login to use for a JCIFS call on this file. Passed
     *  credentials first (the folder was opened with them); then the
     *  saved login for this host in Prefs — the case the v1.3 video
     *  proved: browsing worked via libVLC's keystore while the
     *  activity's fields were empty. Returns null when no login is
     *  on file anywhere (caller must ask the user to sign in).
     *  v1.5: also reports WHERE the login came from, for the
     *  diagnostics. */
    private static Creds resolveCreds(Activity activity, String uri,
                                      String user, String pass) {
        if (user != null && !user.isEmpty()) {
            return new Creds(user, pass == null ? "" : pass, "passed-in");
        }
        try {
            String host = SmbClient.hostOf(uri);
            String[] saved = new Prefs(activity).credsFor(host);
            if (saved != null) return new Creds(saved[0], saved[1], "saved in Prefs");
        } catch (Exception ignored) {}
        return null;
    }

    /** Step 1: confirm dialog for an APK row tapped in the browser.
     *  The size is read first (one SMB stat, background thread) so
     *  the dialog can show it; a failed stat just shows "Unknown".
     *  v1.5: a failed stat now runs the variant probes and the
     *  confirm dialog gains a Details button that shows the
     *  diagnostics on the TV — no logcat needed. */
    public static void promptInstall(final Activity activity, final MediaItem item,
                                     final String user, final String pass,
                                     final SmbClient smb) {
        if (activity == null || activity.isFinishing() || item == null) return;
        // v1.5: fresh diagnostics for this attempt.
        diagLines.setLength(0);
        diagStep = "";
        diagError = "";
        workingVariantUri = null;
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
    private static void checkPermissionAndDownload(final Activity activity, final MediaItem item,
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
                            if (it != null) downloadAndInstall(activity, it, u, p, s, false);
                        }
                    })
                    .show();
            return;
        }
        downloadAndInstall(activity, item, user, pass, smb, true);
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
        downloadAndInstall(activity, it, u, p, s, granted);
    }

    private static void clearPending() {
        pendingItem = null;
        pendingUser = "";
        pendingPass = "";
        pendingSmb = null;
    }

    /** Steps 4–5: copy from the share to internal storage, sanity-check,
     *  copy into the public Downloads folder, hand to the system
     *  installer. Runs the copy off the UI thread. */
    @SuppressWarnings("deprecation") // getPackageArchiveInfo(String, int) still works on all API levels
    private static void downloadAndInstall(final Activity activity, final MediaItem item,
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
        if (!localFile && creds == null && workingVariantUri == null) {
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
    private static File stagingDir(Activity activity) {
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
    private static Uri publishToDownloads(Activity activity, File apkFile) {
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
    private static String classifyError(Activity activity, Exception e) {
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
    private static void launchInstaller(Activity activity, Uri apkUri) {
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
