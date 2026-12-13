package neel.nex.player;

import android.app.AlertDialog;
import android.widget.Toast;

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
abstract class SelectionDeleteChunk extends SelectionStateChunk {
    protected SelectionDeleteChunk(BrowserActivity activity) { super(activity); }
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
    protected FileDeleter.Listener deleteListener() {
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
}
