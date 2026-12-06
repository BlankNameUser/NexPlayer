package neel.nex.player;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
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
 * Manual entry is always available (prefilled with Neel's router 192.168.10.1).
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
public class SmbSetupActivity extends AppCompatActivity {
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
    private android.widget.Button btnSignIn;
    /** v13: "Details" button — full diagnostics in a dialog (with
     *  Copy) instead of a wall of text in the status line. */
    private android.widget.Button btnDetails;
    /** v13: full diagnostics text for the last failed listing, shown
     *  only behind the Details button. */
    private String lastErrorDetails;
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
        findViewById(R.id.btnConnect).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { connectManual(); }
        });
        findViewById(R.id.btnSkip).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finishSetup(); }
        });
        // v12: remember the login — prefill the manual form with the
        // saved credentials for the router, so the user never re-types
        // them after saving once.
        String[] savedRouter = new Prefs(this).credsFor("192.168.10.1");
        if (savedRouter != null) {
            ((EditText) findViewById(R.id.etUser)).setText(savedRouter[0]);
            ((EditText) findViewById(R.id.etPass)).setText(savedRouter[1]);
        }
        scan();
    }

    @Override protected void onResume() {
        super.onResume();
        // v13: the manual form was only pre-filled in onCreate — after
        // a sign-in in this session it stayed empty even though the
        // login was saved (v12 recording, frame f012). Refresh it
        // every time we come back.
        refreshManualForm();
    }

    /** v13: pre-fill the manual username/password fields from the
     *  saved login for the host in the Host field (or the router when
     *  it is blank), so a saved login is always visible and never has
     *  to be re-typed. Only fills fields the user left empty — it
     *  never clobbers what they are typing. */
    private void refreshManualForm() {
        String host = text(R.id.etHost);
        if (host.isEmpty()) host = "192.168.10.1";
        String[] saved = new Prefs(this).credsFor(host);
        if (saved == null) return;
        EditText etUser = findViewById(R.id.etUser);
        EditText etPass = findViewById(R.id.etPass);
        if (etUser != null && etUser.getText().toString().isEmpty()) etUser.setText(saved[0]);
        if (etPass != null && etPass.getText().toString().isEmpty()) etPass.setText(saved[1]);
    }

    /** v12: refresh the "Saved login" markers on the server rows. */
    private void refreshSavedHosts() {
        Set<String> hosts = new java.util.HashSet<>();
        for (String e : new Prefs(this).servers()) {
            String[] p = e.split("\\|", -1);
            if (p.length > 0 && !p[0].isEmpty()) hosts.add(p[0]);
        }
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
        new AlertDialog.Builder(this)
                .setTitle(server.name)
                .setMessage("Saved login for " + server.address + ".")
                .setPositiveButton("Forget login", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        new Prefs(SmbSetupActivity.this).removeServer(server.address);
                        refreshSavedHosts();
                        status.setText("Saved login forgotten for " + server.name + ".");
                    }
                })
                .setNegativeButton("Sign in as different user", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        askCredentialsForServer(server.address, "");
                    }
                })
                .setNeutralButton("Cancel", null)
                .show();
    }

    private void scan() {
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
        // only — TR3000/LAPTOP appear immediately. Phase 2 (background):
        // the full /24 sweep + mDNS, merged in as it lands, and the
        // cache is updated so the next open is instant again.
        new Thread(new Runnable() {
            @Override public void run() {
                final List<SmbClient.SmbServer> quick = smb.scanServersQuick(SmbSetupActivity.this);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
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
                                : quick.size() + " server(s) found — tap one to see its shares.");
                    }
                });
                final List<SmbClient.SmbServer> found = smb.scanServers(SmbSetupActivity.this);
                Set<String> saved = new Prefs(SmbSetupActivity.this).servers();
                for (String s : saved) {
                    String host = s.split("\\|", -1)[0];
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
                SmbClient.cacheServers(SmbSetupActivity.this, found);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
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
                                : found.size() + " server(s) found — tap one to see its shares.");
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
        level = LEVEL_SHARES;
        showingShares = true;
        credPromptShown = false;
        if (btnSignIn != null) btnSignIn.setVisibility(View.GONE);
        status.setText("Shares on " + host + "…");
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
                    err = "Something went wrong — please try again.";
                    diag = "unexpected error: " + String.valueOf(t.getMessage());
                }
                final List<String> fShares = shares;
                final String fErr = err;
                final String fDiag = diag;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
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
                            status.setText("Tap a share to open it.");
                        } else {
                            // v13: SHORT status line; the full
                            // diagnostics wall lives behind Details.
                            String msg = fErr != null && !fErr.isEmpty() ? fErr
                                    : "No shares found on " + host + " — check the username and password, or add the share manually below.";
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
                                    new Prefs(SmbSetupActivity.this).removeServer(host);
                                }
                                askCredentialsForServer(host, user);
                            }
                        }
                    }
                });
            }
        }).start();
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
        final EditText etPass = new EditText(this);
        etPass.setHint(R.string.smb_pass_hint);
        etPass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        // v9: "Show password" toggle + hint — the router password
        // contains : % ) characters that are easy to mistype blind, and
        // a single wrong character is an "Access denied" with no other
        // clue. The password is still read untrimmed (see below).
        final CheckBox cbShow = new CheckBox(this);
        cbShow.setText("Show password");
        cbShow.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                int sel = etPass.getSelectionEnd();
                etPass.setInputType(InputType.TYPE_CLASS_TEXT | (isChecked
                        ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                        : InputType.TYPE_TEXT_VARIATION_PASSWORD));
                etPass.setSelection(Math.max(0, Math.min(sel, etPass.getText().length())));
            }
        });
        TextView hint = new TextView(this);
        hint.setText("Type it exactly as shown in your router's USB Sharing panel.");
        hint.setTextSize(13);
        layout.addView(etUser);
        layout.addView(etPass);
        layout.addView(cbShow);
        layout.addView(hint);
        new AlertDialog.Builder(this)
                .setTitle("Sign in to " + host)
                .setMessage("This server needs a username and password (your router has a fixed one).")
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
                .setNegativeButton("Guest", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        pendingUser = "";
                        pendingPass = "";
                        showShares(host, "", "");
                    }
                })
                .setNeutralButton("Cancel", null)
                .show();
    }

    private void connectManual() {
        String host = text(R.id.etHost);
        String share = text(R.id.etShare);
        // v8: the Share field is OPTIONAL — blank means auto-detect
        // (usually sda1). And if the typed "share" equals the host
        // itself or the host's NBNS hostname (e.g. typing "TR3000" as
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
            status.setText("Enter a server IP or name");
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
     *  server stays one tap away (Home -> Local Network -> TR3000,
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
