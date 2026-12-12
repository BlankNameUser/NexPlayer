package neel.nex.player;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;


import java.util.ArrayList;
import java.util.List;

/**
 * SMB User Mode setup: auto-scan the network for SMB servers, tap a server
 * to see its shares, tap a share to open it.
 * Manual entry is always available (prefilled with the author's router the router's address).
 * Saved servers are remembered in Prefs.
 *
 * v4 credential fix (root cause of the v3 "Access denied" with no prompt):
 *  savedCreds() used to return ["",""] when a saved entry had an empty
 *  username — e.g. an entry saved by a Guest tap or a manual CONNECT with
 *  blank fields. onRowClick treated that non-null result as "we have
 *  credentials" and listed shares as guest, the router rejected it, and
 *  showShares() only wrote "Access denied" into the status line with no
 *  way to retry. Now: an empty username is NOT a saved credential (see
 *  Prefs.credsFor), tapping a server with no real saved login ALWAYS
 *  shows the username/password dialog FIRST, a failed listing offers
 *  the dialog again with Cancel, and saved entries are deduped by host
 *  (Prefs.saveServer) so a stale empty entry can never shadow real creds.
 */
/** Chunk of SmbSetupActivity — split for size only; behavior identical to the
 *  original single file. See SmbSetupActivity for the assembled class. */
abstract class SmbSetupSharesChunk extends SmbSetupListChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void askCredentialsForServer(final String host, String prefillUser);
    protected void onServerClick(SmbClient.SmbServer server) {
        currentHost = server.address;
        // Saved credentials for this server? Use them first — but ONLY
        // if a real username was saved. An empty username is guest,
        // not a saved login, and must NOT skip the prompt.
        String[] saved = new Prefs(this).credsFor(currentHost);
        if (saved != null) {
            // Saved credentials exist: use them directly, silently, no
            // re-prompt — like VLC.
            guestFirstAttempt = false;
            pendingUser = saved[0];
            pendingPass = saved[1];
            showShares(currentHost, pendingUser, pendingPass);
        } else {
            // v8 guest-first (like VLC): no saved login does NOT mean
            // "ask immediately". Try GUEST in the background first — if
            // the server allows it, its shares appear with no sign-in
            // dialog at all. Only a guest auth failure brings up the
            // dialog (in showShares()).
            guestFirstAttempt = true;
            pendingUser = "";
            pendingPass = "";
            showShares(currentHost, "", "");
        }
    }

    protected void showShares(final String host, final String user, final String pass) {
        final int gen = ++listingGen;
        credGen = DataWipe.generation();
        level = LEVEL_SHARES;
        showingShares = true;
        credPromptShown = false;
        sharePromptShown = false;
        if (btnSignIn != null) btnSignIn.setVisibility(View.GONE);
        status.setText(getString(R.string.smb_shares_on, host));
        shareRows.clear();
        list.setAdapter(shareAdapter);
        shareAdapter.notifyDataSetChanged();
        new Thread(new Runnable() {
            @Override public void run() {
                // v12 safety net: never let a listing failure crash
                // the app — it becomes an error message instead.
                // (Non-final locals: a blank final assigned in try
                // cannot also be assigned in catch — javac rejects
                // it as "might already have been assigned".)
                List<String> shares;
                String err;
                String diag;
                try {
                    shares = smb.listShares(selfSmbSetupActivity(), host, user, pass);
                    err = smb.lastError();
                    diag = smb.lastDiagnostics();
                } catch (Throwable t) {
                    shares = new ArrayList<>();
                    err = getString(R.string.smb_something_wrong);
                    diag = "unexpected error: " + String.valueOf(t.getMessage());
                }
                final List<String> fShares = shares;
                final String fErr = err;
                final String fDiag = diag;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        // v3.4: the screen may have closed while the work ran.
                        if (isFinishing() || isDestroyed()) return;
                        if (gen != listingGen) return; // 4.5.0: superseded/forget
                        shareRows.clear();
                        shareRows.addAll(fShares);
                        shareAdapter.notifyDataSetChanged();
                        if (!fShares.isEmpty()) {
                            // Success: remember these credentials for this server.
                            // (Guest success saves nothing — saveServer
                            // skips empty usernames.) v12 also saves on
                            // CONNECT already, so this is a no-op repeat.
                            guestFirstAttempt = false;
                            new Prefs(selfSmbSetupActivity()).saveServer(host, "", user, pass);
                            refreshSavedHosts();
                            refreshManualForm();
                            if (btnDetails != null) btnDetails.setVisibility(View.GONE);
                            status.setText(R.string.smb_tap_share);
                        } else {
                            // v13: SHORT status line; the full
                            // diagnostics wall lives behind Details.
                            String msg = fErr != null && !fErr.isEmpty() ? fErr
                                    : getString(R.string.smb_no_shares_on, host);
                            lastErrorDetails = SecUtil.redact(fDiag);
                            status.setText(msg);
                            if (btnDetails != null) btnDetails.setVisibility(
                                    fDiag != null && !fDiag.isEmpty() ? View.VISIBLE : View.GONE);
                            // v11 fix 1 — THE BRIDGE FLAW: the old gate
                            // only prompted when the error contained
                            // "denied", but the final error for a guest
                            // attempt is "Could not reach…" / "Connected
                            // but did not list any shares", so the
                            // sign-in dialog NEVER appeared. Now: after
                            // ANY failed listing where credentials were
                            // NOT yet tried, ALWAYS offer sign-in — an
                            // empty list from a server that answered is
                            // "needs credentials", never terminal. The
                            // explicit "Sign in" button stays visible
                            // so the user can retry even after dismissing
                            // the dialog.
                            boolean credsTried = user != null && !user.isEmpty();
                            boolean needsCreds = smb.lastNeedsCredentials()
                                    || guestFirstAttempt || !credsTried
                                    || (fErr != null && fErr.toLowerCase().contains("denied"));
                            if (btnSignIn != null) btnSignIn.setVisibility(View.VISIBLE); // any failed listing: Sign in is always offered (v11 fix 1)
                            if (needsCreds && !credPromptShown) {
                                credPromptShown = true;
                                if (guestFirstAttempt) {
                                    guestFirstAttempt = false;
                                } else if (smb.lastProvenAuthFailure()) {
                                    // v13: only a PROVEN credential
                                    // rejection wipes a saved login —
                                    // an "empty" listing or "share not
                                    // found" must never do it.
                                    // 4.5.0: credential-only removal
                                    // (saved login + libVLC keystore),
                                    // NOT the Forget total wipe — a
                                    // changed password must not delete
                                    // history/favourites. Sequenced
                                    // before the re-prompt so it can
                                    // never delete the login the user
                                    // is about to type.
                                    pendingUser = "";
                                    pendingPass = "";
                                    new Thread(new Runnable() {
                                        @Override public void run() {
                                            DataWipe.forgetCredentialsOnly(
                                                    selfSmbSetupActivity(), host);
                                            runOnUiThread(new Runnable() {
                                                @Override public void run() {
                                                    if (isFinishing() || isDestroyed()) return;
                                                    refreshSavedHosts();
                                                    askCredentialsForServer(host, user);
                                                }
                                            });
                                        }
                                    }).start();
                                    return;
                                }
                                askCredentialsForServer(host, user);
                            }
                            // v2.5.6: the server answered but listed no
                            // shares and no share name is saved for it
                            // (needsCreds is false here — credentials
                            // WERE tried, so this is not a sign-in
                            // problem). Offer a share-name field once:
                            // the name is saved and the listing retries
                            // with it. Never guessed, never hardcoded.
                            if (!needsCreds && smb.lastNeedsShareName() && !sharePromptShown) {
                                sharePromptShown = true;
                                askShareNameForServer(host, user, pass);
                            }
                        }
                    }
                });
            }
        }).start();
    }

    /** v2.5.6: share-name dialog — shown when a server answered but
     *  listed no shares and no share name is saved for it. The name
     *  the user types is saved (Prefs.setShareName) and the listing
     *  retries with it, so it is typed once, never guessed. Cancel
     *  leaves the error on screen; it never loops by itself. */
    protected void askShareNameForServer(final String host, final String user, final String pass) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        DialogInputs.padDialog(layout);
        final EditText etShare = new EditText(this);
        DialogInputs.style(etShare);
        etShare.setHint(R.string.smb_share_name_hint);
        etShare.setSingleLine(true);
        etShare.setImeOptions(EditorInfo.IME_ACTION_DONE);
        String savedShare = new Prefs(this).shareFor(host);
        if (savedShare != null && !savedShare.isEmpty()) etShare.setText(savedShare);
        TextView hint = new TextView(this);
        hint.setText(R.string.smb_share_name_note);
        hint.setTextSize(13);
        DialogInputs.topMargin(hint, 10);
        layout.addView(etShare);
        layout.addView(hint);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.smb_open_share_on, host))
                .setView(layout)
                .setPositiveButton(R.string.smb_open, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        String share = etShare.getText().toString().trim();
                        if (share.isEmpty()) return;
                        new Prefs(selfSmbSetupActivity()).setShareName(host, share);
                        showShares(host, user, pass);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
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

    /** Username/password dialog — shown BEFORE any listing attempt when
     *  no saved login exists, and again after an access-denied failure.
     *  Cancel returns to the server list; it never loops by itself. */
}
