package neel.nex.player;

import android.content.Context;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jcifs.CIFSContext;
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
abstract class SmbFilesChunk extends SmbSharesChunk {
    protected SmbFilesChunk(boolean preferSmb1, String signingMode,
                      android.content.Context appCtx) {
        super(preferSmb1, signingMode, appCtx);
    }
    public List<MediaItem> listFiles(Context ctx, String smbUri, String user, String pass) {
        try {
            return listFilesInner(ctx, smbUri, user, pass);
        } catch (Throwable t) {
            lastError = "Something went wrong while listing this folder — please try again.";
            lastDiagnostics = "unexpected error: " + String.valueOf(t.getMessage());
            return new ArrayList<MediaItem>();
        }
    }

    protected List<MediaItem> listFilesInner(Context ctx, String smbUri, String user, String pass) {
        lastError = "";
        lastEngine = "";
        lastGuest = false;
        lastDomain = "";
        lastReachable = false;
        lastNeedsCredentials = false;
        lastProvenAuthFailure = false;
        StringBuilder diag = new StringBuilder();
        if (isServerRoot(smbUri)) {
            List<String> shares = listShares(ctx, SmbUriChunk.hostOf(smbUri), user, pass);
            // listShares already recorded engine + domain + diagnostics.
            List<MediaItem> out = new ArrayList<>();
            for (String s : shares) {
                out.add(new MediaItem(s, "smb://" + SmbUriChunk.hostOf(smbUri) + "/" + s + "/", true, true, 0));
            }
            return out;
        }
        boolean haveCreds = user != null && !user.isEmpty();
        String cleanUri = SmbUriChunk.stripCredentials(smbUri);
        // v14 — ONE browse, VLC's way (see listSharesInner). No
        // dialog-first / url+opts / JCIFS chain, no deadlines: the
        // parse completes (EndReached) or it fails, and that answer
        // is final. A completed parse with zero items IS a genuinely
        // empty folder — completion is signalled by the event, not by
        // the item count.
        progress("Opening " + shareOf(smbUri) + "\u2026");
        List<MediaItem> items = VlcSmb.browse(ctx, cleanUri, user, pass);
        noteBrowse();
        if (items != null && !VlcSmb.diagnosisIsAuthFailure(VlcSmb.lastNativeDiagnosis())) {
            diagAppend(diag, "browse: OK (" + items.size() + " items)");
            // v15 fix 4: a browse that COMPLETES with zero items while
            // we have NO credentials is not proof the folder is empty
            // — the server lists its shares to guests but will not show
            // a share's contents without a login (v14: tap the USB share as
            // guest -> "Nothing here yet", never asked). Mark it "needs
            // credentials" so the UI auto-offers sign-in instead of
            // dead-ending. With real credentials, zero items IS a
            // genuinely empty folder and must never prompt.
            if (items.isEmpty() && !haveCreds && !isServerRoot(smbUri)) {
                lastNeedsCredentials = true;
            }
            // v1.2: guarantee .apk files are visible. libVLC's browse
            // returns every entry it sees, but that is not a promise
            // about non-media files — so merge in any .apk the JCIFS
            // listing of the same folder sees (dedup by name). JCIFS
            // is the same client the thumbnail downloader already
            // uses (openFile), SMB1 included. A failed JCIFS listing
            // just skips the merge — the VLC result stands.
            items = mergeApkEntries(items, smbUri, user, pass);
            return finishFiles(items, diag, engine(), !haveCreds, "");
        }
        diagAppend(diag, "browse: " + browseFailureText());
        lastDiagnostics = diag.toString();
        if (lastProvenAuthFailure) {
            lastNeedsCredentials = !haveCreds;
            lastError = "Access denied \u2014 the username or password was rejected by this server.";
        } else if (lastReachable) {
            lastNeedsCredentials = !haveCreds;
            lastError = "Could not list this folder \u2014 the server answered but listed nothing.";
        } else {
            lastError = "Could not list this folder \u2014 check the server is on and on the same Wi-Fi.";
        }
        return new ArrayList<MediaItem>();
    }

    /** v1.2: merge .apk files from a JCIFS listing of the same folder
     *  into a libVLC browse result. Only .apk files — no other
     *  non-media type is added, so the library does not fill up with
     *  text files and images. An APK the VLC browse already returned
     *  keeps its entry, but gains the real file size (VLC reports 0);
     *  an APK only JCIFS saw is added with its JCIFS URL (already
     *  encoded, so it downloads the same way). Never throws. */
    protected List<MediaItem> mergeApkEntries(List<MediaItem> items, String smbUri,
                                            String user, String pass) {
        // v1.5: record the outcome — the diagnostics dialog shows
        // whether JCIFS could even list this folder, and why not.
        lastApkMergeError = "";
        lastApkMergeInfo = "";
        try {
            SmbFile dir = openFile(SmbUriChunk.ensureTrailingSlash(SmbUriChunk.stripCredentials(smbUri)), user, pass);
            SmbFile[] files = dir.listFiles();
            if (files == null) {
                lastApkMergeError = "listFiles() returned null";
                return items;
            }
            lastApkMergeInfo = "OK (" + files.length + " entries listed)";
            java.util.Map<String, MediaItem> byName = new java.util.HashMap<>();
            for (MediaItem m : items) {
                byName.put(m.name.toLowerCase(java.util.Locale.US), m);
            }
            List<MediaItem> out = new ArrayList<>(items);
            for (SmbFile f : files) {
                String n;
                try {
                    if (f.isDirectory()) continue;
                    n = f.getName();
                } catch (Exception e) { continue; }
                if (n == null) continue;
                try { n = java.net.URLDecoder.decode(n.replace("+", "%2B"), "UTF-8"); } catch (Exception ignored) {}
                if (!n.toLowerCase(java.util.Locale.US).endsWith(".apk")) continue;
                long len = -1;
                try { len = f.length(); } catch (Exception ignored) {}
                MediaItem existing = byName.get(n.toLowerCase(java.util.Locale.US));
                if (existing == null) {
                    String itemUri;
                    try { itemUri = SmbUriChunk.stripCredentials(f.getURL().toString()); }
                    catch (Exception e) {
                        itemUri = SmbUriChunk.ensureTrailingSlash(SmbUriChunk.stripCredentials(smbUri)) + n;
                    }
                    out.add(new MediaItem(n, itemUri, false, true, len > 0 ? len : 0));
                } else if (existing.isApk() && existing.size <= 0 && len > 0) {
                    int idx = out.indexOf(existing);
                    out.set(idx, new MediaItem(existing.name, existing.uri, false, true, len));
                }
            }
            return out;
        } catch (Throwable t) {
            // v1.5: was silently swallowed — this is the "folder
            // listing via JCIFS also failed" line in the diagnostics.
            String m = t.getMessage();
            lastApkMergeError = t.getClass().getSimpleName()
                    + (m == null ? "" : ": " + m);
            return items;
        }
    }

    /** Success path for listFiles: record engine + domain + diagnostics, clear the error. */
    protected List<MediaItem> finishFiles(List<MediaItem> items, StringBuilder diag,
                                        String engine, boolean guest, String domain) {
        lastEngine = engine;
        lastGuest = guest;
        lastDomain = domain == null ? "" : domain;
        lastDiagnostics = diag.toString();
        lastError = "";
        return items;
    }

    /** Share segment of smb://host/share/... ("" for a server root). */
    protected static String shareOf(String smbUri) {
        try {
            String rest = SmbUriChunk.stripCredentials(smbUri).substring("smb://".length());
            int slash = rest.indexOf('/');
            if (slash < 0) return "";
            String after = rest.substring(slash + 1);
            int slash2 = after.indexOf('/');
            return slash2 >= 0 ? after.substring(0, slash2) : after;
        } catch (Exception e) {
            return "";
        }
    }

    /** Server root (smb://host/ with no share segment)? Public so
     *  BrowserActivity can tell a server-root listing from a folder
     *  listing when it offers sign-in. */
    public static boolean isServerRoot(String smbUri) {
        if (smbUri == null || !smbUri.startsWith("smb://")) return false;
        String rest = smbUri.substring("smb://".length());
        int slash = rest.indexOf('/');
        // "host" or "host/" — no share segment after the host.
        return slash < 0 || slash == rest.length() - 1;
    }

    public SmbFile openFile(String smbUri, String user, String pass) throws Exception {
        CIFSContext ctx = ctxFor(user, pass);
        if (ctx == null) {
            // v1.6: never pass a null context into `new SmbFile(...)`
            // — that is the NPE the v1.5 diagnostics video proved
            // ("getUrlHandler() on a null object reference"). Fail
            // with the real construction cause instead, so the
            // diagnostics can name it.
            // v1.7: short per-attempt summary here — this message
            // lands in the on-screen diagnostics (one line), while
            // the full exception text stays in contextStartError
            // for the Downloads diagnostics file.
            throw new java.io.IOException("JCIFS context could not be started"
                    + (contextStartSummary.isEmpty() ? "" : ": " + contextStartSummary));
        }
        // v9: JCIFS gets credentials via the context, never from the
        // URL — strip any userinfo first (a percent-encoded password
        // in the URL would confuse JCIFS's own URL parsing).
        // v2.5.7: ALSO percent-decode the path before handing it to
        // JCIFS — see decodeSmbPath. Without it, every file or
        // folder with a space in its name fails with
        // OBJECT_NAME_NOT_FOUND (the server is asked for a file
        // literally named "4K%20Wallpaper...").
        return new SmbFile(SmbUriChunk.decodeSmbPath(SmbUriChunk.stripCredentials(smbUri)), ctx);
    }

    /** v2.5.7 — percent-decode the PATH of an smb:// URI (RFC 3986
     *  %XX sequences only, UTF-8 bytes): the fix for the watched /
     *  "Up next" delete and copy failures, and for the old
     *  already-known SMB audio copy/delete bug — all the same root
     *  cause, proven against jcifs-ng 2.1.10 itself:
     *
     *  libVLC browse URIs are percent-encoded ("4K%20Wallpaper
     *  1080p60.mp4", "Bleach%20TYBW%20S04/"), and so is every URI
     *  built from one (the copy picker's destination folder URI).
     *  jcifs-ng NEVER percent-decodes the URL path:
     *  SmbResourceLocatorImpl.canonicalizePath() copies
     *  url.getPath() verbatim into the UNC path, so JCIFS asked the
     *  server for a file literally named "4K%20Wallpaper..." and a
     *  folder literally named "Bleach%20TYBW%20S04" — neither
     *  exists, so the server answers NT_STATUS_OBJECT_NAME_NOT_FOUND
     *  (0xC0000034, file) or NT_STATUS_OBJECT_PATH_NOT_FOUND
     *  (0xC000003A, folder). Verified with the real jar:
     *  new SmbFile("smb://h/sda1/4K%20Wallpaper.mp4").getUncPath()
     *  is "\4K%20Wallpaper.mp4", while the raw-space form gives the
     *  real "\4K Wallpaper.mp4".
     *
     *  Why it LOOKED like history: the files Neel had just played
     *  (the wallpaper video, songs, the E10 episode) happened to be
     *  the ones with spaces in their names; the unwatched files that
     *  worked were spaceless names, or folder copies — which build
     *  every path from raw `name` strings (FolderTree) and so never
     *  carried an escape. History itself is never consulted by the
     *  delete/copy engine (FileCopier has no HistoryStore reference
     *  at all) and the adapter never mutates a URI — the badge was a
     *  red herring. After this fix, a watched file and an unwatched
     *  file take the exact same code path with the exact same URI.
     *
     *  Only the PATH is decoded (the part after "smb://host/") —
     *  never the host (an IPv6 zone id is "%25"-encoded there) and
     *  never userinfo (already stripped by the caller). Only %XX
     *  sequences are decoded, byte by byte over UTF-8 — NEVER
     *  java.net.URLDecoder, which would turn a literal '+' in a
     *  filename into a space. A '%' that is not a valid %XX escape
     *  is left literally, so a filename that genuinely contains a
     *  bare '%' still works. One documented edge case remains: a
     *  filename that literally contains a "%XX" hex pair (e.g. a
     *  file really named "50%20off.mp4") cannot be told apart from
     *  an encoded space at this layer and decodes to a space — such
     *  names are vanishingly rare, and every real media file with a
     *  space in it was broken without this fix.
     *
     *  This is the SINGLE choke point: every JCIFS operation in the
     *  app goes through openFile (delete, copy source and
     *  destination, APK install/download, thumbnail listing,
     *  FolderTree walks, free-space checks), so one decode here
     *  fixes them all. History keys, browse URIs and play URIs are
     *  deliberately NOT decoded — libVLC wants the encoded form,
     *  and the history key must stay byte-identical to what the
     *  player saved, or the Watched/Resume/Up-next badges break. */
}
