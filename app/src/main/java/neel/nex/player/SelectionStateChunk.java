package neel.nex.player;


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
/** Chunk of SelectionManager — split for size only; behavior identical to the
 *  original single file. See SelectionManager for the assembled class. */
abstract class SelectionStateChunk {
    protected final BrowserActivity activity;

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
    protected android.app.ProgressDialog batchDeleteProgress = null;

    SelectionStateChunk(BrowserActivity activity) {
        this.activity = activity;
    }

    /** v2.2-phone: run the delete itself (after confirm + permission +
     *  sign-in), with the shared listener below. */
    /** R10: items mid-transfer cannot be renamed/deleted/moved/
     *  shared until it finishes (see TransferService registry). */
}
