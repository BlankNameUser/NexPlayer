package neel.nex.player;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.Toast;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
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
abstract class BrowserAutoplayChunk extends BrowserPickChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void loadShares(final String host);
    /** 5.3: this screen is the Network list (saved servers + module rows). */
    protected abstract boolean isNetworkRoot();
    /** 5.3: tell network-source modules whether the Network list shows. */
    protected abstract void syncNetworkVisible(boolean on);
    protected abstract void openAfterSignIn(String host);
    protected abstract void showListingError(String shortText, String details, boolean showSignInHint);
    protected abstract void updateBreadcrumb();
    protected void autoplayFirst(List<MediaItem> items) {
        MediaItem target = null;
        MediaItem last = history.lastPlayed(items);
        if (last != null && !history.isWatched(last.uri)) target = last;
        if (target == null && adapter.getNextIndex() >= 0) target = items.get(adapter.getNextIndex());
        if (target == null) {
            // R4: first in natural (episode) order, not display order.
            for (MediaItem it : items) {
                if (it.isDirectory || !it.isVideo()) continue;
                if (target == null || ItemSource.naturalCompare(it.name, target.name) < 0) {
                    target = it;
                }
            }
        }
        if (target == null) {
            Toast.makeText(this, R.string.menu_no_videos, Toast.LENGTH_SHORT).show();
            return;
        }
        playback.onItemClick(target);
    }

    protected void load() {
        // Showing a server's shares is loadShares' job — a plain
        // load() here used to fall through to listing a local
        // directory ("/") under the shares title on resume.
        if (mode == MODE_LOCAL && showingShares && !pickRoot) {
            if (pickMode) adapter.setPickKind("share");
            loadShares(sharesHost);
            return;
        }
        loading = true;
        final int gen = ++listingGen;
        // 5.3: module rows (DLNA servers) are read here, on the UI
        // thread — modules are called on the main thread only.
        syncNetworkVisible(isNetworkRoot());
        final List<MediaItem> fModuleRows = isNetworkRoot()
                ? NetworkSourceSlots.rows(NetworkSourceSlots.active(this), this)
                : null;
        // Snapshot every input on the UI thread (see ItemSource).
        final int fMode = mode;
        final String fUri = currentUri, fUser = smbUser, fPass = smbPass;
        final boolean fPick = pickMode, fPickRoot = pickRoot;
        final boolean fPickUsb = pickUsbList, fShares = showingShares;
        final String fListingKey = fMode + "|" + fUri + "|" + fPick
                + "|" + fPickRoot + "|" + fPickUsb + "|" + fShares;
        if (pickMode) adapter.setPickKind(pickUsbList ? "drive" : "");
        updateBreadcrumb();
        if (btnSignIn != null) btnSignIn.setVisibility(View.GONE);
        new Thread(new Runnable() {
            @Override public void run() {
                // v12 safety net: never let a listing failure crash the app.
                // (Non-final locals: a blank final assigned in try
                // cannot also be assigned in catch — javac rejects
                // it as "might already have been assigned".)
                List<MediaItem> items;
                String err;
                String diag;
                try {
                    items = itemSource.loadItems(fMode, fUri, fUser, fPass, fPick, fPickRoot, fPickUsb, fShares, fModuleRows);
                    err = fMode == MODE_MODULE ? NetworkSourceSlots.lastError : smb.lastError();
                    diag = fMode == MODE_MODULE ? null : smb.lastDiagnostics();
                } catch (Throwable t) {
                    items = new ArrayList<>();
                    err = getString(R.string.browser_listing_failed);
                    diag = "unexpected error: " + String.valueOf(t.getMessage());
                }
                final List<MediaItem> fItems = items;
                final String fErr = err;
                final String fDiag = diag;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        // v3.4: the screen may have closed while the work ran.
                        if (isFinishing() || isDestroyed()) return;
                        // R4: a newer listing started meanwhile — this
                        // result is stale and must not overwrite it.
                        if (gen != listingGen) return;
                        loading = false;
                        updateListBottomPadding();
                        // v2.5.8-phone: All Videos shows the live
                        // search filter, not the raw scan — the full
                        // list is kept for re-filtering on keystroke
                        // (applySearchFilter), and a reload must not
                        // wipe an active query.
                        final List<MediaItem> shownItems =
                                searchFilter.shownItemsFor(fMode, fItems);
                        adapter.setItems(shownItems);
                        // 4.1.4: a newly opened folder/list (local,
                        // SMB, favourite, All Videos, picker level)
                        // opens at the top / first file. Reloading
                        // the same listing preserves position — in
                        // particular returning from the player no
                        // longer chases the Up-next episode (below).
                        if (!fListingKey.equals(shownListingKey)) {
                            shownListingKey = fListingKey;
                            listView.scrollToPosition(0);
                        }
                        if (autoplayPending) {
                            autoplayPending = false;
                            autoplayFirst(shownItems);
                        }
                        if (playUriPending != null) {
                            String want = playUriPending;
                            playUriPending = null;
                            for (MediaItem it : shownItems) {
                                if (it.isDirectory || it.uri == null) continue;
                                String u = it.isSmb ? SmbClient.stripCredentials(it.uri) : it.uri;
                                if (want.equals(u)) { playback.onItemClick(it); break; }
                            }
                        }
                        // v2.5-phone: a reload drops selected URIs
                        // that are no longer in this folder, and
                        // leaves selection mode if nothing is left.
                        selection.pruneSelection();
                        emptyView.setVisibility(shownItems.isEmpty() ? View.VISIBLE : View.GONE);
                        if (shownItems.isEmpty()) {
                            // v15 fix 4: a guest folder browse that
                            // COMPLETES with zero items and NO error is
                            // not "empty" — the server lists its shares
                            // to guests but will not show a share's
                            // contents without a login. Dead-ending on
                            // "Nothing here yet" with no prompt is the
                            // bug the author hit in v14 (tap the USB share as guest ->
                            // empty, never asked, had to find the
                            // manual form himself). Treat it as "needs
                            // credentials": offer sign-in right here,
                            // once per visit.
                            boolean guestEmpty = mode == MODE_SMB
                                    && (smbUser == null || smbUser.isEmpty())
                                    && smb.lastNeedsCredentials();
                            if (fErr != null && !fErr.isEmpty()) {
                                // v13: SHORT error on screen; the full
                                // diagnostics wall lives behind Details.
                                showListingError(fErr, fDiag, mode == MODE_SMB);
                                // 5.3: a module folder offers Try again.
                                if (mode == MODE_MODULE && btnSignIn != null) {
                                    btnSignIn.setVisibility(View.VISIBLE);
                                }
                                // v11 fix 1: a failed SMB listing that needs
                                // credentials gets an explicit "Sign in"
                                // button (the diagnostics for a manual
                                // CONNECT live here, in this empty view —
                                // not on the setup screen, whose guest
                                // diagnostics are stale by then).
                                if (mode == MODE_SMB && btnSignIn != null) {
                                    btnSignIn.setVisibility(View.VISIBLE);
                                }
                                // v12: a server-root listing that failed for
                                // credentials must OFFER sign-in by itself —
                                // the manual CONNECT flow lands here. Once
                                // per visit, so it can never loop.
                                if (mode == MODE_SMB && !credPromptShown
                                        && (smb.lastNeedsCredentials()
                                                || fErr.toLowerCase().contains("denied"))) {
                                    credPromptShown = true;
                                    askCredentialsForServer(SmbClient.hostOf(currentUri));
                                }
                            } else if (guestEmpty) {
                                emptyView.setText(R.string.browser_guest_empty);
                                if (btnSignIn != null) btnSignIn.setVisibility(View.VISIBLE);
                                if (btnDetails != null) btnDetails.setVisibility(View.GONE);
                                if (!credPromptShown) {
                                    credPromptShown = true;
                                    askCredentialsForServer(SmbClient.hostOf(currentUri));
                                }
                            } else {
                                // v2.5.8-phone: a search with no
                                // matches says so, instead of the
                                // generic "Nothing here yet".
                                if (mode == MODE_ALL_VIDEOS && searchFilter.searchQuery != null
                                        && !searchFilter.searchQuery.trim().isEmpty()) {
                                    emptyView.setText(getString(
                                            R.string.all_videos_no_match, searchFilter.searchQuery.trim()));
                                } else if (pickMode && isPickFolder()) {
                                    // 4.1 Phase 4: an empty folder is still a destination.
                                    emptyView.setText(R.string.pick_no_subfolders);
                                } else if (mode == MODE_MODULE) {
                                    emptyView.setText(R.string.browser_module_empty);
                                } else {
                                    emptyView.setText(R.string.browser_nothing_here);
                                }
                            }
                        }
                        // 4.1.4: NO auto-scroll to the Up-next episode
                        // on open/reload — the "Up next" badge and the
                        // Last played / Up next pill (a manual tap that
                        // resumes/plays, in PlaybackLauncher) are how
                        // the user jumps there. Next-episode playback
                        // and resume are untouched.
                        playback.updateLastPlayedChip();
                        // v2.4-phone: in pick mode the list change
                        // is also a folder change — refresh the
                        // "Copy here" button + destination title.
                        if (pickMode) updateCopyHereButton();
                        // v1.3: offer the next episode after
                        // coming back from the player — once per return.
                        playback.maybeShowUpNext();
                        // v1-tv3 (TV): after a (re)load the RecyclerView
                        // has no focused child — D-pad arrows do nothing
                        // and the user cannot tell where they are (the
                        // tv2 video opens on a list with NO focus
                        // indicator at all). Land focus on the first
                        // VISIBLE row whenever nothing in this activity
                        // has focus — the first row on open (4.1.4: no
                        // longer the Up-next row), and the row already
                        // on screen when coming back from the player,
                        // so focus never drags the list somewhere new.
                        // Never yank focus away from a header button.
                        if (TvUtil.isTelevision(selfBrowserActivity())
                                && getCurrentFocus() == null) {
                            int firstVisible = -1;
                            RecyclerView.LayoutManager lm0 = listView.getLayoutManager();
                            if (lm0 instanceof LinearLayoutManager) {
                                firstVisible = ((LinearLayoutManager) lm0)
                                        .findFirstVisibleItemPosition();
                            }
                            final int target = firstVisible >= 0 ? firstVisible : 0;
                            listView.post(new Runnable() {
                                @Override public void run() {
                                    if (getCurrentFocus() != null) return;
                                    androidx.recyclerview.widget.RecyclerView.LayoutManager lm =
                                            listView.getLayoutManager();
                                    View row = lm == null ? null
                                            : lm.findViewByPosition(target);
                                    if (row != null) row.requestFocus();
                                    else listView.requestFocus();
                                }
                            });
                        }
                    }
                });
            }
        }).start();
    }

    /** Ask for a server's username/password, then list its shares with them. */
    /** v2.5.6: share-name dialog — shown when a server answered but
     *  listed no shares and no share name is saved for it. The name
     *  the user types is saved (Prefs.setShareName) and the listing
     *  retries with it, so it is typed once, never guessed. Cancel
     *  leaves the error on screen; it never loops by itself. */
    protected void askShareNameForServer(final String host) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        DialogInputs.padDialog(layout);
        final EditText etShare = new EditText(this);
        DialogInputs.style(etShare);
        etShare.setHint(R.string.browser_share_name_hint);
        etShare.setSingleLine(true);
        etShare.setImeOptions(EditorInfo.IME_ACTION_DONE);
        String savedShare = new Prefs(this).shareFor(host);
        if (savedShare != null && !savedShare.isEmpty()) etShare.setText(savedShare);
        TextView hint = new TextView(this);
        hint.setText(R.string.browser_share_name_note);
        hint.setTextSize(13);
        DialogInputs.topMargin(hint, 10);
        layout.addView(etShare);
        layout.addView(hint);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.browser_open_share_title, host))
                .setView(layout)
                .setPositiveButton(R.string.browser_open, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        String share = etShare.getText().toString().trim();
                        if (share.isEmpty()) return;
                        new Prefs(selfBrowserActivity()).setShareName(host, share);
                        loadShares(host);
                    }
                })
                .setNegativeButton(R.string.browser_cancel, null)
                .show();
        etShare.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                            && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    android.widget.Button positive =
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                    if (positive != null) positive.performClick();
                    return true;
                }
                return false;
            }
        });
        android.view.Window win = dialog.getWindow();
        if (win != null) {
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
            WindowManager.LayoutParams lp = win.getAttributes();
            lp.gravity = Gravity.TOP;
            lp.y = (int) (24 * getResources().getDisplayMetrics().density);
            win.setAttributes(lp);
        }
    }

    protected void askCredentialsForServer(final String host) {
        sharesHost = host;
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        DialogInputs.padDialog(layout);
        final EditText etUser = new EditText(this);
        DialogInputs.style(etUser);
        etUser.setHint(R.string.browser_username);
        // v1-tv4 (TV keyboard, photo 8334): Enter must act as NEXT, not
        // a newline. The fields were multi-line by default, so the TV
        // on-screen keyboard's return key inserted a new line instead
        // of moving on. Username Enter -> Password field.
        etUser.setSingleLine(true);
        etUser.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        final EditText etPass = new EditText(this);
        DialogInputs.style(etPass);
        DialogInputs.topMargin(etPass, 12);
        etPass.setHint(R.string.browser_password);
        // Password Enter -> Connect (via the editor-action listener
        // below, which clicks the dialog's positive button).
        // 4.1 bug 3: setSingleLine(true) must come FIRST — it swaps
        // in the single-line transformation and silently dropped
        // the password masking set just before it, so the password
        // showed in plain text until "Show password" was toggled.
        etPass.setSingleLine(true);
        etPass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etPass.setTransformationMethod(
                android.text.method.PasswordTransformationMethod.getInstance());
        etPass.setImeOptions(EditorInfo.IME_ACTION_DONE);
        // v9: "Show password" toggle + hint — the router password
        // contains : % ) characters that are easy to mistype blind, and
        // a single wrong character is an "Access denied" with no other
        // clue. The password is still read untrimmed (see below).
        final CheckBox cbShow = new CheckBox(this);
        cbShow.setText(R.string.browser_show_password);
        cbShow.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                int selStart = etPass.getSelectionStart();
                int selEnd = etPass.getSelectionEnd();
                etPass.setInputType(InputType.TYPE_CLASS_TEXT | (isChecked
                        ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                        : InputType.TYPE_TEXT_VARIATION_PASSWORD));
                etPass.setTransformationMethod(isChecked
                        ? android.text.method.HideReturnsTransformationMethod.getInstance()
                        : android.text.method.PasswordTransformationMethod.getInstance());
                int len = etPass.getText().length();
                etPass.setSelection(Math.max(0, Math.min(selStart, len)),
                        Math.max(0, Math.min(selEnd, len)));
            }
        });
        TextView hint = new TextView(this);
        // v1-tv4: generic wording — the old hint named "your router's
        // USB Sharing panel", which is specific to the author's router and
        // means nothing for any other server.
        hint.setText(R.string.browser_password_note);
        hint.setTextSize(13);
        DialogInputs.topMargin(hint, 8);
        // 5.3: unticked = this session only (SessionLogins).
        final CheckBox cbRemember = new CheckBox(this);
        cbRemember.setText(R.string.smb_remember_password);
        cbRemember.setChecked(!SessionLogins.sessionOnly(host));
        layout.addView(etUser);
        layout.addView(etPass);
        layout.addView(cbShow);
        layout.addView(cbRemember);
        layout.addView(hint);
        // v1-tv4: generic wording — "(your router has a fixed one)"
        // is specific to the author's router; other servers have no fixed
        // router username, so the dialog must not say that.
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.browser_sign_in_title, host))
                .setMessage(R.string.browser_sign_in_msg)
                .setView(layout)
                .setPositiveButton(R.string.browser_connect, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        smbUser = etUser.getText().toString().trim();
                        smbPass = etPass.getText().toString(); // never trim a password
                        credGen = DataWipe.generation();
                        SessionLogins.setRemember(host, cbRemember.isChecked());
                        // v12: remember the login NOW (see SmbSetupActivity).
                        if (!smbUser.isEmpty()) {
                            new Prefs(selfBrowserActivity()).saveServer(host, "", smbUser, smbPass);
                        }
                        openAfterSignIn(host);
                    }
                })
                .setNegativeButton(R.string.browser_guest, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        smbUser = "";
                        smbPass = "";
                        credGen = DataWipe.generation();
                        openAfterSignIn(host);
                    }
                })
                .show();
        SecUtil.guardSensitiveWindow(dialog.getWindow());
        // v1-tv4: Password Enter -> Connect. The editor-action listener
        // clicks the dialog's positive button, running exactly the
        // same code as tapping CONNECT.
        etPass.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                            && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    android.widget.Button positive =
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                    if (positive != null) positive.performClick();
                    return true;
                }
                return false;
            }
        });
        // v1-tv4: keep the dialog usable with the keyboard open — the
        // on-screen keyboard used to COVER the GUEST/CONNECT buttons
        // (photo 8328). Anchor the dialog to the top of the screen and
        // let the window pan, so the buttons stay above the keyboard.
        android.view.Window win = dialog.getWindow();
        if (win != null) {
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
            WindowManager.LayoutParams lp = win.getAttributes();
            lp.gravity = Gravity.TOP;
            lp.y = (int) (24 * getResources().getDisplayMetrics().density);
            win.setAttributes(lp);
        }
    }

    /** After sign-in (or Guest): open the server's shares when we are
     *  at a server root, otherwise retry the current folder with the
     *  new login. v12: the manual CONNECT flow lands in load() on a
     *  server root and must reach loadShares(), not just sit on an
     *  empty browser. */
}
