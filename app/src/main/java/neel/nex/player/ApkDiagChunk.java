package neel.nex.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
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

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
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
/** Chunk of ApkInstaller — split for size only; behavior identical to the
 *  original single file. See ApkInstaller for the assembled class. */
abstract class ApkDiagChunk {
    protected static final String TAG = "ApkInstaller";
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
    protected static final int DOWNLOAD_BUFFER_SIZE = 64 * 1024;

    /** Pending download while the storage permission is being asked
     *  for (Android 8 and below only). No Activity is held here —
     *  the activity that gets the result supplies itself. */
    protected static MediaItem pendingItem;
    protected static String pendingUser = "";
    protected static String pendingPass = "";
    protected static SmbClient pendingSmb;

    /** v1.5 diagnostic state for the current APK attempt. Reset at
     *  the start of promptInstall; the on-screen dialog and the
     *  diagnostics file are built from it. No password is ever
     *  stored here — only the username and where it came from. */
    protected static final StringBuilder diagLines = new StringBuilder();
    protected static String diagStep = "";
    protected static String diagError = "";
    /** First variant whose stat worked (host + login), so the
     *  download can use it. Null when no variant worked. */
    protected static String workingVariantUri = null;
    protected static String workingVariantUser = "";
    protected static String workingVariantPass = "";
    protected static String workingVariantLabel = "";

    /** v1.5: a login plus where it came from — the diagnosis needs
     *  the source, not just the values. */
    protected static final class Creds {
        final String user;
        final String pass;
        final String source;
        Creds(String u, String p, String s) { user = u; pass = p; source = s; }
    }

    protected ApkDiagChunk() {}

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
    protected static boolean isLocalFile(MediaItem item) {
        return item != null && item.uri != null && !item.uri.startsWith("smb://");
    }

    /** v1.5: one diagnostics line. Never call with a password. */
    protected static void diag(String line) {
        diagLines.append(line).append('\n');
    }

    /** v1.5: "Class: message" for an exception (message may be null). */
    protected static String errText(Exception e) {
        String m = e.getMessage();
        return e.getClass().getSimpleName() + (m == null ? "" : ": " + m);
    }

    /** v1.5: split a smb:// URI (credentials stripped) into
     *  [host, share, path]. Never contains a password. */
    protected static String[] uriParts(String uri) {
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
    protected static String savedHosts(Activity activity) {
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
    protected static String buildDiagText(Activity activity, MediaItem item,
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
    protected static void showDiagDialog(final Activity activity, final String text,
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
    protected static void writeDiagFile(Activity activity, String text) {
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
    protected static long probeVariants(Activity activity, MediaItem item,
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

    protected static void rememberVariant(String uri, String user, String pass, String label) {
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
    protected static Creds resolveCreds(Activity activity, String uri,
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
}
