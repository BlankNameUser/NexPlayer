package neel.nex.player;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.animation.Animation;
import android.view.animation.LinearInterpolator;
import android.view.animation.RotateAnimation;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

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
public class SmbSetupActivity extends ThemedActivity {
    private static final int LEVEL_SERVERS = 0;
    private static final int LEVEL_SHARES = 1;

    private TextView status;
    private RecyclerView list;
    private ServerListAdapter adapter;
    private Button btnScan;
    private ImageView scanSpinner;
    private final List<SmbClient.SmbServer> foundServers = new ArrayList<>();
    private final List<String> shareRows = new ArrayList<>();
    private ShareListAdapter shareAdapter;
    private boolean showingShares = false;
    private int level = LEVEL_SERVERS;
    private String currentHost;
    private String pendingUser = "";
    private String pendingPass = "";
    /** True while the current share listing is a guest-first attempt —
     *  an auth failure on it means "ask for credentials", not "give up". */
    private boolean guestFirstAttempt = false;
    /** v11: auto-show the sign-in dialog at most once per listing, so a
     *  wrong password cannot loop dialogs; the explicit "Sign in"
     *  button always works regardless of this flag. */
    private boolean credPromptShown = false;
    /** v2.5.6: true once the share-name dialog has been offered for
     *  the current listing attempt — same one-shot guard as
     *  credPromptShown, so a failed listing never loops dialogs. */
    private boolean sharePromptShown = false;
    private android.widget.Button btnSignIn;
    /** v13: "Details" button — full diagnostics in a dialog (with
     *  Copy) instead of a wall of text in the status line. */
    private android.widget.Button btnDetails;
    /** v13: full diagnostics text for the last failed listing, shown
     *  only behind the Details button. */
    private String lastErrorDetails;
    /** 4.5.0: scan/share-listing generation — forgetting a server
     *  bumps it, so a scan or listing still in flight can neither
     *  re-cache the forgotten host nor show its old shares. */
    private int listingGen = 0;
    /** 4.5.0: DataWipe generation when the pending login was
     *  obtained (see BrowserActivity.credGen). */
    private long credGen = DataWipe.generation();
    private final SmbClient smb = new SmbClient();

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_smb_setup);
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
                                            ClipData.newPlainText("NexPlayer diagnostics",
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
    private void wireTvFocus() {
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
    private void wireTvFocusRing(final View v, final String focusedName,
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
    private void setEnterNext(final int fromId, final int toId) {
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

    @Override protected void onResume() {
        super.onResume();
        // 4.5.0: forgotten while in the back stack? Drop the stale
        // login/shares and return to the server list.
        if (currentHost != null
                && DataWipe.hostPurgedAfter(currentHost, credGen)) {
            credGen = DataWipe.generation();
            listingGen++;
            currentHost = null;
            pendingUser = "";
            pendingPass = "";
            shareRows.clear();
            shareAdapter.notifyDataSetChanged();
            showingShares = false;
            level = LEVEL_SERVERS;
            list.setAdapter(adapter);
            if (btnSignIn != null) btnSignIn.setVisibility(View.GONE);
            refreshSavedHosts();
        }
        // v13: the manual form was only pre-filled in onCreate — after
        // a sign-in in this session it stayed empty even though the
        // login was saved (v12 recording, frame f012). Refresh it
        // every time we come back.
        refreshManualForm();
    }

    /** v13: pre-fill the manual username/password fields from the
     *  saved login for the host in the Host field, so a saved login
     *  is always visible and never has to be re-typed. Only fills
     *  fields the user left empty — it never clobbers what they are
     *  typing. v2.5.6: a blank host means blank — it no longer
     *  defaults to one fixed address. */
    private void refreshManualForm() {
        String host = text(R.id.etHost);
        if (host.isEmpty()) return;
        String[] saved = new Prefs(this).credsFor(host);
        if (saved == null) return;
        EditText etUser = findViewById(R.id.etUser);
        EditText etPass = findViewById(R.id.etPass);
        if (etUser != null && etUser.getText().toString().isEmpty()) etUser.setText(saved[0]);
        if (etPass != null && etPass.getText().toString().isEmpty()) etPass.setText(saved[1]);
    }

    /** v12: refresh the "Saved login" markers on the server rows. */
    private void refreshSavedHosts() {
        Set<String> hosts = new Prefs(this).savedHosts();
        if (adapter != null) {
            adapter.setSavedHosts(hosts);
            adapter.notifyDataSetChanged();
        }
    }

    /** v12: long-press a server row — forget its saved login, or sign
     *  in as a different user. Nothing saved yet: just open sign-in. */
    private void onServerLongClick(final SmbClient.SmbServer server) {
        String[] saved = new Prefs(this).credsFor(server.address);
        if (saved == null) {
            askCredentialsForServer(server.address, "");
            return;
        }
        // 4.5.0: Forget is a TOTAL WIPE for this host (login,
        // history, track memory, favourites, caches — see
        // DataWipe), and the dialog says so plainly.
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.v450_forget_title, server.address))
                .setMessage(getString(R.string.v450_forget_msg, server.address))
                .setPositiveButton(R.string.v450_forget_confirm, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        forgetServer(server);
                    }
                })
                .setNegativeButton(R.string.smb_sign_in_different, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        askCredentialsForServer(server.address, "");
                    }
                })
                .setNeutralButton(android.R.string.cancel, null)
                .show();
    }

    /** 4.5.0: forget a server completely (DataWipe.purgeHost).
     *  In-memory state for the host is dropped first (row, shares,
     *  pending login, manual-form fields) and the generation
     *  bumped so in-flight scan/listing results are discarded;
     *  then the wipe runs off the UI thread. A fresh scan can
     *  still rediscover the server live — that is discovery, not
     *  cached data — but tapping it asks/guest-tries fresh. */
    private void forgetServer(final SmbClient.SmbServer server) {
        listingGen++;
        stopScanFeedback();
        final String host = server.address;
        String normalized = DataWipe.normalizeHost(host);
        java.util.Iterator<SmbClient.SmbServer> it = foundServers.iterator();
        while (it.hasNext()) {
            SmbClient.SmbServer f = it.next();
            if (normalized.equals(DataWipe.normalizeHost(f.address))
                    || normalized.equals(DataWipe.normalizeHost(f.name))) {
                it.remove();
            }
        }
        if (currentHost != null
                && normalized.equals(DataWipe.normalizeHost(currentHost))) {
            currentHost = null;
            pendingUser = "";
            pendingPass = "";
            shareRows.clear();
            shareAdapter.notifyDataSetChanged();
            showingShares = false;
            level = LEVEL_SERVERS;
            list.setAdapter(adapter);
            if (btnSignIn != null) btnSignIn.setVisibility(View.GONE);
        }
        credPromptShown = false;
        guestFirstAttempt = false;
        sharePromptShown = false;
        lastErrorDetails = null;
        if (btnDetails != null) btnDetails.setVisibility(View.GONE);
        // Manual form: never leave the forgotten host/login typed.
        EditText etHost = findViewById(R.id.etHost);
        if (etHost != null && normalized.equals(
                DataWipe.normalizeHost(etHost.getText().toString()))) {
            etHost.setText("");
            EditText etShare = findViewById(R.id.etShare);
            EditText etUser = findViewById(R.id.etUser);
            EditText etPass = findViewById(R.id.etPass);
            if (etShare != null) etShare.setText("");
            if (etUser != null) etUser.setText("");
            if (etPass != null) etPass.setText("");
        }
        adapter.notifyDataSetChanged();
        new Thread(new Runnable() {
            @Override public void run() {
                DataWipe.purgeHost(SmbSetupActivity.this, host);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        refreshSavedHosts();
                        status.setText(getString(
                                R.string.v450_forgotten_status, server.name));
                    }
                });
            }
        }).start();
    }

    private void scan() {
        final int gen = ++listingGen;
        level = LEVEL_SERVERS;
        showingShares = false;
        status.setText(R.string.smb_scanning);
        foundServers.clear();
        adapter.notifyDataSetChanged();
        // v7: the ~12 s scan used to give no feedback at all — the
        // button just sat there. Spin a refresh icon next to it and
        // disable the button while the scan runs, so it is obvious
        // something is happening; stop both when the scan lands.
        startScanFeedback();
        // v10 TWO-PHASE discovery (the v9 complaint: "this one scan's,
        // and takes hell lotta time" while VLC's search is flawless).
        // Phase 1 (<1 s): cached servers + a fast probe of known hosts
        // only — the home router/a Windows PC appear immediately. Phase 2 (background):
        // the full /24 sweep + mDNS, merged in as it lands, and the
        // cache is updated so the next open is instant again.
        new Thread(new Runnable() {
            @Override public void run() {
                final List<SmbClient.SmbServer> quick = smb.scanServersQuick(SmbSetupActivity.this);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        // v3.4: the screen may have closed while the work ran.
                        if (isFinishing() || isDestroyed()) return;
                        if (gen != listingGen) return; // 4.5.0: superseded/forget
                        // v11 fix 4: the user may have tapped a server
                        // and be mid-flow on the SHARES level by now —
                        // never yank the UI back to the server list.
                        if (level != LEVEL_SERVERS || showingShares) return;
                        foundServers.clear();
                        foundServers.addAll(quick);
                        adapter.notifyDataSetChanged();
                        // v13: phase 2 (the full sweep) still runs in
                        // the background and merges silently — but the
                        // status must not tell the user to wait for it.
                        // Servers are usable the moment they appear.
                        status.setText(quick.isEmpty()
                                ? getString(R.string.smb_scanning)
                                : getResources().getQuantityString(R.plurals.smb_servers_found, quick.size(), quick.size()));
                    }
                });
                final List<SmbClient.SmbServer> found = smb.scanServers(SmbSetupActivity.this);
                Set<String> saved = new Prefs(SmbSetupActivity.this).savedHosts();
                for (String host : saved) {
                    boolean known = false;
                    for (SmbClient.SmbServer f : found) {
                        if (f.address.equals(host) || f.name.equalsIgnoreCase(host)) { known = true; break; }
                    }
                    if (!known && !host.isEmpty()) found.add(new SmbClient.SmbServer(host, host));
                }
                // Merge phase-1 results (a cached server the sweep
                // missed this time is still worth showing).
                for (SmbClient.SmbServer q : quick) {
                    boolean known = false;
                    for (SmbClient.SmbServer f : found) {
                        if (f.address.equals(q.address)) { known = true; break; }
                    }
                    if (!known) found.add(q);
                }
                // 4.5.0: a forget during the sweep must not let
                // this stale scan re-cache the forgotten host.
                if (gen == listingGen) {
                    SmbClient.cacheServers(SmbSetupActivity.this, found);
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        // v3.4: the screen may have closed while the work ran.
                        if (isFinishing() || isDestroyed()) return;
                        if (gen != listingGen) { stopScanFeedback(); return; }
                        // v11 fix 4: same guard as phase 1 — if the user
                        // is on the shares level, update only the Prefs
                        // cache (done above), never the visible list.
                        if (level != LEVEL_SERVERS || showingShares) { stopScanFeedback(); return; }
                        stopScanFeedback();
                        foundServers.clear();
                        foundServers.addAll(found);
                        adapter.notifyDataSetChanged();
                        status.setText(found.isEmpty()
                                ? getString(R.string.smb_no_servers)
                                : getResources().getQuantityString(R.plurals.smb_servers_found, found.size(), found.size()));
                    }
                });
            }
        }).start();
    }

    /** Spin the scan icon (1 rev/s, infinite) and disable the Scan
     *  button while a scan runs. */
    private void startScanFeedback() {
        if (btnScan != null) btnScan.setEnabled(false);
        if (scanSpinner != null) {
            scanSpinner.setVisibility(View.VISIBLE);
            RotateAnimation spin = new RotateAnimation(0f, 360f,
                    Animation.RELATIVE_TO_SELF, 0.5f, Animation.RELATIVE_TO_SELF, 0.5f);
            spin.setDuration(1000);
            spin.setRepeatCount(Animation.INFINITE);
            spin.setInterpolator(new LinearInterpolator());
            scanSpinner.startAnimation(spin);
        }
    }

    /** Stop the scan spinner and re-enable the Scan button. */
    private void stopScanFeedback() {
        if (btnScan != null) btnScan.setEnabled(true);
        if (scanSpinner != null) {
            scanSpinner.clearAnimation();
            scanSpinner.setVisibility(View.GONE);
        }
        // v1.0-tv6 (Bug 2a, cause 1): onCreate's btnScan.requestFocus()
        // was defeated because scan() disabled Scan immediately after
        // (a disabled view cannot hold focus), so the page opened with
        // NOTHING focused. Now that Scan is enabled again, give it focus
        // — but only if the user has not already focused something else
        // by now (never yank focus away from them).
        if (TvUtil.isTelevision(this) && getCurrentFocus() == null && btnScan != null) {
            btnScan.post(new Runnable() {
                @Override public void run() {
                    if (getCurrentFocus() == null) btnScan.requestFocus();
                }
            });
        }
    }

    private void onServerClick(SmbClient.SmbServer server) {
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

    private void showShares(final String host, final String user, final String pass) {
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
                    shares = smb.listShares(SmbSetupActivity.this, host, user, pass);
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
                            new Prefs(SmbSetupActivity.this).saveServer(host, "", user, pass);
                            refreshSavedHosts();
                            refreshManualForm();
                            if (btnDetails != null) btnDetails.setVisibility(View.GONE);
                            status.setText(R.string.smb_tap_share);
                        } else {
                            // v13: SHORT status line; the full
                            // diagnostics wall lives behind Details.
                            String msg = fErr != null && !fErr.isEmpty() ? fErr
                                    : getString(R.string.smb_no_shares_on, host);
                            lastErrorDetails = fDiag;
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
                                                    SmbSetupActivity.this, host);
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
    private void askShareNameForServer(final String host, final String user, final String pass) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(48, 24, 48, 24);
        final EditText etShare = new EditText(this);
        etShare.setHint(R.string.smb_share_name_hint);
        etShare.setSingleLine(true);
        etShare.setImeOptions(EditorInfo.IME_ACTION_DONE);
        String savedShare = new Prefs(this).shareFor(host);
        if (savedShare != null && !savedShare.isEmpty()) etShare.setText(savedShare);
        TextView hint = new TextView(this);
        hint.setText(R.string.smb_share_name_note);
        hint.setTextSize(13);
        layout.addView(etShare);
        layout.addView(hint);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.smb_open_share_on, host))
                .setView(layout)
                .setPositiveButton(R.string.smb_open, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        String share = etShare.getText().toString().trim();
                        if (share.isEmpty()) return;
                        new Prefs(SmbSetupActivity.this).setShareName(host, share);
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
    private void askCredentialsForServer(final String host, String prefillUser) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(48, 24, 48, 24);
        final EditText etUser = new EditText(this);
        etUser.setHint(R.string.smb_user_hint);
        if (prefillUser != null && !prefillUser.isEmpty()) etUser.setText(prefillUser);
        // v1-tv4 (TV keyboard, photo 8334): Enter must act as NEXT, not
        // a newline. The fields were multi-line by default, so the TV
        // on-screen keyboard's return key inserted a new line instead
        // of moving on. Username Enter -> Password field.
        etUser.setSingleLine(true);
        etUser.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        final EditText etPass = new EditText(this);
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
        layout.addView(etUser);
        layout.addView(etPass);
        layout.addView(cbShow);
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
                        // v12: remember the login NOW — the user just
                        // typed it and tapped Connect. Do NOT wait for a
                        // successful listing: a crash or a slow server
                        // must never lose a login the user already saved.
                        if (!pendingUser.isEmpty()) {
                            new Prefs(SmbSetupActivity.this).saveServer(host, "", pendingUser, pendingPass);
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

    private void connectManual() {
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
        if (host.isEmpty()) {
            status.setText(R.string.smb_enter_host);
            return;
        }
        // v12: remember the login NOW (see the dialog CONNECT above).
        // A wrong login is not poison: a later "denied" listing removes
        // the saved entry and re-prompts (see showShares failure path).
        pendingUser = user;
        pendingPass = pass;
        if (!user.isEmpty()) {
            new Prefs(this).saveServer(host, share, user, pass);
            refreshSavedHosts();
        }
        openShare(host, share, user, pass);
    }

    private void openShare(String host, String share, String user, String pass) {
        // v5: do NOT save credentials here — they are unverified at
        // this point (manual CONNECT or a tapped share row). A failed
        // attempt must not poison the saved set, or later taps skip
        // the sign-in prompt and silently try the wrong password.
        // Credentials are saved only after a successful share listing
        // (showShares) or a successful folder listing (BrowserActivity).
        // Blank share (auto-detect): smb://host/ is the server root —
        // BrowserActivity lists its shares, it never opens an empty folder.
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
    private void finishSetup() {
        new Prefs(this).setFirstRunDone();
        Intent i = new Intent(this, HomeActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
        startActivity(i);
        finish();
    }

    private String text(int id) {
        return ((EditText) findViewById(id)).getText().toString().trim();
    }

    /** Raw text, untrimmed — for passwords only. */
    private String textRaw(int id) {
        return ((EditText) findViewById(id)).getText().toString();
    }
}
