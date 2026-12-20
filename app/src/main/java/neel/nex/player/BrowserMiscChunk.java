package neel.nex.player;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.view.View;
import android.widget.Toast;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Folder browser — internal storage, Local Network (SMB servers/shares) and
 * SMB shares. List + grid views, local thumbnails, next-episode
 * auto-highlight, pin-to-home favourites. v8: the blurred glimpse header
 * is DELETED (it was a 140dp band that showed a black cached frame —
 * "why does it exist?" — it served no purpose the list itself does not).
 */
/** Chunk of BrowserActivity — split for size only; behavior identical to the
 *  original single file. See BrowserActivity for the assembled class. */
abstract class BrowserMiscChunk extends BrowserStateChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void askCredentialsForServer(final String host);
    protected abstract void load();
    protected abstract void loadShares(final String host);
    protected abstract void pushPickNav();
    static String breadcrumbFor(String uri) {
        return breadcrumbFor(uri, "Phone");
    }

    static String breadcrumbFor(String uri, String phoneLabel) {
        if (uri == null || uri.isEmpty() || uri.startsWith("nexplayer://")) return "";
        String path;
        if (uri.startsWith("smb://")) {
            path = uri.substring(6);
            int at = path.indexOf('@');
            int slash = path.indexOf('/');
            if (at >= 0 && (slash < 0 || at < slash)) path = path.substring(at + 1); // never show a login
        } else {
            // Static helper (CopySheet calls it): no Context here,
            // primaryStorageRoot(null) yields the same path.
            String root = BottomNav.primaryStorageRoot(null);
            path = uri.startsWith(root) ? phoneLabel + uri.substring(root.length()) : uri;
        }
        boolean smb = uri.startsWith("smb://");
        StringBuilder out = new StringBuilder();
        for (String part : path.split("/")) {
            if (part.isEmpty()) continue;
            if (out.length() > 0) out.append(" \u203A ");
            // 4.1 R12f: only SMB segments are percent-encoded, and
            // URLDecoder is form decoding — it turned a literal '+'
            // into a space ("A+B" showed "A B"). Protect '+' first,
            // as HomeActivity/PlaybackLauncher already do. Local
            // path segments are shown exactly as they are.
            if (smb) {
                try {
                    part = java.net.URLDecoder.decode(part.replace("+", "%2B"), "UTF-8");
                } catch (Exception ignored) {}
            }
            out.append(part);
        }
        return out.toString();
    }

    /** Keep the last card clear of the gesture bar
     *  on screens with no bottom nav / action bar / picker footer
     *  (those bars already sit above it). The inset is read once
     *  and re-applied whenever a load finishes, since bar
     *  visibility changes with mode and selection. */
    protected void applyListInsets() {
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(listView,
                new androidx.core.view.OnApplyWindowInsetsListener() {
                    @Override public androidx.core.view.WindowInsetsCompat onApplyWindowInsets(
                            View v, androidx.core.view.WindowInsetsCompat insets) {
                        navBarInset = insets.getInsets(
                                androidx.core.view.WindowInsetsCompat.Type.navigationBars()).bottom;
                        updateListBottomPadding();
                        return insets;
                    }
                });
    }

    protected void updateListBottomPadding() {
        if (listView == null) return;
        // Post: the overlap maths below needs final layout, which
        // the inset callback can precede.
        listView.post(new Runnable() {
            @Override public void run() {
                if (isFinishing() || isDestroyed()) return;
                boolean ownBar = findViewById(R.id.bottomNav).getVisibility() == View.VISIBLE
                        || findViewById(R.id.selectionActions).getVisibility() == View.VISIBLE
                        || findViewById(R.id.pickFooter).getVisibility() == View.VISIBLE;
                int base = Math.round((pickMode ? 8 : 16)
                        * getResources().getDisplayMetrics().density);
                int extra = 0;
                if (!ownBar && navBarInset > 0) {
                    // Only the part of the gesture bar that actually
                    // overlaps the list needs padding: with the decor
                    // fitting system windows the window already ends
                    // above it (overlap 0 — adding the full inset
                    // would just leave a gap); edge-to-edge it
                    // overlaps by the whole inset.
                    android.graphics.Rect frame = new android.graphics.Rect();
                    getWindow().getDecorView().getWindowVisibleDisplayFrame(frame);
                    int[] loc = new int[2];
                    listView.getLocationOnScreen(loc);
                    int overlap = (loc[1] + listView.getHeight()) - frame.bottom;
                    extra = Math.max(0, Math.min(navBarInset, overlap));
                }
                listView.setPadding(listView.getPaddingStart(), listView.getPaddingTop(),
                        listView.getPaddingEnd(), base + extra);
            }
        });
    }

    protected void toggleViewMode() {
        if (adapter.getMode() == MediaAdapter.MODE_LIST) {
            adapter.setMode(MediaAdapter.MODE_GRID);
            listView.setLayoutManager(new GridLayoutManager(this, 2));
            ((android.widget.ImageButton) findViewById(R.id.btnViewMode)).setImageResource(R.drawable.ic_list);
            findViewById(R.id.btnViewMode).setContentDescription(getString(R.string.browser_list_view));
        } else {
            adapter.setMode(MediaAdapter.MODE_LIST);
            listView.setLayoutManager(new LinearLayoutManager(this));
            ((android.widget.ImageButton) findViewById(R.id.btnViewMode)).setImageResource(R.drawable.ic_grid);
            findViewById(R.id.btnViewMode).setContentDescription(getString(R.string.browser_grid_view));
        }
    }

    protected void togglePin() {
        if (currentUri == null) return;
        Prefs prefs = new Prefs(this);
        String title = ((TextView) findViewById(R.id.tvTitle)).getText().toString();
        String entry = title + "|" + currentUri;
        boolean added;
        // v3.2: favourites are an ordered list now — pinning
        // APPENDS at the end (first pinned = first shown),
        // unpinning removes just that entry and keeps the
        // rest in place.
        // v3.4: matched on the URI alone, so the same folder opened
        // under a different title is still recognised as pinned.
        if (prefs.isFavoriteUri(currentUri)) {
            prefs.removeFavoriteUri(currentUri);
            added = false;
        } else {
            prefs.addFavorite(entry);
            added = true;
        }
        updatePinButton();
        // v15: the star used to toggle SILENTLY — no animation, no
        // toast, and the icon never changed, so nobody could tell
        // whether the pin applied or reverted. Now: a pop animation
        // on the star + a toast, ONLY for favourite add/remove.
        android.view.View star = findViewById(R.id.btnPin);
        if (star != null) {
            android.view.animation.ScaleAnimation pop = new android.view.animation.ScaleAnimation(
                    1f, 1.35f, 1f, 1.35f,
                    android.view.animation.Animation.RELATIVE_TO_SELF, 0.5f,
                    android.view.animation.Animation.RELATIVE_TO_SELF, 0.5f);
            pop.setDuration(140);
            pop.setRepeatMode(android.view.animation.Animation.REVERSE);
            pop.setRepeatCount(1);
            star.startAnimation(pop);
        }
        Toast.makeText(this,
                added ? R.string.browser_added_favorite : R.string.browser_removed_favorite,
                Toast.LENGTH_SHORT).show();
    }

    /** v15: the star shows its state — filled blue when this folder
     *  is pinned, outline when it is not. (ic_star was always the
     *  filled blue star, so pinned and unpinned looked identical.) */
    protected void updatePinButton() {
        android.widget.ImageButton star = findViewById(R.id.btnPin);
        if (star == null || currentUri == null) return;
        // 5.3: a DLNA folder can't be a Home favourite.
        if (mode == MODE_MODULE) { star.setVisibility(android.view.View.GONE); return; }
        boolean pinned = new Prefs(this).isFavoriteUri(currentUri);
        star.setImageResource(pinned ? R.drawable.ic_star : R.drawable.ic_star_outline);
        // 4.1: header icons are nexText; a pinned star is the accent.
        androidx.core.widget.ImageViewCompat.setImageTintList(star,
                android.content.res.ColorStateList.valueOf(Themes.color(this,
                        pinned ? R.attr.nexAccentFg : R.attr.nexText)));
        star.setContentDescription(getString(pinned
                ? R.string.browser_unpin_home : R.string.browser_pin_home));
    }

    /** v2.5-phone: long-press NEVER favourites anything any more —
     *  it enters multi-select mode (or toggles, when already in
     *  it). The star (btnPin) is the ONLY way to favourite a
     *  folder, exactly as before. Server rows keep the saved-login
     *  menu below; share roots and the scan row are never selectable
     *  or deletable, so long-press does nothing on them. Inside the
     *  destination picker a long-press still does nothing. */
    protected void onItemLongClick(final MediaItem item) {
        // v2.4-phone: inside the destination picker a long-press
        // does nothing — the picker only picks folders.
        if (pickMode) return;
        // 5.3: a module's Network row (DLNA server): its menu (Forget).
        if (mode == MODE_LOCAL && !showingShares && item.sourceRowId != null) {
            itemMenu.show(item);
            return;
        }
        // v12: long-press a server row in Local Network to forget its
        // saved login (or sign in as a different user).
        if (mode == MODE_LOCAL && !showingShares && item.uri != null
                && item.uri.startsWith("smb://") && SmbClient.isServerRoot(item.uri)) {
            final String host = SmbClient.hostOf(item.uri);
            String[] saved = new Prefs(this).credsFor(host);
            if (saved == null) { askCredentialsForServer(host); return; }
            // 4.5.0: Forget is a TOTAL WIPE for this host (login,
            // history, track memory, favourites, caches — see
            // DataWipe), and the dialog says so plainly.
            new AlertDialog.Builder(this)
                    .setTitle(getString(R.string.v450_forget_title, host))
                    .setMessage(getString(R.string.v450_forget_msg, host))
                    .setPositiveButton(R.string.v450_forget_confirm, new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int which) {
                            forgetServer(host);
                        }
                    })
                    .setNegativeButton(R.string.browser_sign_in_other, new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int which) {
                            askCredentialsForServer(host);
                        }
                    })
                    .setNeutralButton(R.string.browser_cancel, null)
                    .show();
            return;
        }
        // v2.5-phone: the server list, the shares list (share roots)
        // and the scan row are not selectable — long-press does
        // nothing on them. Only real folder contents can be selected.
        if (!selection.isSelectable(item)) return;
        selection.enterSelectionMode();
        selection.toggleSelection(item);
    }

    /** 4.5.0: forget a server completely (DataWipe.purgeHost).
     *  In-memory browsing state for the host is dropped first and
     *  the listing generation bumped, so a listing still in flight
     *  can neither show its old folders/files nor re-save its
     *  login on success; then the wipe runs off the UI thread and
     *  the server list reloads from what is actually saved now. */
    protected void forgetServer(final String host) {
        listingGen++;
        loading = false;
        shownListingKey = null;
        credPromptShown = false;
        guestFirstAttempt = false;
        sharePromptShown = false;
        lastErrorDetails = null;
        String normalized = DataWipe.normalizeHost(host);
        if (normalized.equals(DataWipe.normalizeHost(sharesHost))
                || normalized.equals(DataWipe.normalizeHost(currentUri))) {
            smbUser = "";
            smbPass = "";
            if (adapter != null) adapter.setSmbCreds("", "");
        }
        if (pendingApkItem != null
                && DataWipe.keyMatchesHosts(pendingApkItem.uri,
                        java.util.Collections.singleton(normalized))) {
            pendingApkItem = null;
        }
        if (playback != null && playback.returningFromPlayerUri != null
                && DataWipe.keyMatchesHosts(playback.returningFromPlayerUri,
                        java.util.Collections.singleton(normalized))) {
            playback.returningFromPlayerUri = null;
        }
        if (selection != null) selection.purgeHost(normalized);
        if (adapter != null) adapter.setItems(new ArrayList<MediaItem>());
        new Thread(new Runnable() {
            @Override public void run() {
                DataWipe.purgeHost(selfBrowserActivity(), host);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        Toast.makeText(selfBrowserActivity(),
                                getString(R.string.v450_forgotten_toast, host),
                                Toast.LENGTH_LONG).show();
                        updatePinButton();
                        load();
                    }
                });
            }
        }).start();
    }

    // ---------------------------------------------------------------
    // v2.4-phone: DESTINATION PICKER (pick mode). One activity,
    // in-place navigation — every folder level pushes a PickNav and
    // reloads the same list, so Back walks up instead of leaving.
    // The picker reaches all three storages: Internal folders,
    // SMB servers/shares/folders (sign-in works here, same as the
    // normal browser), and attached OTG volumes. The "Copy here"
    // button returns the current folder as the destination.
    // ---------------------------------------------------------------

    /** v2.4-phone: tap in pick mode. Root markers navigate to a
     *  storage; a server shows its shares; a share opens as an SMB
     *  folder; a folder is entered; a file only gets a hint (pick
     *  a folder, not a file). */
    void onPickItemClick(MediaItem item) {
        if (item == null || item.uri == null) return;
        if ("nexplayer://root-internal".equals(item.uri)) {
            pushPickNav();
            pickRoot = false;
            pickUsbList = false;
            mode = MODE_INTERNAL;
            currentUri = BottomNav.primaryStorageRoot(this);
            showingShares = false;
            sharesHost = "";
            load();
            return;
        }
        if ("nexplayer://root-local".equals(item.uri)) {
            pushPickNav();
            pickRoot = false;
            pickUsbList = false;
            mode = MODE_LOCAL;
            showingShares = false;
            sharesHost = "";
            load();
            return;
        }
        if ("nexplayer://root-usb".equals(item.uri)) {
            pushPickNav();
            pickRoot = false;
            pickUsbList = true;
            load();
            return;
        }
        if (pickUsbList && !item.isSmb) {
            // A USB volume from the volume list — enter it as a
            // local folder rooted at the mount path.
            pushPickNav();
            pickUsbList = false;
            mode = MODE_INTERNAL;
            currentUri = item.uri;
            showingShares = false;
            load();
            return;
        }
        if (mode == MODE_LOCAL && !showingShares) {
            // A server row — show its shares in place (same
            // guest-first flow as the normal browser).
            sharesHost = SmbClient.hostOf(item.uri);
            String[] saved = new Prefs(this).credsFor(sharesHost);
            boolean haveSaved = saved != null;
            if (haveSaved) { smbUser = saved[0]; smbPass = saved[1]; }
            if (!haveSaved) {
                credPromptShown = false;
                guestFirstAttempt = true;
                smbUser = "";
                smbPass = "";
            }
            pushPickNav();
            showingShares = true;
            if (!pickMode) ((TextView) findViewById(R.id.tvTitle)).setText(
                        getString(R.string.browser_shares_on, sharesHost));
            adapter.setPickKind("share");
            loadShares(sharesHost);
            return;
        }
        if (mode == MODE_LOCAL && showingShares) {
            // A share — open it as an SMB folder, in place.
            pushPickNav();
            mode = MODE_SMB;
            currentUri = item.uri;
            showingShares = false;
            load();
            return;
        }
        if (item.isDirectory) {
            pushPickNav();
            currentUri = item.uri;
            load();
            return;
        }
        Toast.makeText(this, R.string.copy_choose_folder,
                Toast.LENGTH_SHORT).show();
    }

    /** v2.4-phone: remember the current pick level before moving
     *  deeper, so Back can restore it exactly. */
}
