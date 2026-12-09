package neel.nex.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.io.File;

import jcifs.smb.SmbException;
import jcifs.smb.SmbFile;

/**
 * v2.2-phone: delete ONE file — SMB, internal storage or OTG/USB.
 *
 * What VLC itself does (cloned vlc-android source, read before writing
 * this): VLC confirms first (ConfirmDeleteDialog — "Delete <title>?",
 * Delete / Cancel, never silent), then deletes through its medialibrary
 * (which handles local files AND network shares through libVLC's own
 * access modules) and through FileUtils.deleteFile() for plain files
 * (MediaStore row first, then File.delete()). NexPlayer has no
 * medialibrary and no libVLC delete path for SMB, so the two engines
 * here are the ones this app already owns:
 *   - local / OTG: File.delete() on the mounted path (VLC's FileUtils
 *     approach, minus the MediaStore row — NexPlayer keeps no media
 *     index of its own, so there is nothing to keep consistent).
 *   - SMB: JCIFS-ng SmbFile.delete() with the SAME saved login the
 *     browser already uses for that server/share (resolveCreds mirrors
 *     ApkInstaller.resolveCreds: passed-in login first, then the saved
 *     login in Prefs — never guest, never a new auth path).
 *
 * Purely additive: nothing in the browser, player or history is changed
 * except through the callbacks below. Always confirmed, never silent.
 * v2.5-phone: folders are deleted too (recursive — everything inside
 * goes with them), and several items at once through deleteItems().
 * Storage roots (internal root, USB volume roots, SMB share roots,
 * server rows) are never deletable — see isStorageRoot().
 */
public class FileDeleter {

    /** Runtime storage-permission request for a delete on Android 8 and
     *  below (WRITE_EXTERNAL_STORAGE). Android 10+ uses the all-files
     *  settings screen instead — no runtime request exists for it. */
    public static final int REQ_DELETE_STORAGE = 2101;

    public interface Listener {
        /** The file is gone. History was already dropped by deleteNow. */
        void onDeleted(MediaItem item);
        /** The file is still there; reason is a real one, in plain words. */
        void onFailed(MediaItem item, String reason);
        /** No login on file for this SMB server — the caller should ask
         *  the user to sign in first (BrowserActivity does this through
         *  its pendingDeleteItem + askCredentialsForServer flow, the
         *  same shape as pendingApkItem), then retry with
         *  allowSignInAsk=false. */
        void onNeedsSignIn(MediaItem item);
    }

    /** v2.5-phone: result of a batch delete (several items at once,
     *  files and folders mixed). failures are "name — reason" lines
     *  for the summary dialog; an empty list means everything went. */
    public interface BatchListener {
        void onFinished(int deletedItems, java.util.List<String> failures);
        /** No login on file for an SMB item — the caller should ask
         *  the user to sign in first, then retry the batch with
         *  allowSignInAsk=false. */
        void onNeedsSignIn();
    }

    /** v2.5-phone: synchronous result of deleting ONE item (file or
     *  folder). deleted counts the entries actually gone (1 for a
     *  file; files + subfolders + the folder itself for a folder),
     *  total counts what was supposed to go. failure is null when
     *  everything went; when it is set the delete was partial and
     *  the text says so honestly ("Deleted X of Y items — …").
     *  deletedUris are the history/favourite keys of the entries
     *  actually deleted (credential-stripped for SMB), for cleanup. */
    private static final class DeleteOutcome {
        int deleted;
        int total;
        String failure;
        boolean needsSignIn;
        final java.util.List<String> deletedUris = new java.util.ArrayList<>();
    }

    /** v2.5-phone: one resolved login for an SMB side (same shape as
     *  FileCopier's Creds). */
    private static final class Creds {
        final String user, pass;
        Creds(String u, String p) { user = u; pass = p; }
    }

    /** v2.5-phone: same credential resolution as the old deleteSmb /
     *  ApkInstaller.resolveCreds — passed-in login first, then the
     *  saved login for this host in Prefs. Never guest; null when
     *  no login is on file anywhere (caller must ask to sign in). */
    private static Creds resolveCreds(Activity activity, String uri, String user, String pass) {
        if (user != null && !user.isEmpty()) {
            return new Creds(user, pass == null ? "" : pass);
        }
        try {
            String host = SmbClient.hostOf(uri);
            String[] saved = new Prefs(activity).credsFor(host);
            if (saved != null) return new Creds(saved[0], saved[1]);
        } catch (Exception ignored) {}
        return null;
    }

    /** v2.5-phone: true when this item is a STORAGE ROOT — it must
     *  never be deleted, and the UI must never offer Delete for it:
     *  the internal-storage root, any attached USB volume's root,
     *  an SMB share root (smb://host/share/), a server row, or any
     *  nexplayer:// pseudo-row. A folder that merely CONTAINS a
     *  volume root is fine — only the root itself is protected. */
    public static boolean isStorageRoot(Activity activity, MediaItem item) {
        if (item == null || item.uri == null) return true;
        if (item.uri.startsWith("nexplayer://")) return true;
        try {
            if (item.isSmb) {
                if (SmbClient.isServerRoot(item.uri)) return true;
                // Share root: smb://host/share/ — exactly one path
                // segment after the host.
                String rest = SmbClient.stripCredentials(item.uri)
                        .substring("smb://".length());
                int slash = rest.indexOf('/');
                if (slash < 0) return true;
                String path = rest.substring(slash + 1);
                while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
                return !path.contains("/");
            }
            File f = new File(item.uri);
            String canon = f.getCanonicalPath();
            File primary = Environment.getExternalStorageDirectory();
            if (canon.equals(primary.getCanonicalPath())) return true;
            if (canon.equals("/")) return true;
            if (activity != null) {
                java.util.List<UsbStorageMonitor.UsbVolume> vols =
                        UsbStorageMonitor.listVolumes(activity);
                if (vols != null) {
                    for (UsbStorageMonitor.UsbVolume v : vols) {
                        if (v.path != null
                                && canon.equals(new File(v.path).getCanonicalPath())) {
                            return true;
                        }
                    }
                }
            }
        } catch (Exception e) {
            return true; // in doubt, refuse — a root must never be deleted
        }
        return false;
    }

    /** v2.5-phone: history/favourite cleanup after a delete — drop
     *  ONLY the entries actually deleted (deletedUris are already
     *  the history keys: credential-stripped for SMB, plain paths
     *  locally). A favourite that survived a partial delete stays
     *  pinned; a deleted file never comes back as a resume badge,
     *  watched badge or Last-played chip. */
    private static void cleanupAfterDelete(Activity activity,
                                           java.util.List<String> deletedUris) {
        if (activity == null || deletedUris == null || deletedUris.isEmpty()) return;
        HistoryStore hs = new HistoryStore(activity);
        hs.removeAll(deletedUris);
        Prefs prefs = new Prefs(activity);
        // v3.2: favourites are an ordered list now — same
        // removal, keeps the surviving entries in place.
        java.util.List<String> favs = prefs.favorites();
        boolean changed = false;
        java.util.Iterator<String> it = favs.iterator();
        while (it.hasNext()) {
            String entry = it.next();
            int bar = entry.lastIndexOf('|');
            String uri = bar >= 0 ? entry.substring(bar + 1) : entry;
            if (deletedUris.contains(uri)) { it.remove(); changed = true; }
        }
        if (changed) prefs.setFavorites(favs);
    }

    /** History key for a uri: credential-stripped for SMB (the keys
     *  the player stores), the plain path locally. */
    private static String keyFor(String uri, boolean isSmb) {
        return isSmb ? SmbClient.stripCredentials(uri) : uri;
    }

    /** True when a LOCAL delete would fail for permission reasons —
     *  the caller must ask first (see askStoragePermission), never
     *  attempt the delete and report a generic failure. SMB deletes
     *  need no storage permission. */
    public static boolean storagePermissionMissing(Activity activity) {
        if (activity == null) return true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return !Environment.isExternalStorageManager();
        }
        return ContextCompat.checkSelfPermission(activity,
                android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED;
    }

    /** Ask for the storage permission a local delete needs, in plain
     *  words. Android 10+: opens the all-files-access system screen
     *  (the same screen PermissionsActivity uses for "All"). Android 8
     *  and below: a normal runtime permission request, whose result
     *  lands in onRequestPermissionsResult(REQ_DELETE_STORAGE). */
    public static void askStoragePermission(final Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        new AlertDialog.Builder(activity)
                .setTitle(R.string.delete_no_permission_title)
                .setMessage(R.string.delete_no_permission_msg)
                .setPositiveButton(R.string.delete_open_settings,
                        new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            try {
                                Intent i = new Intent(
                                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                                i.setData(Uri.parse("package:" + activity.getPackageName()));
                                activity.startActivity(i);
                            } catch (Exception e) {
                                activity.startActivity(new Intent(
                                        Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                            }
                        } else {
                            ActivityCompat.requestPermissions(activity,
                                    new String[]{android.Manifest.permission
                                            .WRITE_EXTERNAL_STORAGE},
                                    REQ_DELETE_STORAGE);
                        }
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Long-press entry point: confirm dialog naming the exact file.
     *  v2.5-phone: folders are confirmed too — the count of
     *  everything inside is counted first, on a background thread,
     *  so the confirm can warn honestly. Nothing is deleted until
     *  the user taps Delete. The permission check (local only)
     *  happens BEFORE the delete is attempted. Storage roots are
     *  refused outright. */
    public static void promptDelete(final Activity activity, final MediaItem item,
                                    final String folderUri, final SmbClient smb,
                                    final String user, final String pass,
                                    final Listener listener) {
        if (activity == null || activity.isFinishing() || item == null || listener == null) return;
        if (!isInsideFolder(item, folderUri) || isStorageRoot(activity, item)) {
            listener.onFailed(item, "That cannot be deleted from here.");
            return;
        }
        if (item.isDirectory) {
            promptDeleteFolder(activity, item, folderUri, smb, user, pass, listener);
            return;
        }
        new AlertDialog.Builder(activity)
                .setTitle(R.string.delete_confirm_title)
                .setMessage(activity.getString(R.string.delete_confirm_msg, item.name))
                .setPositiveButton(R.string.delete_button,
                        new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        if (!item.isSmb && storagePermissionMissing(activity)) {
                            askStoragePermission(activity);
                            return;
                        }
                        deleteNow(activity, item, folderUri, smb, user, pass,
                                true, listener);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** v2.5-phone: folder delete — count everything inside first
     *  (background thread; a big folder takes a moment), then
     *  confirm with the count. A count failure falls back to a
     *  confirm without a count — the delete itself is never blocked
     *  on the count. */
    private static void promptDeleteFolder(final Activity activity, final MediaItem item,
                                           final String folderUri, final SmbClient smb,
                                           final String user, final String pass,
                                           final Listener listener) {
        final android.app.ProgressDialog counting = new android.app.ProgressDialog(activity);
        counting.setMessage(activity.getString(R.string.delete_counting));
        counting.setCancelable(false);
        counting.show();
        new Thread(new Runnable() {
            @Override public void run() {
                int count = -1;
                try {
                    if (item.isSmb) {
                        Creds c = resolveCreds(activity, item.uri, user, pass);
                        if (c != null) {
                            count = FolderTree.walkSmb(smb, item.uri, c.user, c.pass).size();
                        }
                    } else {
                        count = FolderTree.walkLocal(new File(item.uri)).size();
                    }
                } catch (Exception ignored) {}
                final int fCount = count;
                runOnUi(activity, new Runnable() {
                    @Override public void run() {
                        try { counting.dismiss(); } catch (Exception ignored) {}
                        if (activity.isFinishing()) return;
                        String msg;
                        if (fCount >= 0) {
                            msg = activity.getString(R.string.delete_folder_confirm_msg,
                                    item.name, fCount);
                        } else {
                            msg = activity.getString(
                                    R.string.delete_folder_confirm_msg_nocount, item.name);
                        }
                        new AlertDialog.Builder(activity)
                                .setTitle(R.string.delete_folder_confirm_title)
                                .setMessage(msg)
                                .setPositiveButton(R.string.delete_button,
                                        new DialogInterface.OnClickListener() {
                                    @Override public void onClick(DialogInterface d, int which) {
                                        if (!item.isSmb && storagePermissionMissing(activity)) {
                                            askStoragePermission(activity);
                                            return;
                                        }
                                        deleteNow(activity, item, folderUri, smb, user, pass,
                                                true, listener);
                                    }
                                })
                                .setNegativeButton(android.R.string.cancel, null)
                                .show();
                    }
                });
            }
        }).start();
    }

    /** The actual delete, on a background thread. Results come back on
     *  the UI thread. allowSignInAsk=false means: do NOT bounce back to
     *  onNeedsSignIn (the user already signed in once and it still
     *  failed) — report "Sign-in rejected" instead, so it can never
     *  loop dialogs. v2.5-phone: folders delete recursively (deepest
     *  first); a partial folder delete reports honestly how much went. */
    public static void deleteNow(final Activity activity, final MediaItem item,
                                 final String folderUri, final SmbClient smb,
                                 final String user, final String pass,
                                 final boolean allowSignInAsk,
                                 final Listener listener) {
        if (activity == null || item == null || listener == null) return;
        if (!isInsideFolder(item, folderUri) || isStorageRoot(activity, item)) {
            runOnUi(activity, new Runnable() {
                @Override public void run() {
                    listener.onFailed(item, "That cannot be deleted from here.");
                }
            });
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                final DeleteOutcome out = item.isDirectory
                        ? deleteFolderSync(activity, item, smb, user, pass, allowSignInAsk)
                        : deleteFileSync(activity, item, smb, user, pass, allowSignInAsk);
                runOnUi(activity, new Runnable() {
                    @Override public void run() {
                        if (out.needsSignIn) {
                            listener.onNeedsSignIn(item);
                            return;
                        }
                        cleanupAfterDelete(activity, out.deletedUris);
                        if (out.failure == null) listener.onDeleted(item);
                        else listener.onFailed(item, out.failure);
                    }
                });
            }
        }).start();
    }

    /** v2.5-phone: delete several items at once (files and folders
     *  mixed), one after another on ONE background thread — never in
     *  parallel (sequential keeps the counts and the cleanup
     *  deterministic). A failure on one item is recorded and the
     *  rest still go; onFinished reports how many went and why the
     *  rest did not. SMB logins are resolved ONCE up front (every
     *  item is in the same folder, so the same host) — a missing
     *  login bounces to onNeedsSignIn before any I/O, and the caller
     *  retries the whole batch with allowSignInAsk=false. Returns
     *  false when the batch did NOT start (it bounced to a
     *  permission ask or a sign-in ask instead) — the caller must
     *  not show progress then. */
    public static boolean deleteItems(final Activity activity,
                                      final java.util.List<MediaItem> items,
                                      final String folderUri, final SmbClient smb,
                                      final String user, final String pass,
                                      final boolean allowSignInAsk,
                                      final BatchListener listener) {
        if (activity == null || items == null || items.isEmpty() || listener == null) return false;
        boolean anyLocal = false;
        String smbUri = null;
        for (MediaItem it : items) {
            if (it.isSmb) { if (smbUri == null) smbUri = it.uri; }
            else anyLocal = true;
        }
        // Local side needs the permission — ask FIRST (the caller
        // resumes the batch after the grant, same as a single delete).
        if (anyLocal && storagePermissionMissing(activity)) {
            askStoragePermission(activity);
            return false;
        }
        if (smbUri != null && resolveCreds(activity, smbUri, user, pass) == null) {
            if (allowSignInAsk) {
                runOnUi(activity, new Runnable() {
                    @Override public void run() { listener.onNeedsSignIn(); }
                });
                return false;
            }
            // Second attempt, still no login: the batch still runs —
            // the SMB items fail as sign-in rejected, the local ones
            // still go (same rule as a single delete retry).
        }
        runBatchDelete(activity, items, folderUri, smb, user, pass, allowSignInAsk, listener);
        return true;
    }

    private static void runBatchDelete(final Activity activity,
                                       final java.util.List<MediaItem> items,
                                       final String folderUri, final SmbClient smb,
                                       final String user, final String pass,
                                       final boolean allowSignInAsk,
                                       final BatchListener listener) {
        new Thread(new Runnable() {
            @Override public void run() {
                int deletedItems = 0;
                final java.util.List<String> failures = new java.util.ArrayList<>();
                final java.util.List<String> deletedUris = new java.util.ArrayList<>();
                for (MediaItem item : items) {
                    if (!isInsideFolder(item, folderUri) || isStorageRoot(activity, item)) {
                        failures.add(item.name + " — that cannot be deleted from here.");
                        continue;
                    }
                    DeleteOutcome out = item.isDirectory
                            ? deleteFolderSync(activity, item, smb, user, pass, allowSignInAsk)
                            : deleteFileSync(activity, item, smb, user, pass, allowSignInAsk);
                    deletedUris.addAll(out.deletedUris);
                    if (out.needsSignIn) {
                        failures.add(item.name + " — sign-in rejected.");
                    } else if (out.failure == null) {
                        deletedItems++;
                    } else {
                        failures.add(item.name + " — " + out.failure);
                    }
                }
                final int fDeleted = deletedItems;
                runOnUi(activity, new Runnable() {
                    @Override public void run() {
                        cleanupAfterDelete(activity, deletedUris);
                        listener.onFinished(fDeleted, failures);
                    }
                });
            }
        }).start();
    }

    /** v2.5-phone: synchronous core of deleting ONE file — same
     *  checks and same real reasons as the old deleteLocal /
     *  deleteSmb, but returning an outcome instead of calling the
     *  listener, so the batch delete can reuse it. Runs on a
     *  background thread; never touches the UI. */
    private static DeleteOutcome deleteFileSync(Activity activity, MediaItem item,
                                                SmbClient smb, String user, String pass,
                                                boolean allowSignInAsk) {
        DeleteOutcome out = new DeleteOutcome();
        out.total = 1;
        if (item.isSmb) {
            Creds c = resolveCreds(activity, item.uri, user, pass);
            if (c == null) {
                out.needsSignIn = allowSignInAsk;
                if (!allowSignInAsk) {
                    out.failure = "Sign-in rejected — NexPlayer could not delete this file.";
                }
                return out;
            }
            try {
                SmbFile sf = smb.openFile(item.uri, c.user, c.pass);
                if (!sf.exists()) {
                    out.failure = "File not found — it may already be gone.";
                } else {
                    sf.delete();
                    out.deleted = 1;
                    out.deletedUris.add(keyFor(item.uri, true));
                }
            } catch (Exception e) {
                out.failure = classifySmbError(e);
            }
            return out;
        }
        File f = new File(item.uri);
        try {
            if (!f.exists()) {
                out.failure = "File not found — it may already be gone.";
            } else if (!f.isFile()) {
                out.failure = "That is not a file.";
            } else if (!f.delete()) {
                // delete() returns false with no reason — say the most
                // likely one, checked in order, never a generic string.
                if (!f.canWrite()) out.failure = "Permission denied — NexPlayer cannot delete this file.";
                else if (!f.exists()) out.failure = "File not found — it may already be gone.";
                else out.failure = "Could not delete this file — it may be in use by another app.";
            } else {
                out.deleted = 1;
                out.deletedUris.add(item.uri);
            }
        } catch (SecurityException e) {
            out.failure = "Permission denied — NexPlayer cannot delete this file.";
        } catch (Exception e) {
            out.failure = classifyLocalError(e);
        }
        return out;
    }

    /** v2.5-phone: synchronous core of deleting ONE folder —
     *  everything inside it goes too. The tree is walked first (a
     *  walk failure fails the whole delete honestly — never delete
     *  half a folder blind), then entries go deepest-first so a
     *  directory is always empty when its own delete is attempted,
     *  then the folder itself. A failure on one entry is recorded
     *  and the rest still go; the outcome says honestly how much
     *  went ("Deleted X of Y items — …"). */
    private static DeleteOutcome deleteFolderSync(Activity activity, MediaItem item,
                                                  SmbClient smb, String user, String pass,
                                                  boolean allowSignInAsk) {
        DeleteOutcome out = new DeleteOutcome();
        java.util.List<FolderTree.Entry> entries;
        Creds creds = null;
        try {
            if (item.isSmb) {
                creds = resolveCreds(activity, item.uri, user, pass);
                if (creds == null) {
                    out.needsSignIn = allowSignInAsk;
                    if (!allowSignInAsk) {
                        out.failure = "Sign-in rejected — NexPlayer could not delete this folder.";
                    }
                    return out;
                }
                entries = FolderTree.walkSmb(smb, item.uri, creds.user, creds.pass);
            } else {
                entries = FolderTree.walkLocal(new File(item.uri));
            }
        } catch (Exception e) {
            out.failure = item.isSmb ? classifySmbError(e) : classifyLocalError(e);
            return out;
        }
        out.total = entries.size() + 1;
        // Deepest first — children before their parent folders.
        java.util.Collections.sort(entries, new java.util.Comparator<FolderTree.Entry>() {
            @Override public int compare(FolderTree.Entry a, FolderTree.Entry b) {
                return FolderTree.depth(b.rel) - FolderTree.depth(a.rel);
            }
        });
        String firstFailure = null;
        String failedName = null;
        for (FolderTree.Entry en : entries) {
            try {
                boolean ok;
                if (item.isSmb) {
                    smb.openFile(en.uri, creds.user, creds.pass).delete();
                    ok = true;
                } else {
                    ok = new File(en.uri).delete();
                }
                if (ok) {
                    out.deleted++;
                    out.deletedUris.add(keyFor(en.uri, item.isSmb));
                } else if (firstFailure == null) {
                    firstFailure = "Could not delete it — it may be in use by another app.";
                    failedName = en.name;
                }
            } catch (Exception e) {
                if (firstFailure == null) {
                    firstFailure = item.isSmb ? classifySmbError(e) : classifyLocalError(e);
                    failedName = en.name;
                }
            }
        }
        // The folder itself, last — empty now, unless a child failed.
        try {
            boolean ok;
            if (item.isSmb) {
                smb.openFile(item.uri, creds.user, creds.pass).delete();
                ok = true;
            } else {
                ok = new File(item.uri).delete();
            }
            if (ok) {
                out.deleted++;
                out.deletedUris.add(keyFor(item.uri, item.isSmb));
            } else if (firstFailure == null) {
                firstFailure = "Could not delete this folder — it may be in use by another app.";
                failedName = item.name;
            }
        } catch (Exception e) {
            if (firstFailure == null) {
                firstFailure = item.isSmb ? classifySmbError(e) : classifyLocalError(e);
                failedName = item.name;
            }
        }
        if (firstFailure != null) {
            out.failure = "Deleted " + out.deleted + " of " + out.total
                    + " items — could not delete “" + failedName + "”: " + firstFailure;
        }
        return out;
    }

    /** Safety: only ever delete a file that lives inside the folder the
     *  user is browsing — never the folder itself, never the share root,
     *  never anything outside it. Local: canonical-path prefix (so
     *  ".." tricks cannot escape). SMB: URI prefix (both are smb://
     *  URIs and the folder URI ends with '/'). */
    private static boolean isInsideFolder(MediaItem item, String folderUri) {
        if (item == null || item.uri == null || folderUri == null || folderUri.isEmpty()) {
            return false;
        }
        if (item.uri.equals(folderUri)) return false;
        try {
            if (item.isSmb) {
                String folder = folderUri.endsWith("/") ? folderUri : folderUri + "/";
                return item.uri.startsWith(folder);
            }
            File folder = new File(folderUri);
            File file = new File(item.uri);
            String folderPath = folder.getCanonicalPath();
            String filePath = file.getCanonicalPath();
            return filePath.startsWith(folderPath + File.separator);
        } catch (Exception e) {
            return false;
        }
    }

    /** Real reasons for a local delete failure, in plain words. */
    private static String classifyLocalError(Exception e) {
        String m = e == null ? "" : String.valueOf(e.getMessage());
        String low = m.toLowerCase(java.util.Locale.US);
        if (low.contains("permission") || low.contains("eacces") || low.contains("denied")) {
            return "Permission denied — NexPlayer cannot delete this file.";
        }
        if (low.contains("no such file") || low.contains("enoent")) {
            return "File not found — it may already be gone.";
        }
        if (low.contains("busy") || low.contains("in use") || low.contains("ebusy")) {
            return "File is in use — close it in any other app and try again.";
        }
        if (low.contains("read-only") || low.contains("erofs")) {
            return "This storage is read-only — files cannot be deleted from it.";
        }
        return m.isEmpty() ? "Could not delete this file."
                : "Could not delete this file — " + m;
    }

    /** Real reasons for an SMB delete failure, in plain words. JCIFS
     *  reports NT status codes (NT_STATUS_ACCESS_DENIED,
     *  NT_STATUS_OBJECT_NAME_NOT_FOUND, NT_STATUS_SHARING_VIOLATION,
     *  NT_STATUS_LOGON_FAILURE) — those are what the message is
     *  classified from, never a generic "could not delete". */
    private static String classifySmbError(Exception e) {
        String m = e == null ? "" : String.valueOf(e.getMessage());
        String up = m.toUpperCase(java.util.Locale.US);
        if (e instanceof SmbException) {
            int status = ((SmbException) e).getNtStatus();
            if (status == 0xC0000022) return "Permission denied — this user cannot delete files on this server.";
            if (status == 0xC0000034) return "File not found — it may already be gone.";
            // v2.5.7: OBJECT_PATH_NOT_FOUND (0xC000003A) — a folder
            // in the path does not exist. Same honest wording.
            if (status == 0xC000003A) return "File not found — it may already be gone.";
            if (status == 0xC0000043) return "File is in use — close it in any other app and try again.";
            if (status == 0xC000006D) return "Sign-in rejected — the username or password was rejected by this server.";
        }
        // v2.5.7: the status is LOST when jcifs wraps the real
        // exception (SmbException.wrap(e) keeps only the message) —
        // match the message text too, so the raw NT text is never
        // shown to the user.
        if (up.contains("CANNOT FIND THE PATH") || up.contains("CANNOT FIND THE FILE")) {
            return "File not found — it may already be gone.";
        }
        if (up.contains("ACCESS_DENIED") || up.contains("ACCESS IS DENIED")) {
            return "Permission denied — this user cannot delete files on this server.";
        }
        if (up.contains("OBJECT_NAME_NOT_FOUND") || up.contains("NOT_FOUND")) {
            return "File not found — it may already be gone.";
        }
        if (up.contains("SHARING_VIOLATION") || up.contains("IN USE")) {
            return "File is in use — close it in any other app and try again.";
        }
        if (up.contains("LOGON_FAILURE") || up.contains("ACCESS DENIED")) {
            return "Sign-in rejected — the username or password was rejected by this server.";
        }
        if (up.contains("CONNECTION") || up.contains("TIMEOUT") || up.contains("UNREACHABLE")) {
            return "Could not reach the server — check the connection and try again.";
        }
        return m.isEmpty() ? "Could not delete this file."
                : "Could not delete this file — " + m;
    }

    private static void runOnUi(Activity activity, Runnable r) {
        if (activity == null) return;
        try {
            activity.runOnUiThread(r);
        } catch (Exception ignored) {}
    }
}
