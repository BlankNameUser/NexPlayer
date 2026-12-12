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
/** Chunk of FileDeleter — split for size only; behavior identical to the
 *  original single file. See FileDeleter for the assembled class. */
abstract class FileDeletePromptChunk {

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
    protected static final class DeleteOutcome {
        int deleted;
        int total;
        String failure;
        boolean needsSignIn;
        final java.util.List<String> deletedUris = new java.util.ArrayList<>();
    }

    /** v2.5-phone: one resolved login for an SMB side (same shape as
     *  FileCopier's Creds). */
    protected static final class Creds {
        final String user, pass;
        Creds(String u, String p) { user = u; pass = p; }
    }

    /** v2.5-phone: same credential resolution as the old deleteSmb /
     *  ApkInstaller.resolveCreds — passed-in login first, then the
     *  saved login for this host in Prefs. Never guest; null when
     *  no login is on file anywhere (caller must ask to sign in). */
    protected static Creds resolveCreds(Activity activity, String uri, String user, String pass) {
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
            File primary = activity != null
                    ? new File(BottomNav.primaryStorageRoot(activity))
                    : Environment.getExternalStorageDirectory();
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
    protected static void cleanupAfterDelete(Activity activity,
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
            if (deletedUris.contains(Prefs.favoriteUri(it.next()))) { it.remove(); changed = true; }
        }
        if (changed) prefs.setFavorites(favs);
    }

    /** History key for a uri: credential-stripped for SMB (the keys
     *  the player stores), the plain path locally. */
    protected static String keyFor(String uri, boolean isSmb) {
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


    /** v2.5-phone: folder delete — count everything inside first
     *  (background thread; a big folder takes a moment), then
     *  confirm with the count. A count failure falls back to a
     *  confirm without a count — the delete itself is never blocked
     *  on the count. */
    protected static void promptDeleteFolder(final Activity activity, final MediaItem item,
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
                FileDeleter.runOnUi(activity, new Runnable() {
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
                                        FileDeleteRunChunk.deleteNow(activity, item, folderUri, smb, user, pass,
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
}
