package neel.nex.player;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

import jcifs.smb.SmbFile;

/**
 * SMB browsing: libVLC (VlcSmb) ONLY — v14 mirrors VLC Android's own
 * browsing path (MediaBrowser: ParseNetwork | DoInteract, sub-items
 * via MediaList events, credentials via the native login dialog).
 * The multi-engine chain of v1–v13 (JCIFS browsing, url+opts domain
 * loops, parallel probes, whole-chain deadlines) is DELETED: every
 * attempt in it returned "empty share list" because the parse
 * never used DoInteract, so the native login dialog was never
 * raised and the directory was never enumerated. JCIFS remains
 * ONLY for discovery (scan / NetBIOS names) and for opening single
 * files for thumbnails (openFile) — never for listing shares or
 * folders. Discovery (scanServers / scanServersQuick) is unchanged.
 *
 * v1 root causes (diagnosed from the code, 2026-12-06):
 *  1. Scan used ONLY NetBIOS browsing (SmbFile("smb://").listFiles()).
 *     Modern routers / Android networks do not answer NetBIOS browse
 *     requests, so the scan always returned empty even though the home router
 *     and a Windows PC are on the LAN. v2 scans the Wi-Fi subnet for port 445
 *     instead, plus mDNS (_smb._tcp) and NetBIOS as supplements, and
 *     always probes the known router the router's address first.
 *  2. Opening a server (smb://host/ with no share) called listFiles()
 *     on the server root. Its entries are SHARES (type TYPE_SHARE):
 *     isDirectory() is false for a share and length() throws, so the
 *     per-item catch silently skipped EVERY share and the folder showed
 *     "Nothing here yet". v2 treats shares as directories, never calls
 *     length() on them, and never silently drops an entry.
 *  3. Share listing in setup was tried with EMPTY credentials even
 *     though the router needs a fixed user/pass, and every failure was
 *     swallowed (empty list, no error). v2 asks for credentials first
 *     when none are saved, tries saved credentials, and records a
 *     human-readable lastError() instead of failing silently.
 */
/** Chunk of SmbClient — split for size only; behavior identical to the
 *  original single file. See SmbClient for the assembled class. */
abstract class SmbSharesChunk extends SmbNamesChunk {
    protected SmbSharesChunk(boolean preferSmb1) { super(preferSmb1); }
    public List<String> listShares(Context ctx, String host, String user, String pass) {
        try {
            List<String> shares = listSharesInner(ctx, host, user, pass);
            // v2.5.6: a server whose shares listed is usable — remember
            // it as the last-used server so discovery sorts it first.
            // Remembered from real use, never written in code.
            if (shares != null && !shares.isEmpty()) {
                try { new Prefs(ctx).setPreferredServer(host); } catch (Exception ignored) {}
            }
            return shares;
        } catch (Throwable t) {
            lastError = "Something went wrong while listing shares — please try again.";
            lastDiagnostics = "unexpected error: " + String.valueOf(t.getMessage());
            lastNeedsCredentials = false;
            lastNeedsShareName = false;
            return new ArrayList<>();
        }
    }

    protected List<String> listSharesInner(Context ctx, String host, String user, String pass) {
        lastError = "";
        lastEngine = "";
        lastGuest = false;
        lastDomain = "";
        lastReachable = false;
        lastNeedsCredentials = false;
        lastProvenAuthFailure = false;
        lastNeedsShareName = false;
        StringBuilder diag = new StringBuilder();
        boolean haveCreds = user != null && !user.isEmpty();
        if (haveCreds) diagAppend(diag, "password fingerprint: " + fingerprint(pass));

        // v14 — ONE browse, VLC's way. Bare smb://host/ URL, no
        // userinfo, no --smb-user/--smb-pwd, no domain variants: the
        // native login dialog is the credential path, answered from
        // the credentials above (or dismissed for a guest attempt).
        // No JCIFS, no probe, no deadline: the parse either completes
        // (EndReached) with the shares, or it fails with a native
        // error — and that answer is final.
        progress(haveCreds ? "Signing in to " + host + "\u2026" : "Trying guest\u2026");
        List<MediaItem> items = VlcSmb.browse(ctx, "smb://" + host + "/", user, pass);
        noteBrowse();
        if (items != null && !VlcSmb.diagnosisIsAuthFailure(VlcSmb.lastNativeDiagnosis())) {
            List<String> shares = itemsToShareNames(items);
            if (shares != null && !shares.isEmpty()) {
                diagAppend(diag, (haveCreds ? "creds" : "guest") + ": OK (" + shares.size() + " shares)");
                return finishShares(shares, diag, engine(), !haveCreds, "");
            }
            // The server ANSWERED but enumerated zero shares. That is
            // not "Access denied" — it is a server whose srvsvc share
            // enumeration is missing (both libsmb2's
            // smb2_share_enum_async and libdsm's smb_share_get_list
            // need srvsvc). Fall through to the direct-share open.
            diagAppend(diag, (haveCreds ? "creds" : "guest")
                    + ": server answered, no shares listed (share enumeration not supported?)");
        } else {
            diagAppend(diag, (haveCreds ? "creds" : "guest") + ": " + browseFailureText());
        }
        if (!haveCreds) {
            // Guest could not list anything. The UI must offer the
            // sign-in dialog instead of dead-ending (v11 fix 1).
            lastNeedsCredentials = true;
            lastDiagnostics = diag.toString();
            lastError = lastReachable
                    ? "Connected to " + host + ", but the server did not list any shares \u2014 sign in to continue."
                    : "Could not reach the server \u2014 check it is on and on the same Wi-Fi.";
            return new ArrayList<>();
        }
        // v14 — DIRECT SHARE, first-class. Same single browse call,
        // same credentials, same engine — smb://host/<share>/ needs no
        // enumeration at all, so it opens even when the server's
        // srvsvc listing is missing. It is a normal step of the flow,
        // never a probe that a deadline can skip.
        // v2.5.6: the share name is the one the USER saved for this
        // server (typed once, remembered in Prefs) — never a hardcoded
        // guess. No saved name: the UI must offer a share-name field
        // (see lastNeedsShareName), and this step simply does not run.
        String savedShare = null;
        try { savedShare = new Prefs(ctx).shareFor(host); } catch (Exception ignored) {}
        if (savedShare != null && !savedShare.isEmpty()) {
            progress("Opening " + savedShare + " directly\u2026");
            List<MediaItem> direct = VlcSmb.browse(ctx, "smb://" + host + "/" + savedShare + "/", user, pass);
            noteBrowse();
            if (direct != null && !direct.isEmpty()
                    && !VlcSmb.diagnosisIsAuthFailure(VlcSmb.lastNativeDiagnosis())) {
                diagAppend(diag, "direct " + savedShare + ": OK (" + direct.size() + " items)");
                List<String> one = new ArrayList<>();
                one.add(savedShare);
                return finishShares(one, diag, engine(), false, "");
            }
            diagAppend(diag, "direct " + savedShare + ": " + browseFailureText());
        } else {
            lastNeedsShareName = true;
            diagAppend(diag, "no saved share name for this server");
        }
        lastDiagnostics = diag.toString();
        if (lastProvenAuthFailure) {
            lastError = "Access denied \u2014 the username or password was rejected by this server.";
        } else if (lastReachable) {
            lastError = lastNeedsShareName
                    ? "Connected to " + host + ", but no shares were found \u2014 type the share name to open it."
                    : "Connected to " + host + ", but no shares were found.";
        } else {
            lastError = "Could not reach the server \u2014 check it is on and on the same Wi-Fi.";
        }
        return new ArrayList<>();
    }

    /** Engine that listed the last folder ("smb1"/"smb2") — the player
     *  needs it for EXTRA_SMB_FORCE_V1. v14: the engine is decided by
     *  the Prefer SMB 1 setting, not by which attempt won, because
     *  there is only one attempt now. */
    protected String engine() {
        return preferSmb1 ? "smb1" : "smb2";
    }

    /** One-line description of the last VlcSmb.browse() outcome for
     *  the diagnostics (Details button). */
    protected static String browseFailureText() {
        String err = VlcSmb.lastError();
        String diag = VlcSmb.lastNativeDiagnosis();
        String base = (err == null || err.isEmpty()) ? "no shares listed" : err;
        return diag == null || diag.isEmpty() ? base : base + " [error: " + diag + "]";
    }

    /** Fold the last VlcSmb.browse() outcome into this client's
     *  reachability / proven-auth-failure state. */
    protected void noteBrowse() {
        if (VlcSmb.lastReachedServer()) lastReachable = true;
        if (VlcSmb.diagnosisIsAuthFailure(VlcSmb.lastNativeDiagnosis())) {
            lastProvenAuthFailure = true;
        }
    }

    /** Success path for listShares: record engine + domain +
     *  diagnostics, clear the error. */
    protected List<String> finishShares(List<String> shares, StringBuilder diag,
                                      String engine, boolean guest, String domain) {
        lastEngine = engine;
        lastGuest = guest;
        lastDomain = domain == null ? "" : domain;
        lastDiagnostics = diag.toString();
        lastError = "";
        return shares;
    }

    protected static List<String> itemsToShareNames(List<MediaItem> items) {
        if (items == null) return null;
        List<String> out = new ArrayList<>();
        for (MediaItem it : items) if (it.isDirectory) out.add(it.name);
        return out;
    }

    protected static void diagAppend(StringBuilder diag, String entry) {
        if (diag.length() > 0) diag.append("; ");
        diag.append(entry);
    }


    /** Masked password fingerprint for the diagnostics: enough to
     *  prove the password was not truncated or double-encoded on its
     *  way to the server. v3.4: the LENGTH plus the first 4 hex
     *  digits of its SHA-256 — it used to show the first and last
     *  characters, and this text is shown on screen and can be
     *  copied to the clipboard. */
    public static String fingerprint(String pass) {
        if (pass == null || pass.isEmpty()) return "no password";
        String hash = "????";
        try {
            byte[] d = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(pass.getBytes("UTF-8"));
            hash = String.format(java.util.Locale.US, "%02x%02x", d[0] & 0xff, d[1] & 0xff);
        } catch (Exception ignored) {}
        return "len=" + pass.length() + " sha256=" + hash + "…";
    }

    // -------------------------------------------------------------- files

    /** List a folder on a share, or a server's shares if the URI is a server root.
     *  v14 — ONE VlcSmb.browse() call (VLC's way), no engine chain:
     *  a completed parse returns the items (an empty list is a
     *  genuinely empty folder — completion is signalled by the
     *  EndReached event, not by the item count); null means the
     *  parse never completed. A native auth error is reported as
     *  Access denied; anything else is a short error with the full
     *  diagnostics behind Details. */
    /** v12 safety net — see listShares: never let an unexpected
     *  exception escape the listing chain as a crash. */
}
