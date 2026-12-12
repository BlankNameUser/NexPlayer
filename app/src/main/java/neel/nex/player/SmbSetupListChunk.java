package neel.nex.player;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.view.View;
import android.view.animation.Animation;
import android.view.animation.LinearInterpolator;
import android.view.animation.RotateAnimation;
import android.widget.EditText;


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
/** Chunk of SmbSetupActivity — split for size only; behavior identical to the
 *  original single file. See SmbSetupActivity for the assembled class. */
abstract class SmbSetupListChunk extends SmbSetupStateChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void askCredentialsForServer(final String host, String prefillUser);
    protected abstract String text(int id);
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
    protected void refreshManualForm() {
        String host = text(R.id.etHost);
        if (host.isEmpty()) return;
        String[] saved = new Prefs(this).credsFor(host);
        if (saved == null) return;
        EditText etUser = findViewById(R.id.etUser);
        EditText etPass = findViewById(R.id.etPass);
        if (etUser != null && etUser.getText().toString().isEmpty()) etUser.setText(saved[0]);
        // Password is never prefilled into the field: a placeholder
        // says one is saved, blank on Connect keeps it.
        if (etPass != null && etPass.getText().toString().isEmpty()) {
            etPass.setHint(R.string.smb_pass_saved_hint);
        }
    }

    /** v12: refresh the "Saved login" markers on the server rows. */
    protected void refreshSavedHosts() {
        Set<String> hosts = new Prefs(this).savedHosts();
        if (adapter != null) {
            adapter.setSavedHosts(hosts);
            adapter.notifyDataSetChanged();
        }
    }

    /** v12: long-press a server row — forget its saved login, or sign
     *  in as a different user. Nothing saved yet: just open sign-in. */
    protected void onServerLongClick(final SmbClient.SmbServer server) {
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
    protected void forgetServer(final SmbClient.SmbServer server) {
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
                DataWipe.purgeHost(selfSmbSetupActivity(), host);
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

    protected void scan() {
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
                final List<SmbClient.SmbServer> quick = smb.scanServersQuick(selfSmbSetupActivity());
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
                final List<SmbClient.SmbServer> found = smb.scanServers(selfSmbSetupActivity());
                Set<String> saved = new Prefs(selfSmbSetupActivity()).savedHosts();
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
                    SmbClient.cacheServers(selfSmbSetupActivity(), found);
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
    protected void startScanFeedback() {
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
    protected void stopScanFeedback() {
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
}
