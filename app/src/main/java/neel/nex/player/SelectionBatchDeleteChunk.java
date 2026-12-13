package neel.nex.player;

import android.app.AlertDialog;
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
abstract class SelectionBatchDeleteChunk extends SelectionTransferChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void exitSelectionMode();
    protected SelectionBatchDeleteChunk(BrowserActivity activity) { super(activity); }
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
    protected FileDeleter.BatchListener batchDeleteListener() {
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

    protected void showBatchDeleteProgress() {
        dismissBatchDeleteProgress();
        batchDeleteProgress = new android.app.ProgressDialog(activity);
        batchDeleteProgress.setMessage(activity.getString(R.string.delete_progress));
        batchDeleteProgress.setIndeterminate(true);
        batchDeleteProgress.setCancelable(false);
        batchDeleteProgress.show();
    }

    protected void dismissBatchDeleteProgress() {
        if (batchDeleteProgress != null) {
            try { batchDeleteProgress.dismiss(); } catch (Exception ignored) {}
            batchDeleteProgress = null;
        }
    }

    /** v2.5-phone: can this row be selected at all? Server rows,
     *  share roots, the scan row and storage roots are never
     *  selectable (they are not deletable either). Everything else
     *  in a real folder — files and folders — can. */
}
