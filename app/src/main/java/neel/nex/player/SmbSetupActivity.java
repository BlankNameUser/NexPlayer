package neel.nex.player;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.os.Bundle;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;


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
public class SmbSetupActivity extends SmbSetupCredsChunk {
    @Override protected SmbSetupActivity selfSmbSetupActivity() { return this; }
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        smb = new SmbClient(this);
        setContentView(R.layout.activity_smb_setup);
        SecUtil.guardSensitiveWindow(getWindow());
        status = findViewById(R.id.scanStatus);
        list = findViewById(R.id.serverList);
        list.setLayoutManager(new LinearLayoutManager(this));
        adapter = new ServerListAdapter(foundServers, new ServerListAdapter.Listener() {
            @Override public void onClick(SmbClient.SmbServer server) { onServerClick(server); }
            @Override public void onLongClick(SmbClient.SmbServer server) { onServerLongClick(server); }
        });
        refreshSavedHosts();
        shareAdapter = new ShareListAdapter(shareRows, new ShareListAdapter.Listener() {
            @Override public void onClick(String row) { openShare(currentHost, row, pendingUser, pendingPass); }
        });
        list.setAdapter(adapter); // v11 fix 4: set ONCE here, never again — scan handlers only notifyDataSetChanged()
        btnSignIn = findViewById(R.id.btnSignIn);
        if (btnSignIn != null) {
            // v1.0-tv6 (Bug 1): key icon + "SIGN IN" as one centred unit
            // (was drawableStart: icon pinned to the far left edge).
            TvUtil.setKeyIconText(btnSignIn);
            btnSignIn.setVisibility(View.GONE);
            btnSignIn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (currentHost != null) askCredentialsForServer(currentHost, pendingUser);
                }
            });
        }
        btnDetails = findViewById(R.id.btnDetails);
        if (btnDetails != null) {
            btnDetails.setVisibility(View.GONE);
            btnDetails.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (lastErrorDetails == null || lastErrorDetails.isEmpty()) return;
                    new AlertDialog.Builder(SmbSetupActivity.this)
                            .setTitle(R.string.browser_details_title)
                            .setMessage(lastErrorDetails)
                            .setPositiveButton(android.R.string.ok, null)
                            .setNeutralButton(R.string.browser_details_copy,
                                    new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int which) {
                                    ClipboardManager cm = (ClipboardManager)
                                            getSystemService(Context.CLIPBOARD_SERVICE);
                                    if (cm != null) cm.setPrimaryClip(
                                            SecUtil.sensitiveClip("NexPlayer diagnostics",
                                                    lastErrorDetails));
                                    android.widget.Toast.makeText(SmbSetupActivity.this,
                                            R.string.browser_details_copied,
                                            android.widget.Toast.LENGTH_SHORT).show();
                                }
                            })
                            .show();
                }
            });
        }
        // v11 fix 5c: live progress from SmbClient into the status line
        // while a share listing runs (background thread -> UI thread).
        smb.setProgressListener(new SmbClient.ProgressListener() {
            @Override public void onProgress(final String step) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        // v3.4: the screen may have closed while the work ran.
                        if (isFinishing() || isDestroyed()) return;
                        if (showingShares && status != null) status.setText(step);
                    }
                });
            }
        });

        btnScan = findViewById(R.id.btnScan);
        scanSpinner = findViewById(R.id.scanSpinner);
        btnScan.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { scan(); }
        });
        // Password field starts masked, always. Re-assert it after
        // inflation: the NexInput style's singleLine handling can
        // leave a textPassword field without its masking
        // transformation, showing the password in plain text while
        // typing. Input type first, transformation explicit.
        EditText manualPass = findViewById(R.id.etPass);
        if (manualPass != null) {
            manualPass.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            manualPass.setTransformationMethod(
                    PasswordTransformationMethod.getInstance());
        }
        findViewById(R.id.btnConnect).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { connectManual(); }
        });
        findViewById(R.id.btnSkip).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finishSetup(); }
        });
        // 4.1: header back arrow (design §4.3).
        findViewById(R.id.btnBack).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onBackPressed(); }
        });
        // v2.5.6: NO prefill here any more — the old code prefilled the
        // manual form with the login saved for one fixed address, which
        // is wrong on any other network. The form starts blank (the
        // host field has only its hint); refreshManualForm() in
        // onResume fills user/pass from the host the user actually
        // typed or selected, and only then.
        // v1.0-tv5 (Follow-up 7): on TV the page used to open with NO
        // focus anywhere, so nobody could tell what was selected.
        // Give the first focusable element (Scan) focus when the page
        // opens — from there D-pad Down walks Scan -> server list ->
        // fields -> CONNECT -> CONTINUE, and every one of them now
        // shows a clear rounded focus ring (field_bg / btn_primary /
        // btn_pair_*). Phone is untouched: touch users tap directly.
        if (TvUtil.isTelevision(this)) {
            btnScan.post(new Runnable() {
                @Override public void run() { btnScan.requestFocus(); }
            });
        }
        // v1.0-tv6 (Bug 2a): tv5's focus fix did NOT actually land on
        // this page in practice (the author's tv5 video, 20s: no element ever
        // shows a ring). Three compounding causes, all fixed here —
        // see wireTvFocus() below. Phone is untouched (TV-gated).
        if (TvUtil.isTelevision(this)) wireTvFocus();
        scan();
    }

    // ------------------------------------------------------------------
    // v1.0-tv6 (Bug 2a) — TV focus on this page, made deterministic.
    // tv5's Follow-up 7 fix (field_bg / btn_pair_* selectors + Scan
    // requestFocus) did NOT visibly land on the TV. Pixel
    // measurement of his tv5 video proves it: the focused password
    // field (cursor visible) shows ZERO blue pixels on its edges in
    // every frame, while the field_bg_focused asset carries 7552 blue
    // px — and no button or server row ever shows a ring either. The
    // selectors are correctly packaged (aapt2 dump: field_bg.xml IS the
    // state_focused selector pointing at field_bg_focused), so the
    // failure is at runtime, in three places:
    //   (1) OPEN WITH NO FOCUS: onCreate posts btnScan.requestFocus(),
    //       but scan() runs synchronously right after and
    //       startScanFeedback() DISABLES Scan — a disabled view cannot
    //       hold focus, so the posted request silently fails and the
    //       page opens with nothing focused. Fixed in
    //       stopScanFeedback(): re-focus Scan once the scan ends, only
    //       if nothing else has focus by then.
    //   (2) DOWN NEVER LEAVES THE PASSWORD FIELD: the four fields were
    //       multi-line capable (no singleLine / maxLines / imeOptions),
    //       so D-pad Down is eaten by the EditText for cursor movement
    //       and focus never reaches the pair — and there was no explicit
    //       focus chain, only geometric search inside a ScrollView.
    //       Fixed in the TV layout (singleLine + maxLines=1 + imeOptions
    //       + explicit nextFocusDown/Up/Left/Right) and here with a
    //       DPAD_DOWN key fallback on the password field.
    //   (3) THE RING NEVER APPEARS EVEN WHEN A FIELD IS FOCUSED: the
    //       state-list selector does not visibly switch on this page at
    //       runtime (see the pixel proof above). So the ring is driven
    //       EXPLICITLY: an OnFocusChangeListener swaps the background to
    //       the focused/unfocused asset directly and logs every change
    //       (tag NexTv6Focus — check with: adb logcat -d NexTv6Focus:D
    //       *:S after moving focus). This does not depend on drawable
    //       state propagation at all.
    // TV-only drawables (btn_pair_*, btn_tv_*, field_bg_*) exist only
    // in the tv flavor, so they are resolved by NAME here (getIdentifier
    // returns 0 on the phone flavor, where this whole block never runs
    // — shared code cannot reference them through R).
    // ------------------------------------------------------------------
    protected void wireTvFocus() {
        wireTvFocusRing(findViewById(R.id.btnScan),
                "btn_tv_primary_focused", "btn_tv_primary", "Scan");
        wireTvFocusRing(btnSignIn,
                "btn_tv_primary_focused", "btn_tv_primary", "SignIn");
        wireTvFocusRing(btnDetails,
                "btn_tv_white_focused", "btn_tv_white", "Details");
        wireTvFocusRing(findViewById(R.id.etHost),
                "field_bg_focused", "field_bg", "Host");
        wireTvFocusRing(findViewById(R.id.etShare),
                "field_bg_focused", "field_bg", "Share");
        wireTvFocusRing(findViewById(R.id.etUser),
                "field_bg_focused", "field_bg", "User");
        wireTvFocusRing(findViewById(R.id.etPass),
                "field_bg_focused", "field_bg", "Pass");
        wireTvFocusRing(findViewById(R.id.btnConnect),
                "btn_pair_left_focused", "btn_pair_left", "Connect");
        wireTvFocusRing(findViewById(R.id.btnSkip),
                "btn_pair_right_focused", "btn_pair_right", "Continue");
        // Enter walks the form (Next), and on the password field acts
        // as CONNECT (Done) — same as the tv4 sign-in dialog.
        setEnterNext(R.id.etHost, R.id.etShare);
        setEnterNext(R.id.etShare, R.id.etUser);
        setEnterNext(R.id.etUser, R.id.etPass);
        final EditText etPass = findViewById(R.id.etPass);
        if (etPass != null) {
            etPass.setOnEditorActionListener(new TextView.OnEditorActionListener() {
                @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                    if (actionId == EditorInfo.IME_ACTION_DONE) {
                        View connect = findViewById(R.id.btnConnect);
                        if (connect != null) connect.performClick();
                        return true;
                    }
                    return false;
                }
            });
            // DPAD_DOWN from the password field MUST land on CONNECT,
            // even if the EditText tries to eat it for cursor movement;
            // raw Enter on the field also acts as CONNECT.
            etPass.setOnKeyListener(new View.OnKeyListener() {
                @Override public boolean onKey(View v, int keyCode, KeyEvent event) {
                    if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                    if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                        View connect = findViewById(R.id.btnConnect);
                        if (connect != null) connect.requestFocus();
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_ENTER
                            || keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
                        View connect = findViewById(R.id.btnConnect);
                        if (connect != null) connect.performClick();
                        return true;
                    }
                    return false;
                }
            });
        }
    }

    /** Swap the background to the focused/unfocused asset explicitly on
     * focus change (and log it) — see wireTvFocus() for why the
     * selector alone is not trusted on this page. */
    protected void wireTvFocusRing(final View v, final String focusedName,
                                 final String unfocusedName, final String label) {
        if (v == null) return;
        final int focusedId = getResources().getIdentifier(
                focusedName, "drawable", getPackageName());
        final int unfocusedId = getResources().getIdentifier(
                unfocusedName, "drawable", getPackageName());
        v.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View view, boolean hasFocus) {
                android.util.Log.d("NexTv6Focus", label + " focus=" + hasFocus);
                int id = hasFocus ? focusedId : unfocusedId;
                if (id != 0) view.setBackgroundResource(id);
            }
        });
    }

    /** Enter on one field moves focus to the next (IME_ACTION_NEXT). */
    protected void setEnterNext(final int fromId, final int toId) {
        EditText from = findViewById(fromId);
        if (from == null) return;
        from.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_NEXT) {
                    View next = findViewById(toId);
                    if (next != null) next.requestFocus();
                    return true;
                }
                return false;
            }
        });
    }
}
