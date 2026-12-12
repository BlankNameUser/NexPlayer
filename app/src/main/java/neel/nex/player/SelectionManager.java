package neel.nex.player;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashSet;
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
final class SelectionManager {
    private final BrowserActivity activity;

    /** v2.5-phone: multi-select state — the URIs selected in THIS
     *  folder's activity (selection lives in one folder only;
     *  opening a subfolder is a new activity with no selection). */
    final LinkedHashSet<String> selectedUris = new LinkedHashSet<>();
    boolean selectionMode = false;
    /** v2.2-phone: true ONLY when pendingDeleteItem was set by the
     *  delete flow's onNeedsSignIn (not by a plain long-press). The
     *  sign-in resume in openAfterSignIn consumes the pending delete
     *  only when this is true — a stale long-press pending item must
     *  never delete a file as a side effect of an unrelated sign-in. */
    MediaItem pendingDeleteItem = null;
    boolean pendingDeleteNeedsSignIn = false;
    /** v2.5-phone: a batch DELETE that is waiting on sign-in or a
     *  permission — same shape as the single-item pendings. */
    List<MediaItem> pendingDeleteItems = null;
    boolean pendingDeleteBatchNeedsSignIn = false;
    /** v2.4-phone: a COPY that is waiting on the destination
     *  picker (user has not chosen a folder yet) or on a sign-in.
     *  Source login is snapshotted at copy start so a later
     *  sign-in for the DESTINATION side cannot overwrite it (the
     *  activity's smbUser/smbPass fields hold whichever login was
     *  typed last). pendingCopySide says which side needed the
     *  sign-in ("source" / "destination", FileCopier constants);
     *  pendingCopyNeedsSignIn is true ONLY when the pending copy
     *  really came from the copy flow's onNeedsSignIn. */
    MediaItem pendingCopyItem = null;
    String pendingCopySrcUser = "", pendingCopySrcPass = "";
    String pendingCopyDestUri = null;
    boolean pendingCopyDestIsSmb = false;
    String pendingCopyDestUser = "", pendingCopyDestPass = "";
    String pendingCopyDestTitle = "";
    boolean pendingCopyNeedsSignIn = false;
    String pendingCopySide = "";
    /** v2.5-phone: a batch COPY that is waiting on the destination
     *  picker, a sign-in or a permission. pendingCopyItem is the
     *  single file of a v2.4-style copy (one file, no folders);
     *  pendingCopyItems is the whole selection otherwise. */
    List<MediaItem> pendingCopyItems = null;
    boolean pendingCopyBatchNeedsSignIn = false;
    /** v2.5-phone: the indeterminate "Deleting…" dialog while a
     *  batch delete runs (the batch itself has no progress UI). */
    private android.app.ProgressDialog batchDeleteProgress = null;

    SelectionManager(BrowserActivity activity) {
        this.activity = activity;
    }

    /** v2.2-phone: run the delete itself (after confirm + permission +
     *  sign-in), with the shared listener below. */
    /** R10: items mid-transfer cannot be renamed/deleted/moved/
     *  shared until it finishes (see TransferService registry). */
    boolean anyInFlight(List<MediaItem> items) {
        if (items != null) {
            for (MediaItem it : items) {
                if (it != null && TransferService.isInFlight(it.uri)) {
                    Toast.makeText(activity, R.string.fileops_in_transfer,
                            Toast.LENGTH_LONG).show();
                    return true;
                }
            }
        }
        return false;
    }

    void deleteFileNow(final MediaItem item, boolean allowSignInAsk) {
        if (item != null && TransferService.isInFlight(item.uri)) {
            Toast.makeText(activity, R.string.fileops_in_transfer, Toast.LENGTH_LONG).show();
            return;
        }
        FileDeleter.deleteNow(activity, item, activity.currentUri, activity.smb,
                activity.smbUser, activity.smbPass, allowSignInAsk, deleteListener());
    }

    /** v2.2-phone: the delete callbacks. Success: the row is gone —
     *  re-list the folder so badges/chip/Up-next re-sync, and clear
     *  the Up-next return flag if the deleted file was the one just
     *  played. Failure: the REAL reason, in a dialog, never a toast
     *  the user might miss. Sign-in needed: ask once (pendingDelete
     *  flow — openAfterSignIn retries with the login just typed). */
    private FileDeleter.Listener deleteListener() {
        return new FileDeleter.Listener() {
            @Override public void onDeleted(MediaItem item) {
                pendingDeleteItem = null;
                pendingDeleteNeedsSignIn = false;
                if (item.uri != null && item.uri.equals(activity.playback.returningFromPlayerUri)) {
                    activity.playback.returningFromPlayerUri = null;
                }
                Toast.makeText(activity,
                        activity.getString(R.string.sel_deleted_one, item.name),
                        Toast.LENGTH_SHORT).show();
                activity.load();
            }
            @Override public void onFailed(MediaItem item, String reason) {
                pendingDeleteItem = null;
                pendingDeleteNeedsSignIn = false;
                // v2.5-phone: a partial folder delete leaves some
                // entries behind — reload so the list shows what is
                // actually still there (harmless for a failed file
                // delete too).
                activity.load();
                new AlertDialog.Builder(activity)
                        .setTitle(R.string.delete_failed_title)
                        .setMessage(reason)
                        .setPositiveButton(android.R.string.ok, null)
                        .show();
            }
            @Override public void onNeedsSignIn(MediaItem item) {
                pendingDeleteItem = item;
                pendingDeleteNeedsSignIn = true;
                activity.askCredentialsForServer(SmbClient.hostOf(item.uri));
            }
        };
    }

    /** v2.4-phone: start a COPY — snapshot the SOURCE login (the
     *  destination picker will overwrite the activity's smbUser /
     *  smbPass fields with the DESTINATION login while navigating,
     *  and the copy must not lose the source one), then open the
     *  destination picker. The copy itself runs in onActivityResult
     *  once a folder is picked. v2.5-phone: the copy is a LIST now
     *  (the whole selection) — one file still takes the v2.4
     *  single-file path there, anything else takes the batch path. */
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

    private void startTransferFlow(List<MediaItem> items, boolean move) {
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
    private FileCopier.BatchListener batchCopyListener() {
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
    private void finishMove(int copied, List<String> failures, List<String> skipped,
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

    private boolean sizeChanged(MediaItem it) {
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

    private void deleteMoveOriginals(final List<MediaItem> items, final List<MediaItem> safe,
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
    private void migrateAfterMoveDelete(final List<MediaItem> items, final List<String> changed,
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
    void deleteItemsNow(final List<MediaItem> items, boolean allowSignInAsk) {
        if (anyInFlight(items)) return;
        pendingDeleteItems = new ArrayList<>(items);
        pendingDeleteBatchNeedsSignIn = false;
        if (activity.playback.returningFromPlayerUri != null) {
            for (MediaItem it : items) {
                if (activity.playback.returningFromPlayerUri.startsWith(
                        it.isSmb ? SmbClient.stripCredentials(it.uri) : it.uri)) {
                    activity.playback.returningFromPlayerUri = null;
                    break;
                }
            }
        }
        boolean started = FileDeleter.deleteItems(activity, items, activity.currentUri,
                activity.smb, activity.smbUser, activity.smbPass,
                allowSignInAsk, batchDeleteListener());
        if (started) showBatchDeleteProgress();
    }

    /** v2.5-phone: the batch delete callbacks. Success: the rows
     *  are gone — reload so badges/chip/Up-next re-sync. Partial:
     *  an honest summary dialog ("Deleted X of N items" + the real
     *  reasons). Sign-in needed: ask once (openAfterSignIn retries
     *  with the login just typed). */
    private FileDeleter.BatchListener batchDeleteListener() {
        return new FileDeleter.BatchListener() {
            @Override public void onFinished(int deleted, List<String> failures) {
                dismissBatchDeleteProgress();
                final int total = pendingDeleteItems == null ? deleted : pendingDeleteItems.size();
                pendingDeleteItems = null;
                pendingDeleteBatchNeedsSignIn = false;
                exitSelectionMode();
                activity.load();
                if (failures.isEmpty()) {
                    Toast.makeText(activity,
                            activity.getString(R.string.sel_deleted, deleted),
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                StringBuilder msg = new StringBuilder();
                msg.append(activity.getString(R.string.sel_delete_partial_title, deleted, total));
                msg.append("\n\n");
                for (int i = 0; i < failures.size(); i++) {
                    if (i > 0) msg.append("\n");
                    msg.append("• ").append(failures.get(i));
                }
                new AlertDialog.Builder(activity)
                        .setTitle(R.string.delete_failed_title)
                        .setMessage(msg.toString())
                        .setPositiveButton(android.R.string.ok, null)
                        .show();
            }
            @Override public void onNeedsSignIn() {
                dismissBatchDeleteProgress();
                pendingDeleteBatchNeedsSignIn = true;
                String host = "";
                if (pendingDeleteItems != null && !pendingDeleteItems.isEmpty()) {
                    host = SmbClient.hostOf(pendingDeleteItems.get(0).uri);
                }
                activity.askCredentialsForServer(host);
            }
        };
    }

    private void showBatchDeleteProgress() {
        dismissBatchDeleteProgress();
        batchDeleteProgress = new android.app.ProgressDialog(activity);
        batchDeleteProgress.setMessage(activity.getString(R.string.delete_progress));
        batchDeleteProgress.setIndeterminate(true);
        batchDeleteProgress.setCancelable(false);
        batchDeleteProgress.show();
    }

    private void dismissBatchDeleteProgress() {
        if (batchDeleteProgress != null) {
            try { batchDeleteProgress.dismiss(); } catch (Exception ignored) {}
            batchDeleteProgress = null;
        }
    }

    /** v2.5-phone: can this row be selected at all? Server rows,
     *  share roots, the scan row and storage roots are never
     *  selectable (they are not deletable either). Everything else
     *  in a real folder — files and folders — can. */
    boolean isSelectable(MediaItem item) {
        if (item == null || item.uri == null) return false;
        if (item.uri.startsWith("nexplayer://")) return false;
        if (activity.mode == BrowserActivity.MODE_LOCAL) return false; // server list + shares list
        if (activity.mode == BrowserActivity.MODE_SMB
                && SmbClient.isServerRoot(activity.currentUri)) return false; // shares list
        return !FileDeleter.isStorageRoot(activity, item);
    }

    /** 4.5.0: forget a server — drop its selected URIs and any
     *  pending copy/move state (item + logins) belonging to it, so
     *  a forgotten login cannot be reused by a later transfer. */
    void purgeHost(String normalizedHost) {
        java.util.Set<String> hosts =
                java.util.Collections.singleton(normalizedHost);
        java.util.Iterator<String> it = selectedUris.iterator();
        while (it.hasNext()) {
            if (DataWipe.keyMatchesHosts(it.next(), hosts)) it.remove();
        }
        if (selectedUris.isEmpty() && selectionMode) exitSelectionMode();
        else if (activity.adapter != null) {
            activity.adapter.setSelectedUris(selectedUris);
        }
        boolean pendingHit = pendingCopyItem != null
                && DataWipe.keyMatchesHosts(pendingCopyItem.uri, hosts);
        if (!pendingHit && pendingCopyItems != null) {
            for (MediaItem item : pendingCopyItems) {
                if (item != null && DataWipe.keyMatchesHosts(item.uri, hosts)) {
                    pendingHit = true;
                    break;
                }
            }
        }
        if (!pendingHit && pendingCopyDestUri != null
                && DataWipe.keyMatchesHosts(pendingCopyDestUri, hosts)) {
            pendingHit = true;
        }
        if (pendingDeleteItem != null
                && DataWipe.keyMatchesHosts(pendingDeleteItem.uri, hosts)) {
            pendingDeleteItem = null;
            pendingDeleteNeedsSignIn = false;
        }
        if (pendingDeleteItems != null) {
            for (MediaItem item : pendingDeleteItems) {
                if (item != null && DataWipe.keyMatchesHosts(item.uri, hosts)) {
                    pendingDeleteItems = null;
                    pendingDeleteBatchNeedsSignIn = false;
                    break;
                }
            }
        }
        if (pendingHit) {
            pendingCopyItem = null;
            pendingCopyItems = null;
            pendingCopySrcUser = "";
            pendingCopySrcPass = "";
            pendingCopyDestUri = null;
            pendingCopyDestIsSmb = false;
            pendingCopyDestUser = "";
            pendingCopyDestPass = "";
            pendingCopyDestTitle = "";
            pendingCopyNeedsSignIn = false;
            pendingCopyBatchNeedsSignIn = false;
            pendingCopySide = "";
        }
    }

    void enterSelectionMode() {
        if (selectionMode) return;
        selectionMode = true;
        updateSelectionBar();
    }

    /** v2.5-phone: leave selection mode — nothing stays selected.
     *  Safe to call when not selecting (a no-op then, except the
     *  adapter clear, which is also harmless). */
    void exitSelectionMode() {
        selectionMode = false;
        selectedUris.clear();
        if (activity.adapter != null) activity.adapter.clearSelection();
        updateSelectionBar();
    }

    void toggleSelection(MediaItem item) {
        if (item == null || item.uri == null) return;
        if (selectedUris.contains(item.uri)) {
            selectedUris.remove(item.uri);
            activity.adapter.setItemSelected(item.uri, false);
        } else {
            selectedUris.add(item.uri);
            activity.adapter.setItemSelected(item.uri, true);
        }
        if (selectedUris.isEmpty()) exitSelectionMode();
        else updateSelectionBar();
    }

    /** v2.5-phone: Select all / Deselect all — every selectable
     *  item in THIS folder (files + folders mixed). When everything
     *  selectable is already selected, it deselects all instead. */
    void toggleSelectAll() {
        if (allEligibleSelected()) {
            selectedUris.clear();
        } else {
            for (MediaItem it : activity.adapter.getItems()) {
                if (isSelectable(it)) selectedUris.add(it.uri);
            }
        }
        activity.adapter.setSelectedUris(selectedUris);
        if (selectedUris.isEmpty()) exitSelectionMode();
        else updateSelectionBar();
    }

    private boolean allEligibleSelected() {
        boolean any = false;
        for (MediaItem it : activity.adapter.getItems()) {
            if (!isSelectable(it)) continue;
            any = true;
            if (!selectedUris.contains(it.uri)) return false;
        }
        return any;
    }

    /** v2.5-phone: refresh the bar (count + Select-all label) for
     *  the current selection. */
    /** 4.1: rows hide their ⋮ while selecting — redraw them all
     *  when selection mode starts or ends. */
    private boolean barShownFor = false;

    private void updateSelectionBar() {
        if (barShownFor != selectionMode && activity.adapter != null) {
            barShownFor = selectionMode;
            activity.adapter.setSelectionActive(selectionMode);
            activity.adapter.notifyDataSetChanged();
        }
        View bar = activity.findViewById(R.id.selectionBar);
        if (bar == null) return;
        bar.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        // 4.1: multi-select replaces the folder header with the
        // selection header and adds the bottom action bar (design §4.8).
        setVisible(R.id.headerBar, !selectionMode);
        setVisible(R.id.selectionActions, selectionMode);
        View nav = activity.findViewById(R.id.bottomNav);
        if (nav != null && activity.getIntent().getIntExtra(BrowserActivity.EXTRA_TAB, -1) >= 0) {
            nav.setVisibility(selectionMode ? View.GONE : View.VISIBLE);
        }
        if (!selectionMode) return;
        TextView count = activity.findViewById(R.id.tvSelCount);
        if (count != null) count.setText(
                activity.getString(R.string.sel_count, selectedUris.size()));
        android.widget.Button all = activity.findViewById(R.id.btnSelAll);
        if (all != null) {
            all.setText(allEligibleSelected()
                    ? R.string.sel_deselect_all : R.string.sel_select_all);
        }
    }

    private void setVisible(int id, boolean on) {
        View v = activity.findViewById(id);
        if (v != null) v.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    /** v2.5-phone: after a reload, drop selected URIs that are no
     *  longer in this folder (deleted elsewhere, or a filter
     *  change) and leave selection mode if nothing is left. */
    void pruneSelection() {
        if (!selectionMode) return;
        java.util.Set<String> present = new java.util.HashSet<>();
        for (MediaItem it : activity.adapter.getItems()) present.add(it.uri);
        selectedUris.retainAll(present);
        activity.adapter.setSelectedUris(selectedUris);
        if (selectedUris.isEmpty()) exitSelectionMode();
        else updateSelectionBar();
    }

    /** v2.5-phone: the selected items, in folder order. */
    private List<MediaItem> selectedItems() {
        List<MediaItem> out = new ArrayList<>();
        for (MediaItem it : activity.adapter.getItems()) {
            if (selectedUris.contains(it.uri)) out.add(it);
        }
        return out;
    }

    /** v2.5-phone: Delete the whole selection — one confirm naming
     *  the count (and, for folders, that their contents go too),
     *  then the batch delete. */
    void deleteSelection() {
        List<MediaItem> items = selectedItems();
        if (items.isEmpty()) return;
        int files = 0, folders = 0;
        for (MediaItem it : items) {
            if (it.isDirectory) folders++; else files++;
        }
        String msg = activity.getString(R.string.sel_delete_confirm_msg,
                items.size(), files, folders);
        if (folders > 0) msg += "\n" + activity.getString(R.string.sel_delete_confirm_folders);
        final List<MediaItem> batch = items;
        // 4.1: the design's delete confirm (red icon, stacked buttons).
        ItemMenu.showDeleteConfirm(activity,
                activity.getString(R.string.sel_delete_confirm_title, items.size()), msg,
                () -> deleteItemsNow(batch, true));
    }

    /** v2.5-phone: Copy the whole selection — the destination
     *  picker once, then the batch copy into it. */
    void moveSelection() {
        List<MediaItem> items = selectedItems();
        if (items.isEmpty()) return;
        startMoveFlow(items);
    }

    /** 4.1: Watched — marks the selected videos watched; if they all
     *  already are, marks them unwatched instead (a toggle). */
    void watchedSelection() {
        List<MediaItem> items = selectedItems();
        boolean allWatched = true, anyVideo = false;
        for (MediaItem it : items) {
            if (it.isDirectory || !it.isVideo()) continue;
            anyVideo = true;
            if (!activity.history.isWatched(it.uri)) allWatched = false;
        }
        exitSelectionMode();
        activity.itemMenu.markWatched(items, !(anyVideo && allWatched));
    }

    void copySelection() {
        List<MediaItem> items = selectedItems();
        if (items.isEmpty()) return;
        startCopyFlow(items);
    }

    /** v2.4-phone: run the copy itself (after the destination was
     *  picked, the permission was granted, or a sign-in supplied
     *  the missing login), with the shared listener below. */
    void copyFileNow(final MediaItem item, boolean allowSignInAsk) {
        FileCopier.startCopy(activity, item, activity.currentUri,
                pendingCopySrcUser, pendingCopySrcPass,
                pendingCopyDestUri, pendingCopyDestIsSmb,
                pendingCopyDestUser, pendingCopyDestPass,
                pendingCopyDestTitle, activity.smb, allowSignInAsk, copyListener());
    }

    /** v2.4-phone: the copy callbacks. Success: toast naming the
     *  folder it landed in — the file appears there when the user
     *  browses it. Failure: the REAL reason, in a dialog, never a
     *  toast the user might miss. Sign-in needed: ask once for the
     *  side that needs it (openAfterSignIn retries with the login
     *  just typed). Cancelled: a plain toast, nothing copied. */
    private FileCopier.Listener copyListener() {
        return new FileCopier.Listener() {
            @Override public void onCopied(String destUri, String destTitle) {
                restoreSourceCreds();
                pendingCopyItem = null;
                pendingCopyNeedsSignIn = false;
                Toast.makeText(activity,
                        activity.getString(R.string.copy_done, destTitle),
                        Toast.LENGTH_SHORT).show();
            }
            @Override public void onFailed(String reason) {
                restoreSourceCreds();
                pendingCopyItem = null;
                pendingCopyNeedsSignIn = false;
                new AlertDialog.Builder(activity)
                        .setTitle(R.string.copy_failed_title)
                        .setMessage(reason)
                        .setPositiveButton(android.R.string.ok, null)
                        .show();
            }
            @Override public void onNeedsSignIn(String side) {
                pendingCopySide = side;
                pendingCopyNeedsSignIn = true;
                String host;
                if (FileCopier.SIDE_SOURCE.equals(side)) {
                    host = SmbClient.hostOf(pendingCopyItem.uri);
                } else {
                    host = SmbClient.hostOf(pendingCopyDestUri);
                }
                activity.askCredentialsForServer(host);
            }
            @Override public void onCancelled() {
                restoreSourceCreds();
                pendingCopyItem = null;
                pendingCopyNeedsSignIn = false;
                Toast.makeText(activity,
                        R.string.copy_cancelled, Toast.LENGTH_SHORT).show();
            }
        };
    }

    /** v2.4-phone: a copy that signed in for the DESTINATION host
     *  leaves this activity's smbUser/smbPass holding the
     *  destination login — but this activity browses the SOURCE
     *  folder. Put the source login back when the copy ends, so
     *  thumbnails and the next browse here keep working. */
    private void restoreSourceCreds() {
        activity.smbUser = pendingCopySrcUser;
        activity.smbPass = pendingCopySrcPass;
        activity.syncAdapterCreds();
    }
}
