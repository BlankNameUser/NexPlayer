package neel.nex.player;

import android.app.AlertDialog;
import android.view.View;
import android.widget.TextView;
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
class SelectionManager  extends SelectionBatchDeleteChunk {
    SelectionManager(BrowserActivity activity) { super(activity); }
    boolean isSelectable(MediaItem item) {
        if (item == null || item.uri == null) return false;
        if (item.uri.startsWith("nexplayer://")) return false;
        if (activity.mode == BrowserActivity.MODE_LOCAL) return false; // server list + shares list
        if (activity.mode == BrowserActivity.MODE_MODULE) return false; // 5.3: read-only DLNA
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
    protected void exitSelectionMode() {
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

    protected boolean allEligibleSelected() {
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
    protected boolean barShownFor = false;

    protected void updateSelectionBar() {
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

    protected void setVisible(int id, boolean on) {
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
    protected List<MediaItem> selectedItems() {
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
    protected FileCopier.Listener copyListener() {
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
    protected void restoreSourceCreds() {
        activity.smbUser = pendingCopySrcUser;
        activity.smbPass = pendingCopySrcPass;
        activity.syncAdapterCreds();
    }
}
