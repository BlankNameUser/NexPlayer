package neel.nex.player;

import android.app.Activity;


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
abstract class FileDeleteRunChunk extends FileDeletePromptChunk {
    public static void deleteNow(final Activity activity, final MediaItem item,
                                 final String folderUri, final SmbClient smb,
                                 final String user, final String pass,
                                 final boolean allowSignInAsk,
                                 final Listener listener) {
        if (activity == null || item == null || listener == null) return;
        if (!FileDeleter.isInsideFolder(item, folderUri) || isStorageRoot(activity, item)) {
            FileDeleter.runOnUi(activity, new Runnable() {
                @Override public void run() {
                    listener.onFailed(item, "That cannot be deleted from here.");
                }
            });
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                final DeleteOutcome out = item.isDirectory
                        ? FileDeleter.deleteFolderSync(activity, item, smb, user, pass, allowSignInAsk)
                        : deleteFileSync(activity, item, smb, user, pass, allowSignInAsk);
                FileDeleter.runOnUi(activity, new Runnable() {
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
                FileDeleter.runOnUi(activity, new Runnable() {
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

    protected static void runBatchDelete(final Activity activity,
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
                    if (!FileDeleter.isInsideFolder(item, folderUri) || isStorageRoot(activity, item)) {
                        failures.add(item.name + " — that cannot be deleted from here.");
                        continue;
                    }
                    DeleteOutcome out = item.isDirectory
                            ? FileDeleter.deleteFolderSync(activity, item, smb, user, pass, allowSignInAsk)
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
                FileDeleter.runOnUi(activity, new Runnable() {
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
    protected static DeleteOutcome deleteFileSync(Activity activity, MediaItem item,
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
                out.failure = FileDeleter.classifySmbError(e);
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
            out.failure = FileDeleter.classifyLocalError(e);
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
}
