package neel.nex.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;


import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicBoolean;

import jcifs.smb.SmbFile;

/**
 * v2.4-phone: copy ONE file to another folder — every direction:
 * Internal -> SMB / OTG / Internal, SMB -> Internal / OTG / SMB,
 * OTG -> Internal / SMB / OTG. Files only, one at a time, always
 * with the destination picked by the user (BrowserActivity in pick
 * mode) and a conflict ask when the name already exists.
 *
 * What VLC itself has (cloned vlc-android source, read before
 * writing this): VLC has NO file-copy flow — its browser only
 * deletes (ConfirmDeleteDialog, then medialibrary / FileUtils),
 * and its FilePickerActivity only PICKS a path. So there is
 * nothing to port here; the engines are the ones this app already
 * owns, the same two as delete (v2.2):
 *   - local / OTG sides: plain buffered streams on the mounted
 *     filesystem paths (FileInputStream -> FileOutputStream).
 *   - SMB sides: JCIFS-ng streams — SmbFile.getInputStream() to
 *     read, SmbFile.getOutputStream() to write — with the SAME
 *     saved-login resolution as delete/APK install (passed-in
 *     login first, then the saved login in Prefs — never guest).
 * Every direction is just a stream copy between those two engines;
 * the bytes always flow through the phone (no server-side copy).
 *
 * Purely additive: nothing in the browser, player or history is
 * changed except through the callbacks below. A copy never
 * overwrites silently, never leaves a partial file behind, and
 * never touches the app's own files.
 */
public class FileCopier  extends FileCopierBatchChunk {
    protected static String streamCopy(Activity activity, MediaItem src, Creds srcCreds,
                                     String destFileUri, boolean destIsSmb, Creds destCreds,
                                     SmbClient smb,
                                     java.util.concurrent.atomic.AtomicBoolean cancelled,
                                     CopySheet progress, long totalBytes,
                                     long[] copiedBytes, long size) {
        java.util.concurrent.atomic.AtomicLong shared =
                new java.util.concurrent.atomic.AtomicLong(copiedBytes[0]);
        String failure = transferFile(activity, src, srcCreds, destFileUri, destIsSmb,
                destCreds, smb, cancelled, shared, totalBytes, progress, size);
        copiedBytes[0] = shared.get();
        return failure;
    }

    /** v2.5-phone: the file-conflict ask inside a batch — Overwrite
     *  / Keep both / Cancel, with an "Apply to all" checkbox so the
     *  user is not asked 50 times. Shown on the UI thread; the
     *  worker thread waits on the latch for the answer. Cancel (or
     *  dismissing the dialog) means: skip this file. */
    protected static ConflictAnswer askFileConflictBatch(final Activity activity,
                                                       final CopySheet progress,
                                                       final String name, final String destFolderUri,
                                                       final String keepBothName, final int more) {
        final java.util.concurrent.CountDownLatch latch =
                new java.util.concurrent.CountDownLatch(1);
        final ConflictAnswer ans = new ConflictAnswer();
        ans.choice = 2; // skip by default — dismissing skips the file
        if (activity.isFinishing()) return ans;
        // Dialog wait is not transfer time (speed/ETA clock).
        runOnUi(activity, () -> { if (progress != null) progress.pauseClock(); });
        runOnUi(activity, new Runnable() {
            @Override public void run() {
                if (activity.isFinishing() || activity.isDestroyed()) { latch.countDown(); return; }
                // 4.1 Phase 4: the design's conflict dialog (§4.14).
                CopySheet.askConflict(activity, name, destFolderUri, keepBothName, more, true,
                        (choice, applyAll) -> {
                            ans.choice = choice;
                            ans.applyAll = applyAll;
                            latch.countDown();
                        });
            }
        });
        try { latch.await(); } catch (InterruptedException e) { ans.choice = 2; }
        runOnUi(activity, () -> { if (progress != null) progress.resumeClock(); });
        return ans;
    }

    /** v2.5-phone: the folder-conflict ask — Merge / Keep both /
     *  Cancel. Shown on the UI thread; the worker thread waits on
     *  the latch for the answer. Dismissing the dialog cancels. */
    protected static FolderAnswer askFolderConflictBatch(final Activity activity,
                                                       final CopySheet progress,
                                                       final String name, final String destPath,
                                                       final String keepBothName) {
        final java.util.concurrent.CountDownLatch latch =
                new java.util.concurrent.CountDownLatch(1);
        final FolderAnswer[] ans = new FolderAnswer[] { FolderAnswer.CANCEL };
        if (activity.isFinishing()) return FolderAnswer.CANCEL;
        runOnUi(activity, () -> { if (progress != null) progress.pauseClock(); });
        runOnUi(activity, new Runnable() {
            @Override public void run() {
                if (activity.isFinishing()) { latch.countDown(); return; }
                new AlertDialog.Builder(activity)
                        .setTitle(R.string.copy_folder_conflict_title)
                        .setMessage(activity.getString(R.string.copy_folder_conflict_msg,
                                name, destPath))
                        .setPositiveButton(R.string.copy_folder_merge,
                                new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int which) {
                                ans[0] = FolderAnswer.MERGE;
                                latch.countDown();
                            }
                        })
                        .setNeutralButton(activity.getString(R.string.copy_folder_keep_both, keepBothName),
                                new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int which) {
                                ans[0] = FolderAnswer.KEEP_BOTH;
                                latch.countDown();
                            }
                        })
                        .setNegativeButton(android.R.string.cancel,
                                new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int which) {
                                ans[0] = FolderAnswer.CANCEL;
                                latch.countDown();
                            }
                        })
                        .setOnCancelListener(new DialogInterface.OnCancelListener() {
                            @Override public void onCancel(DialogInterface d) { latch.countDown(); }
                        })
                        .show();
            }
        });
        try { latch.await(); } catch (InterruptedException e) { ans[0] = FolderAnswer.CANCEL; }
        runOnUi(activity, () -> { if (progress != null) progress.resumeClock(); });
        return ans[0];
    }

    /** v2.5-phone: first free "name (n)" in the destination folder —
     *  the "Keep both" name for a FOLDER (no extension split — a
     *  folder called "v2.1" must become "v2.1 (1)", not "v2 (1).1"). */
    protected static String firstFreeFolderName(Activity activity, SmbClient smb,
                                              String destFolderUri, boolean destIsSmb,
                                              Creds destCreds, String name) {
        for (int n = 1; n < 1000; n++) {
            String candidate = name + " (" + n + ")";
            try {
                boolean exists;
                if (destIsSmb) {
                    exists = smb.openFile(joinName(destFolderUri, candidate),
                            destCreds.user, destCreds.pass).exists();
                } else {
                    exists = new File(joinName(destFolderUri, candidate)).exists();
                }
                if (!exists) return candidate;
            } catch (Exception e) {
                return name + " (1)";
            }
        }
        return name + " (1)";
    }

    /** v2.5-phone: best-effort removal of everything a folder copy
     *  created (files first, then the dirs deepest-first), after a
     *  cancel — never leave half a copy behind. Never reports. */
    protected static void deleteCreated(final Activity activity, final SmbClient smb,
                                      final java.util.List<String> created,
                                      final boolean destIsSmb, final Creds destCreds) {
        if (created == null || created.isEmpty()) return;
        java.util.Collections.sort(created, new java.util.Comparator<String>() {
            @Override public int compare(String a, String b) {
                return depthOf(b) - depthOf(a);
            }
        });
        for (final String uri : created) {
            try {
                if (destIsSmb) smb.openFile(uri, destCreds.user, destCreds.pass).delete();
                else new File(uri).delete();
            } catch (Exception ignored) {}
        }
    }

    protected static int depthOf(String uri) {
        int d = 0;
        for (int i = 0; i < uri.length(); i++) if (uri.charAt(i) == '/') d++;
        return d;
    }

    /** v2.5-phone: a folder must never be copied into itself or one
     *  of its own subfolders (the copy would chase its own tail
     *  forever). Local: canonical paths. SMB: stripped URIs. */
    protected static boolean isSelfCopyFolder(MediaItem src, String destFolderUri) {
        try {
            if (src.isSmb) {
                // Normalized: credentials, %-encoding, dot segments
                // and case cannot disguise a copy into itself.
                return FileOps.isSameOrInside(destFolderUri, src.uri);
            }
            String s = new File(src.uri).getCanonicalPath();
            String d = new File(destFolderUri).getCanonicalPath();
            return d.equals(s) || d.startsWith(s + File.separator);
        } catch (Exception e) {
            return false;
        }
    }

    /** v2.5-phone: is the destination folder the source folder
     *  itself (copying a folder into its own parent, where it
     *  already exists)? Local: canonical paths equal. SMB:
     *  stripped URIs equal. */
    protected static boolean sameFolder(MediaItem src, String destTopUri) {
        try {
            if (src.isSmb) {
                return FileOps.samePlace(src.uri, destTopUri);
            }
            return new File(src.uri).getCanonicalPath()
                    .equals(new File(destTopUri).getCanonicalPath());
        } catch (Exception e) {
            return src.uri.equals(destTopUri);
        }
    }

    /** DestinationMappings -> KeyMigrator mappings (shared with
     *  SelectionManager's move completion). */
    static java.util.List<KeyMigrator.Mapping> toKeyMappings(
            java.util.List<DestinationMapping> destinations) {
        java.util.List<KeyMigrator.Mapping> out = new java.util.ArrayList<>();
        if (destinations != null) {
            for (DestinationMapping d : destinations) {
                out.add(new KeyMigrator.Mapping(d.sourceUri, d.actualDestUri,
                        d.isDirectory, d.isDirectory && !d.merged));
            }
        }
        return out;
    }

    /** Does this source still exist? Inconclusive (network error,
     *  no login) counts as YES — remembered state is only migrated
     *  away from an original that is certainly gone. */
    static boolean sourceStillExists(android.content.Context ctx, String uri,
                                     SmbClient smb, String user, String pass) {
        try {
            if (uri != null && uri.startsWith("smb://")) {
                String u = user, p = pass;
                if (u == null || u.isEmpty()) {
                    String[] saved = new Prefs(ctx).credsFor(SmbClient.hostOf(uri));
                    if (saved != null) { u = saved[0]; p = saved[1]; }
                    else { u = ""; p = ""; }
                }
                return smb.openFile(uri, u, p).exists();
            }
            return new File(uri).exists();
        } catch (Exception e) {
            return true;
        }
    }

    /**
     * R10: a move whose screen was destroyed mid-copy. Runs on a
     * background thread with the application context: same order as
     * the on-screen completion — snapshot remembered state, delete
     * the originals, then migrate keys only for sources really gone
     * — and a result notification either way. Anything less than a
     * complete copy keeps every original.
     */
    protected static void finalizeMoveWithoutActivity(
            final Activity activity, final java.util.List<MediaItem> items,
            final Creds srcCreds, final SmbClient smb, final int copied,
            final java.util.List<String> failures, final java.util.List<String> skipped,
            final java.util.List<DestinationMapping> destinations, final String destTitle) {
        final android.content.Context app = activity.getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                java.util.List<String> srcUris = new java.util.ArrayList<>();
                for (MediaItem it : items) srcUris.add(it.uri);
                try {
                    if (!failures.isEmpty() || !skipped.isEmpty() || copied < items.size()) {
                        StringBuilder why = new StringBuilder();
                        why.append(app.getString(R.string.sel_copy_partial_title, copied, items.size()));
                        for (String s : skipped) why.append("\n• Skipped: ").append(s);
                        for (String f : failures) why.append("\n• ").append(f);
                        TransferService.notifyResult(app,
                                app.getString(R.string.move_kept_title),
                                app.getString(R.string.move_kept_msg, why.toString()));
                        return;
                    }
                    KeyMigrator.Snapshot snap = KeyMigrator.capture(app, toKeyMappings(destinations));
                    java.util.List<String> deleteFails = new java.util.ArrayList<>();
                    for (MediaItem it : items) {
                        String fail = deleteOriginalSync(app, it, srcCreds, smb);
                        if (fail != null) deleteFails.add(it.name + " — " + fail);
                    }
                    java.util.Set<Integer> gone = new java.util.HashSet<>();
                    for (int i = 0; i < snap.mappings.size(); i++) {
                        String from = snap.mappings.get(i).from;
                        if (!sourceStillExists(app, from, smb,
                                srcCreds == null ? "" : srcCreds.user,
                                srcCreds == null ? "" : srcCreds.pass)) {
                            gone.add(i);
                        }
                    }
                    KeyMigrator.applySnapshot(app, snap, gone);
                    if (deleteFails.isEmpty()) {
                        TransferService.notifyResult(app,
                                app.getString(R.string.move_done, items.size(), destTitle), destTitle);
                    } else {
                        StringBuilder msg = new StringBuilder(
                                app.getString(R.string.move_delete_failed, destTitle));
                        for (String f : deleteFails) msg.append("\n• ").append(f);
                        TransferService.notifyResult(app,
                                app.getString(R.string.move_kept_title), msg.toString());
                    }
                } catch (Exception e) {
                    NexLog.survived("finalize move without activity", e);
                } finally {
                    TransferService.unregisterInFlight(srcUris);
                }
            }
        }, "nex-move-finalize").start();
    }

    /** Synchronous recursive delete of one move original (the
     *  no-activity path; the on-screen path uses FileDeleter).
     *  Refuses when a file's size changed since the copy started —
     *  that is a different, recreated file, never deleted blind.
     *  Returns null on success, else the reason. */
    protected static String deleteOriginalSync(android.content.Context ctx, MediaItem item,
                                             Creds srcCreds, SmbClient smb) {
        try {
            if (item.isSmb) {
                if (srcCreds == null) return "sign-in rejected.";
                SmbFile root = smb.openFile(item.uri, srcCreds.user, srcCreds.pass);
                if (!root.exists()) return null; // already gone
                if (!item.isDirectory) {
                    if (item.size > 0 && root.length() != item.size) {
                        return "it changed while moving, so it was kept.";
                    }
                    root.delete();
                    return null;
                }
                java.util.List<FolderTree.Entry> entries =
                        FolderTree.walkSmb(smb, item.uri, srcCreds.user, srcCreds.pass);
                for (int i = entries.size() - 1; i >= 0; i--) {
                    smb.openFile(entries.get(i).uri, srcCreds.user, srcCreds.pass).delete();
                }
                root.delete();
                return null;
            }
            File root = new File(item.uri);
            if (!root.exists()) return null;
            if (!item.isDirectory) {
                if (item.size > 0 && root.length() != item.size) {
                    return "it changed while moving, so it was kept.";
                }
                return root.delete() ? null : "could not be deleted.";
            }
            java.util.List<FolderTree.Entry> entries = FolderTree.walkLocal(root);
            for (int i = entries.size() - 1; i >= 0; i--) {
                if (!new File(entries.get(i).uri).delete()) {
                    return "some contents could not be deleted.";
                }
            }
            return root.delete() ? null : "could not be deleted.";
        } catch (Exception e) {
            return classifyError(e, true);
        }
    }

    protected static void setProgressMessage(final Activity activity, final CopySheet progress,
                                           final String text) {
        runOnUi(activity, new Runnable() {
            @Override public void run() {
                try { progress.setNow(text); } catch (Exception ignored) {}
            }
        });
    }

    protected static void failOnUi(Activity activity, final Listener listener,
                                 final String reason) {
        runOnUi(activity, new Runnable() {
            @Override public void run() {
                // v3.4.1-phone: onFailed shows an AlertDialog — it
                // crashes on a destroyed activity (BadToken). Skip
                // the UI when there is no activity to show it on.
                if (activity.isFinishing() || activity.isDestroyed()) return;
                listener.onFailed(reason);
            }
        });
    }

    /** v3.4.1-phone: one cancel check for every transfer loop.
     *  The dialog's Cancel button sets the per-copy flag; the
     *  TransferService notification's Cancel action sets the
     *  service-wide flag (the user may have minimised the app and
     *  only has the notification). Either one stops the copy. The
     *  service flag is cleared by TransferService.begin(), so a
     *  later copy never inherits an old cancel. */
    protected static boolean isCancelled(java.util.concurrent.atomic.AtomicBoolean cancelled) {
        return cancelled.get() || TransferService.isCancelRequested();
    }

    protected static void runOnUi(Activity activity, Runnable r) {
        if (activity == null) return;
        try {
            activity.runOnUiThread(r);
        } catch (Exception ignored) {}
    }
}
