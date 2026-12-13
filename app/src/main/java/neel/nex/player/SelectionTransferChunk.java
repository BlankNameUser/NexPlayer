package neel.nex.player;

import android.app.AlertDialog;
import android.content.Intent;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** v4.0: the multi-select + delete/copy half of the old god
 *  BrowserActivity — the selection state, the selection bar, and
 *  every delete/copy flow (single + batch, with their sign-in and
 *  permission pendings). The activity owns the mode/URI/credentials
 *  and the sign-in dialogs; this class owns which items are
 *  selected and what Delete/Copy does with them. Moved verbatim
 *  from BrowserActivity — same behaviour, only the home changed.
 *  The pending fields are package-visible because the activity's
 *  onRequestPermissionsResult / onActivityResult / openAfterSignIn
 *  still resume them. */
/** Chunk of SelectionManager — split for size only; behavior identical to the
 *  original single file. See SelectionManager for the assembled class. */
abstract class SelectionTransferChunk extends SelectionDeleteChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void dismissBatchDeleteProgress();
    protected abstract void exitSelectionMode();
    protected abstract void restoreSourceCreds();
    protected abstract void showBatchDeleteProgress();
    protected SelectionTransferChunk(BrowserActivity activity) { super(activity); }
    void startCopyFlow(List<MediaItem> items) {
        startTransferFlow(items, false);
    }

    /** 4.1: Move = the same picker and the same batch copy, then the
     *  originals are deleted — but ONLY when every item copied with no
     *  failure, skip or cancel. Anything less and nothing is deleted. */
    boolean pendingIsMove = false;

    void startMoveFlow(List<MediaItem> items) {
        startTransferFlow(items, true);
    }

    protected void startTransferFlow(List<MediaItem> items, boolean move) {
        if (anyInFlight(items)) return;
        pendingIsMove = move;
        pendingCopyItems = new ArrayList<>(items);
        pendingCopyItem = null;
        pendingCopySrcUser = activity.smbUser;
        pendingCopySrcPass = activity.smbPass;
        pendingCopyDestUri = null;
        pendingCopyDestIsSmb = false;
        pendingCopyDestUser = "";
        pendingCopyDestPass = "";
        pendingCopyDestTitle = "";
        pendingCopyNeedsSignIn = false;
        pendingCopyBatchNeedsSignIn = false;
        pendingCopySide = "";
        Intent i = new Intent(activity, BrowserActivity.class);
        i.putExtra(BrowserActivity.EXTRA_PICK_MODE, true);
        i.putExtra(BrowserActivity.EXTRA_URI, BrowserActivity.PICK_ROOT_URI);
        i.putExtra(BrowserActivity.EXTRA_TITLE,
                activity.getString(move ? R.string.move_pick_title : R.string.copy_pick_title));
        // 4.1 Phase 4: the picker's header line, "3 items · 6.0 GB"
        // (folder sizes are not known yet, so only files count).
        long bytes = 0;
        for (MediaItem it : items) if (!it.isDirectory && it.size > 0) bytes += it.size;
        String summary = activity.getResources().getQuantityString(R.plurals.n_items,
                items.size(), items.size());
        if (bytes > 0) summary += " \u00B7 " + MediaItem.formatSize(bytes);
        i.putExtra(BrowserActivity.EXTRA_PICK_SUMMARY, summary);
        i.putExtra(BrowserActivity.EXTRA_PICK_MOVE, move);
        activity.startActivityForResult(i, BrowserActivity.REQ_PICK_DEST);
    }

    /** v2.5-phone: run the batch copy itself (after the destination
     *  was picked, the permission was granted, or a sign-in supplied
     *  the missing login), with the shared listener below. */
    void copyItemsNow(boolean allowSignInAsk) {
        if (pendingCopyItems == null || pendingCopyItems.isEmpty()) return;
        FileCopier.startCopyItems(activity, pendingCopyItems, activity.currentUri,
                pendingCopySrcUser, pendingCopySrcPass,
                pendingCopyDestUri, pendingCopyDestIsSmb,
                pendingCopyDestUser, pendingCopyDestPass,
                pendingCopyDestTitle, activity.smb, allowSignInAsk, pendingIsMove,
                batchCopyListener());
    }

    /** v2.5-phone: the batch copy callbacks. Success: toast naming
     *  the folder the items landed in, selection cleared. Failure
     *  (or a skip): an honest summary — how many went, what failed
     *  and why, what was skipped — never a plain toast the user
     *  might miss. Sign-in needed: ask once for the side that needs
     *  it (openAfterSignIn retries with the login just typed).
     *  Cancelled: a plain toast, nothing copied. */
    protected FileCopier.BatchListener batchCopyListener() {
        return new FileCopier.BatchListener() {
            @Override public void onFinished(int copied, List<String> failures,
                                             List<String> skipped,
                                             List<FileCopier.DestinationMapping> destinations) {
                restoreSourceCreds();
                if (pendingIsMove) { finishMove(copied, failures, skipped, destinations); return; }
                final int total = pendingCopyItems == null ? copied : pendingCopyItems.size();
                final String destTitle = pendingCopyDestTitle;
                pendingCopyItems = null;
                pendingCopyBatchNeedsSignIn = false;
                exitSelectionMode();
                if (failures.isEmpty() && skipped.isEmpty()) {
                    Toast.makeText(activity,
                            activity.getString(R.string.sel_copied, copied, destTitle),
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                StringBuilder msg = new StringBuilder();
                msg.append(activity.getString(R.string.sel_copy_partial_title, copied, total));
                if (!skipped.isEmpty()) {
                    msg.append("\n\n").append(activity.getString(
                            R.string.sel_skipped_list, android.text.TextUtils.join(", ", skipped)));
                }
                if (!failures.isEmpty()) {
                    msg.append("\n\n");
                    for (int i = 0; i < failures.size(); i++) {
                        if (i > 0) msg.append("\n");
                        msg.append("• ").append(failures.get(i));
                    }
                }
                new AlertDialog.Builder(activity)
                        .setTitle(R.string.copy_failed_title)
                        .setMessage(msg.toString())
                        .setPositiveButton(android.R.string.ok, null)
                        .show();
            }
            @Override public void onNeedsSignIn(String side) {
                pendingCopySide = side;
                pendingCopyBatchNeedsSignIn = true;
                String host;
                if (FileCopier.SIDE_SOURCE.equals(side)) {
                    host = SmbClient.hostOf(pendingCopyItems.get(0).uri);
                } else {
                    host = SmbClient.hostOf(pendingCopyDestUri);
                }
                activity.askCredentialsForServer(host);
            }
            @Override public void onCancelled() {
                restoreSourceCreds();
                pendingCopyItems = null;
                pendingCopyBatchNeedsSignIn = false;
                pendingIsMove = false;
                Toast.makeText(activity,
                        R.string.copy_cancelled, Toast.LENGTH_SHORT).show();
            }
        };
    }

    /** 4.1: is the picked destination valid for a Move of the
     *  pending items? Not the folder they are already in, and not
     *  inside a folder being moved. Null when fine, else why not. */
    String moveDestProblem(String destUri) {
        if (!pendingIsMove || pendingCopyItems == null || destUri == null) return null;
        // Normalized comparison (R8): credentials stripped, SMB path
        // percent-decoded and case-folded, separators unified, dot
        // segments resolved — "TV/../TV", "%54V" or "tv" cannot
        // disguise the same folder or a move into itself.
        for (MediaItem it : pendingCopyItems) {
            if (FileOps.samePlace(FileOps.parentOf(it), destUri)) {
                return activity.getString(R.string.move_same_folder);
            }
            if (it.isDirectory && FileOps.isSameOrInside(destUri, it.uri)) {
                return activity.getString(R.string.move_into_itself);
            }
        }
        return null;
    }

    /** 4.1: the copy half of a Move is done. Order matters (R1/R2):
     *  snapshot the remembered state, delete the originals, THEN
     *  migrate keys to the ACTUAL destinations FileCopier reported
     *  ("Keep both" names, merged-folder contents) — and only for
     *  sources that are really gone, so a failed/partial delete
     *  leaves surviving originals with their resume positions and
     *  track picks. Anything less than a complete copy keeps every
     *  original and says exactly what happened. The items stay
     *  registered in-flight until this finishes. */
    protected void finishMove(int copied, List<String> failures, List<String> skipped,
                            List<FileCopier.DestinationMapping> destinations) {
        final List<MediaItem> items = pendingCopyItems == null
                ? new ArrayList<MediaItem>() : new ArrayList<>(pendingCopyItems);
        final String destTitle = pendingCopyDestTitle;
        final List<String> srcUris = new ArrayList<>();
        for (MediaItem it : items) srcUris.add(it.uri);
        pendingCopyItems = null;
        pendingCopyBatchNeedsSignIn = false;
        pendingIsMove = false;
        exitSelectionMode();
        if (!failures.isEmpty() || !skipped.isEmpty() || copied < items.size()) {
            TransferService.unregisterInFlight(srcUris);
            StringBuilder why = new StringBuilder();
            why.append(activity.getString(R.string.sel_copy_partial_title, copied, items.size()));
            for (String s : skipped) {
                why.append("\n• ").append(activity.getString(R.string.sel_skipped_one, s));
            }
            for (String f : failures) why.append("\n• ").append(f);
            new AlertDialog.Builder(activity)
                    .setTitle(R.string.move_kept_title)
                    .setMessage(activity.getString(R.string.move_kept_msg, why.toString()))
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            activity.load();
            return;
        }
        final KeyMigrator.Snapshot snap = KeyMigrator.capture(activity,
                FileCopier.toKeyMappings(destinations));
        showBatchDeleteProgress();
        // Identity check first (off the UI thread): a file whose
        // size changed since the copy started is a different,
        // recreated file — deleting by the old URI would delete
        // the wrong thing, so it is kept and reported.
        new Thread(new Runnable() {
            @Override public void run() {
                final List<MediaItem> safe = new ArrayList<>();
                final List<String> changed = new ArrayList<>();
                for (MediaItem it : items) {
                    if (!it.isDirectory && it.size > 0 && sizeChanged(it)) changed.add(it.name);
                    else safe.add(it);
                }
                activity.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        deleteMoveOriginals(items, safe, changed, snap, destTitle, srcUris);
                    }
                });
            }
        }, "nex-move-check").start();
    }

    protected boolean sizeChanged(MediaItem it) {
        try {
            long now;
            if (it.isSmb) {
                String[] c = FileOps.credsFor(activity, it.uri, activity.smbUser, activity.smbPass);
                now = activity.smb.openFile(it.uri,
                        c == null ? "" : c[0], c == null ? "" : c[1]).length();
            } else {
                java.io.File f = new java.io.File(it.uri);
                if (!f.exists()) return false; // already gone: delete is a no-op
                now = f.length();
            }
            return now != it.size;
        } catch (Exception e) {
            return false; // inconclusive: the delete itself reports honestly
        }
    }

    protected void deleteMoveOriginals(final List<MediaItem> items, final List<MediaItem> safe,
                                     final List<String> changed,
                                     final KeyMigrator.Snapshot snap,
                                     final String destTitle, final List<String> srcUris) {
        if (safe.isEmpty()) {
            dismissBatchDeleteProgress();
            migrateAfterMoveDelete(items, changed, new ArrayList<String>(), snap, destTitle, srcUris);
            return;
        }
        boolean started = FileDeleter.deleteItems(activity, safe, activity.currentUri,
                activity.smb, activity.smbUser, activity.smbPass, false,
                new FileDeleter.BatchListener() {
                    @Override public void onFinished(int deleted, final List<String> fails) {
                        migrateAfterMoveDelete(items, changed, fails, snap, destTitle, srcUris);
                    }
                    @Override public void onNeedsSignIn() {
                        dismissBatchDeleteProgress();
                        TransferService.unregisterInFlight(srcUris);
                        if (activity.isFinishing() || activity.isDestroyed()) return;
                        activity.load();
                        new AlertDialog.Builder(activity)
                                .setTitle(R.string.move_kept_title)
                                .setMessage(activity.getString(R.string.move_delete_failed, destTitle)
                                        + "\n• " + activity.getString(R.string.sel_signin_needed_source))
                                .setPositiveButton(android.R.string.ok, null)
                                .show();
                    }
                });
        if (!started) {
            // Permission ask bounced the delete: originals kept,
            // state untouched, items no longer busy.
            dismissBatchDeleteProgress();
            TransferService.unregisterInFlight(srcUris);
            if (!activity.isFinishing() && !activity.isDestroyed()) {
                new AlertDialog.Builder(activity)
                        .setTitle(R.string.move_kept_title)
                        .setMessage(activity.getString(R.string.move_delete_failed, destTitle))
                        .setPositiveButton(android.R.string.ok, null)
                        .show();
                activity.load();
            }
        }
    }

    /** Delete step done: migrate remembered state only for sources
     *  verified gone; survivors keep theirs. Then report honestly. */
    protected void migrateAfterMoveDelete(final List<MediaItem> items, final List<String> changed,
                                        final List<String> fails,
                                        final KeyMigrator.Snapshot snap,
                                        final String destTitle, final List<String> srcUris) {
        new Thread(new Runnable() {
            @Override public void run() {
                java.util.Set<Integer> gone = new java.util.HashSet<>();
                for (int i = 0; i < snap.mappings.size(); i++) {
                    if (!FileCopier.sourceStillExists(activity, snap.mappings.get(i).from,
                            activity.smb, activity.smbUser, activity.smbPass)) {
                        gone.add(i);
                    }
                }
                KeyMigrator.applySnapshot(activity, snap, gone);
                activity.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        dismissBatchDeleteProgress();
                        TransferService.unregisterInFlight(srcUris);
                        if (activity.isFinishing() || activity.isDestroyed()) return;
                        activity.load();
                        if (fails.isEmpty() && changed.isEmpty()) {
                            Toast.makeText(activity, activity.getString(R.string.move_done,
                                    items.size(), destTitle), Toast.LENGTH_SHORT).show();
                            return;
                        }
                        StringBuilder msg = new StringBuilder(activity.getString(
                                R.string.move_original_kept_state, destTitle));
                        for (String c : changed) {
                            msg.append("\n• ").append(activity.getString(
                                    R.string.move_original_changed, c));
                        }
                        for (String f : fails) msg.append("\n• ").append(f);
                        new AlertDialog.Builder(activity)
                                .setTitle(R.string.move_kept_title)
                                .setMessage(msg.toString())
                                .setPositiveButton(android.R.string.ok, null)
                                .show();
                    }
                });
            }
        }, "nex-move-migrate").start();
    }

    /** v2.5-phone: run a batch DELETE (the whole selection) with
     *  the shared listener below. The indeterminate "Deleting…"
     *  dialog shows while the batch runs — FileDeleter.deleteItems
     *  returns false when the batch did NOT start (it bounced to a
     *  permission or sign-in ask instead), and then no dialog shows.
     *  If the current folder itself was deleted... it cannot be —
     *  items are always children of this folder — but if the video
     *  just played was inside a deleted folder, its Up-next return
     *  flag is cleared so no offer points at a gone file. */
}
