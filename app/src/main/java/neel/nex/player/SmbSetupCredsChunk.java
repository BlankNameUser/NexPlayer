package neel.nex.player;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;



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
abstract class SmbSetupCredsChunk extends SmbSetupSharesChunk {
    protected void askCredentialsForServer(final String host, String prefillUser) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        DialogInputs.padDialog(layout);
        final EditText etUser = new EditText(this);
        DialogInputs.style(etUser);
        etUser.setHint(R.string.smb_user_hint);
        if (prefillUser != null && !prefillUser.isEmpty()) etUser.setText(prefillUser);
        // v1-tv4 (TV keyboard, photo 8334): Enter must act as NEXT, not
        // a newline. The fields were multi-line by default, so the TV
        // on-screen keyboard's return key inserted a new line instead
        // of moving on. Username Enter -> Password field.
        etUser.setSingleLine(true);
        etUser.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        final EditText etPass = new EditText(this);
        DialogInputs.style(etPass);
        DialogInputs.topMargin(etPass, 12);
        etPass.setHint(R.string.smb_pass_hint);
        // Password Enter -> Connect (via the editor-action listener
        // below, which clicks the dialog's positive button).
        // ORDER MATTERS: setSingleLine() rewrites the input type and
        // can drop the password masking transformation — with the
        // old order (input type, then singleLine) the field showed
        // the password in PLAIN TEXT while typing with "Show
        // password" off, and only masked after toggling it on/off.
        // Single-line first, then the password input type, then the
        // masking transformation explicitly: masked from the start.
        etPass.setSingleLine(true);
        etPass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etPass.setTransformationMethod(PasswordTransformationMethod.getInstance());
        etPass.setImeOptions(EditorInfo.IME_ACTION_DONE);
        // v9: "Show password" toggle + hint — the router password
        // contains : % ) characters that are easy to mistype blind, and
        // a single wrong character is an "Access denied" with no other
        // clue. The password is still read untrimmed (see below).
        final CheckBox cbShow = new CheckBox(this);
        cbShow.setText(R.string.smb_show_password);
        cbShow.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                int selStart = etPass.getSelectionStart();
                int selEnd = etPass.getSelectionEnd();
                etPass.setInputType(InputType.TYPE_CLASS_TEXT | (isChecked
                        ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                        : InputType.TYPE_TEXT_VARIATION_PASSWORD));
                etPass.setTransformationMethod(isChecked
                        ? null : PasswordTransformationMethod.getInstance());
                int len = etPass.getText().length();
                etPass.setSelection(Math.max(0, Math.min(selStart, len)),
                        Math.max(0, Math.min(selEnd, len)));
            }
        });
        TextView hint = new TextView(this);
        // v1-tv4: generic wording — the old hint named "your router's
        // USB Sharing panel", which is specific to the author's router and
        // means nothing for any other server.
        hint.setText(R.string.smb_password_hint_case);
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
                .setTitle(getString(R.string.smb_sign_in_title, host))
                .setMessage(R.string.smb_sign_in_msg)
                .setView(layout)
                .setPositiveButton(R.string.smb_connect, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        pendingUser = etUser.getText().toString().trim();
                        pendingPass = etPass.getText().toString();
                        SessionLogins.setRemember(host, cbRemember.isChecked());
                        // v12: remember the login NOW — the user just
                        // typed it and tapped Connect. Do NOT wait for a
                        // successful listing: a crash or a slow server
                        // must never lose a login the user already saved.
                        if (!pendingUser.isEmpty()) {
                            new Prefs(selfSmbSetupActivity()).saveServer(host, "", pendingUser, pendingPass);
                            refreshSavedHosts();
                            refreshManualForm();
                        }
                        showShares(host, pendingUser, pendingPass);
                    }
                })
                .setNegativeButton(R.string.smb_guest, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        pendingUser = "";
                        pendingPass = "";
                        showShares(host, "", "");
                    }
                })
                .setNeutralButton(android.R.string.cancel, null)
                .show();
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

    protected void connectManual() {
        String host = text(R.id.etHost);
        String share = text(R.id.etShare);
        // v8: the Share field is OPTIONAL — blank means auto-detect
        // (usually the USB share). And if the typed "share" equals the host
        // itself or the host's NBNS hostname (e.g. typing "the home router" as
        // the share), it is NOT a share name — treat it as blank, never
        // as a share. A blank share opens the share list, not an empty
        // folder.
        if (!share.isEmpty()) {
            String hostName = SmbClient.displayNameFor(host);
            if (share.equalsIgnoreCase(host) || share.equalsIgnoreCase(hostName)) share = "";
        }
        String user = text(R.id.etUser);
        // A password must NEVER be trimmed — a leading/trailing space is part of it.
        String pass = textRaw(R.id.etPass);
        if (pass.isEmpty() && !user.isEmpty()) {
            // Blank = keep the saved password for this host/user.
            String[] saved = new Prefs(this).credsFor(host);
            if (saved != null && saved[0].equals(user)) pass = saved[1];
        }
        if (host.isEmpty()) {
            status.setText(R.string.smb_enter_host);
            return;
        }
        // v12: remember the login NOW (see the dialog CONNECT above).
        // A wrong login is not poison: a later "denied" listing removes
        // the saved entry and re-prompts (see showShares failure path).
        pendingUser = user;
        pendingPass = pass;
        android.widget.CheckBox remember = findViewById(R.id.cbRememberPass);
        if (remember != null) SessionLogins.setRemember(host, remember.isChecked());
        if (!user.isEmpty()) {
            new Prefs(this).saveServer(host, share, user, pass);
            refreshSavedHosts();
        }
        openShare(host, share, user, pass);
    }

    protected void openShare(String host, String share, String user, String pass) {
        // v5: do NOT save credentials here — they are unverified at
        // this point (manual CONNECT or a tapped share row). A failed
        // attempt must not poison the saved set, or later taps skip
        // the sign-in prompt and silently try the wrong password.
        // Credentials are saved only after a successful share listing
        // (showShares) or a successful folder listing (BrowserActivity).
        // Blank share (auto-detect): smb://host/ is the server root —
        // BrowserActivity lists its shares, it never opens an empty folder.
        SecUtil.recordNetworkIdentity(this, host);
        String uri = "smb://" + host + "/" + (share == null ? "" : share);
        Intent i = new Intent(this, BrowserActivity.class);
        i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_SMB);
        i.putExtra(BrowserActivity.EXTRA_URI, uri);
        i.putExtra(BrowserActivity.EXTRA_TITLE, share == null || share.isEmpty() ? host : share);
        i.putExtra(BrowserActivity.EXTRA_SMB_USER, user);
        i.putExtra(BrowserActivity.EXTRA_SMB_PASS, pass);
        startActivity(i);
        // v15: do NOT call finishSetup() here — it now navigates to
        // Home, which would land on top of the BrowserActivity just
        // opened. Just mark the first run done; the user comes back
        // here with Back, and CONTINUE takes them Home from there.
        new Prefs(this).setFirstRunDone();
    }

    /** v15 fix 4: CONTINUE used to do NOTHING visible — finishSetup()
     *  only marked the first run done and never navigated anywhere,
     *  so after a manual CONNECT there was no way forward and SMB
     *  User Mode was a dead end ("no meaning of SMB user mode").
     *  CONTINUE now takes the user into Home, where the connected
     *  server stays one tap away (Home -> Local Network -> the home router,
     *  saved login, no re-typing). */
    protected void finishSetup() {
        new Prefs(this).setFirstRunDone();
        Intent i = new Intent(this, HomeActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
        startActivity(i);
        finish();
    }

    protected String text(int id) {
        return ((EditText) findViewById(id)).getText().toString().trim();
    }

    /** Raw text, untrimmed — for passwords only. */
    protected String textRaw(int id) {
        return ((EditText) findViewById(id)).getText().toString();
    }
}
