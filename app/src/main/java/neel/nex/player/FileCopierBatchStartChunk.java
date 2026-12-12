package neel.nex.player;

import android.app.Activity;


import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

import jcifs.smb.SmbException;
import jcifs.smb.SmbFile;

/**
 * v2.4-phone: copy ONE file to another folder — every direction:
 * Internal -> SMB / OTG / Internal, SMB -> Internal / OTG / SMB,
 * OTG -> Internal / SMB / OTG. Files only, one at a time, always
 * with the destination picked by the user (BrowserActivity in pick
 * mode) and a conflict ask when the name already exists.
 *
 * What VLC itself has (cloned vlc-android source, read before
 * writing this): VLC has NO file-copy flow — its browser only
 * deletes (ConfirmDeleteDialog, then medialibrary / FileUtils),
 * and its FilePickerActivity only PICKS a path. So there is
 * nothing to port here; the engines are the ones this app already
 * owns, the same two as delete (v2.2):
 *   - local / OTG sides: plain buffered streams on the mounted
 *     filesystem paths (FileInputStream -> FileOutputStream).
 *   - SMB sides: JCIFS-ng streams — SmbFile.getInputStream() to
 *     read, SmbFile.getOutputStream() to write — with the SAME
 *     saved-login resolution as delete/APK install (passed-in
 *     login first, then the saved login in Prefs — never guest).
 * Every direction is just a stream copy between those two engines;
 * the bytes always flow through the phone (no server-side copy).
 *
 * Purely additive: nothing in the browser, player or history is
 * changed except through the callbacks below. A copy never
 * overwrites silently, never leaves a partial file behind, and
 * never touches the app's own files.
 */
/** Chunk of FileCopier — split for size only; behavior identical to the
 *  original single file. See FileCopier for the assembled class. */
abstract class FileCopierBatchStartChunk extends FileCopierTransferChunk {
    static boolean isInsideLocal(String folder, String path) {
        try {
            String f = new File(folder).getCanonicalPath();
            String p = new File(path).getCanonicalPath();
            return p.startsWith(f.endsWith(File.separator) ? f : f + File.separator);
        } catch (Exception e) {
            return false;
        }
    }

    /** Same credential resolution as delete / APK install:
     *  passed-in login first, then the saved login for this host
     *  in Prefs — never guest. Returns null when no login is on
     *  file anywhere (caller must ask the user to sign in). */
    protected static Creds resolveCreds(Activity activity, String uri,
                                      String user, String pass) {
        if (user != null && !user.isEmpty()) {
            return new Creds(user, pass == null ? "" : pass);
        }
        try {
            String host = SmbClient.hostOf(uri);
            String[] saved = new Prefs(activity).credsFor(host);
            if (saved != null) return new Creds(saved[0], saved[1]);
        } catch (Exception ignored) {}
        return null;
    }

    /** Join a (decoded) name/rel path onto a destination folder.
     *  SMB destinations get per-segment percent-encoding, so a
     *  name like "%2e%2e", "a#b" or "a?b" stays a literal name
     *  and can never become navigation or a query. Local paths
     *  join raw (the filesystem takes the name as-is). */
    protected static String joinName(String folderUri, String name) {
        if (folderUri != null && folderUri.startsWith("smb://")) {
            return FileOps.childRelUri(folderUri, name, true, false);
        }
        return ensureTrailingSlash(folderUri) + name;
    }

    /** M4 containment: the final destination must resolve strictly
     *  inside the chosen folder (both SMB and local). */
    protected static boolean destContained(String destFolderUri, String destUri) {
        return FileOps.isStrictlyInside(destUri, destFolderUri);
    }

    /** Local symlink protection: no existing component of the
     *  destination (the file itself or a folder above it, below
     *  the chosen folder) may be a symlink to elsewhere — copying
     *  must not overwrite through a link. Canonical comparison,
     *  no java.nio (API 26+) needed. */
    protected static boolean localDestSymlinkSafe(String destFolderUri, String destUri) {
        try {
            String folderCanon = new File(destFolderUri).getCanonicalPath();
            File dest = new File(destUri);
            String destCanon = dest.getCanonicalPath();
            if (!destCanon.startsWith(folderCanon + File.separator)) return false;
            // Expected path if no component were a link.
            String rel = destCanon.substring(folderCanon.length() + 1);
            // Walk existing components from the folder down.
            String[] segs = new File(destUri).getAbsolutePath()
                    .substring(new File(destFolderUri).getAbsolutePath().length())
                    .split(File.separator);
            File cur = new File(folderCanon);
            for (String seg : segs) {
                if (seg.isEmpty() || seg.equals(".")) continue;
                if (seg.equals("..")) return false;
                cur = new File(cur, seg);
                if (cur.exists() && !cur.getCanonicalPath().equals(
                        new File(cur.getParentFile().getCanonicalPath(), seg).getPath())) {
                    return false;
                }
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    protected static String ensureTrailingSlash(String u) {
        return u.endsWith("/") ? u : u + "/";
    }

    /** Same-file guard: local = canonical paths equal; SMB =
     *  stripped URIs equal (case-insensitive — servers differ on
     *  case, and copying a file onto itself must never truncate
     *  it to zero bytes). */
    protected static boolean sameFile(MediaItem src, String destFileUri) {
        try {
            if (src.isSmb) {
                return FileOps.samePlace(src.uri, destFileUri);
            }
            File a = new File(src.uri);
            File b = new File(destFileUri);
            return a.getCanonicalPath().equals(b.getCanonicalPath());
        } catch (Exception e) {
            return src.uri.equals(destFileUri);
        }
    }

    /** Safety: only copy a file that lives inside the folder the
     *  user was browsing — never anything outside it. Same check
     *  as delete (canonical-path prefix for local, URI prefix for
     *  SMB). */
    protected static boolean isInsideFolder(MediaItem item, String folderUri) {
        if (item == null || item.uri == null || folderUri == null || folderUri.isEmpty()) {
            return false;
        }
        if (item.uri.equals(folderUri)) return false;
        try {
            if (item.isSmb) {
                // Segment-aware (decoded, dot-resolved), not a raw
                // string prefix: share2 is not inside share.
                return FileOps.isStrictlyInside(item.uri, folderUri);
            }
            File folder = new File(folderUri);
            File file = new File(item.uri);
            String folderPath = folder.getCanonicalPath();
            String filePath = file.getCanonicalPath();
            return filePath.startsWith(folderPath + File.separator);
        } catch (Exception e) {
            return false;
        }
    }

    /** Real reasons for a copy failure, in plain words. SMB:
     *  JCIFS NT status codes (same mapping as delete) plus
     *  STATUS_DISK_FULL for "not enough space". Local: errno
     *  words. Never a generic "could not copy". isSource=true
     *  blames the source side (read failed); false blames the
     *  destination side (write failed) when the message fits. */
    protected static String classifyError(Exception e, boolean isSource) {
        String m = e == null ? "" : String.valueOf(e.getMessage());
        String up = m.toUpperCase(Locale.US);
        if (e instanceof SmbException) {
            int status = ((SmbException) e).getNtStatus();
            if (status == 0xC0000022) return "Permission denied — this user cannot copy files on this server.";
            if (status == 0xC0000034) return "File not found — it may already be gone.";
            // v2.5.7: OBJECT_PATH_NOT_FOUND (0xC000003A) — the
            // FOLDER in the path does not exist (e.g. the copy
            // destination folder). Same honest wording: the path
            // is not there.
            if (status == 0xC000003A) return "File not found — it may already be gone.";
            if (status == 0xC0000043) return "File is in use — close it in any other app and try again.";
            if (status == 0xC000006D) return "Sign-in rejected — the username or password was rejected by this server.";
            if (status == 0xC000007F) return "Not enough space on the destination.";
        }
        // v2.5.7: the status is LOST when jcifs wraps the real
        // exception (SmbFileOutputStream's constructor rethrows
        // SmbException.wrap(e), whose status is
        // NT_STATUS_UNSUCCESSFUL) — so match the message text too.
        // "The system cannot find the path specified." is
        // OBJECT_PATH_NOT_FOUND's text and "The system cannot find
        // the file specified." is OBJECT_NAME_NOT_FOUND's; either
        // way the path is not there, and the user must never see
        // the raw NT text again.
        if (up.contains("CANNOT FIND THE PATH") || up.contains("CANNOT FIND THE FILE")) {
            return "File not found — it may already be gone.";
        }
        if (up.contains("ACCESS_DENIED") || up.contains("ACCESS IS DENIED")) {
            return "Permission denied — this user cannot copy files on this server.";
        }
        if (up.contains("OBJECT_NAME_NOT_FOUND") || up.contains("NOT_FOUND")
                || up.contains("NO SUCH FILE") || up.contains("ENOENT")) {
            return "File not found — it may already be gone.";
        }
        if (up.contains("SHARING_VIOLATION") || up.contains("IN USE") || up.contains("EBUSY")) {
            return "File is in use — close it in any other app and try again.";
        }
        if (up.contains("LOGON_FAILURE")) {
            return "Sign-in rejected — the username or password was rejected by this server.";
        }
        if (up.contains("NO SPACE") || up.contains("ENOSPC") || up.contains("DISK FULL")) {
            return "Not enough space on the destination.";
        }
        if (up.contains("PERMISSION") || up.contains("EACCES") || up.contains("DENIED")) {
            return "Permission denied — NexPlayer cannot copy this file.";
        }
        if (up.contains("CONNECTION") || up.contains("TIMEOUT") || up.contains("UNREACHABLE")) {
            return "Could not reach the server — check the connection and try again.";
        }
        if (up.contains("READ-ONLY") || up.contains("EROFS")) {
            return "This storage is read-only — files cannot be copied to it.";
        }
        return m.isEmpty() ? "Could not copy this file."
                : "Could not copy this file — " + m;
    }

    // ---------------------------------------------------------------
    // v2.5-phone: BATCH + FOLDER copy. Several items (files and
    // folders mixed) into ONE destination folder, one after another
    // on ONE background thread. Same engines as a single-file copy
    // (buffered streams locally, JCIFS streams for SMB, same
    // saved-login resolution, never guest). A failure on one item is
    // recorded and the rest still go; the summary at the end is
    // honest about what went, what failed, and what the user
    // skipped. Cancelling stops the copy and removes the partial
    // destination (the in-progress file, and any folder created for
    // the item being copied); items already fully copied stay —
    // they are complete copies, not partial ones. The single-file
    // flow above (startCopy / prepareAndCopy / runCopy) is
    // untouched — the batch path reuses only its stateless helpers
    // (resolveCreds, joinName, sameFile, firstFreeName,
    // classifyError, deletePartial).
    // ---------------------------------------------------------------

    /** v2.5-phone: result of a batch copy (several items at once,
     *  files and folders mixed). failures are "name — reason" lines;
     *  skipped are the names the user chose not to copy (a conflict
     *  answered Cancel). Empty failures + skipped means everything
     *  went. */
    public interface BatchListener {
        /** destinations: where each copied item ACTUALLY landed
         *  (source key URI -> actual destination key URI), including
         *  "Keep both" renames and files inside merged folders. A
         *  Move migrates remembered state to these, never to the
         *  name it merely asked for. */
        void onFinished(int copiedItems, java.util.List<String> failures,
                        java.util.List<String> skipped,
                        java.util.List<DestinationMapping> destinations);
        void onNeedsSignIn(String side);
        void onCancelled();
    }

    /** One copied item's real destination, in remembered-state key
     *  form (credentials-stripped, SMB segments encoded exactly as
     *  the listing will show them — FileOps.childUri). merged=true
     *  only for a folder merged into an existing destination folder:
     *  its destination-only contents keep their remembered state. */
    public static final class DestinationMapping {
        public final String sourceUri, actualDestUri;
        public final boolean isDirectory, merged;
        DestinationMapping(String s, String d, boolean dir, boolean merged) {
            sourceUri = s; actualDestUri = d; isDirectory = dir; this.merged = merged;
        }
    }

    /** v2.5-phone: "apply to all" state for file conflicts inside
     *  one batch — one answer covers every conflict after it. */
    protected static final class CopyPolicy {
        static final int ASK = 0, OVERWRITE = 1, KEEP_BOTH = 2, SKIP = 3;
        int fileConflict = ASK;
        /** 4.1: files in the whole batch (folders walked) and how many
         *  have been reached — "Now: name · 2 of 3", "Apply to all (n more)". */
        int filesTotal, filesDone;
    }

    /** v2.5-phone: one prepared batch item — sized (and, for a
     *  folder, walked) before the copy starts, so total bytes and
     *  free space are known up front and a failure is found before
     *  any byte moves. failure != null means: skip this item, its
     *  reason goes in the summary. */
    protected static final class Prepared {
        final MediaItem item;
        long size;
        java.util.List<FolderTree.Entry> tree;
        String failure;
        Prepared(MediaItem item) { this.item = item; }
    }

    /** v2.5-phone: one file-copy outcome inside a batch. */
    protected static final int FILE_OK = 0;
    protected static final int FILE_SKIPPED = 1;
    protected static final int FILE_FAILED = 2;

    /** v2.5-phone: one folder-copy outcome inside a batch. */
    protected static final int BATCH_COPIED = 0;
    protected static final int BATCH_SKIPPED = 1;
    protected static final int BATCH_FAILED = 2;

    /** v2.5-phone: one conflict answer from the user (file). */
    protected static final class ConflictAnswer {
        int choice; // 0 overwrite, 1 keep both, 2 cancel/skip
        boolean applyAll;
    }

    /** v2.5-phone: one folder-conflict answer from the user. */
    protected enum FolderAnswer { MERGE, KEEP_BOTH, CANCEL }

    /**
     * v2.5-phone: copy SEVERAL items (files and folders mixed) into
     * ONE destination folder. Returns false when the batch did NOT
     * start (it bounced to a permission ask or a sign-in ask
     * instead) — the caller must not show progress then. The
     * progress dialog (overall percent + current file + Cancel)
     * belongs to the batch and is created here, only when the work
     * really starts.
     */
    public static boolean startCopyItems(final Activity activity,
                                         final java.util.List<MediaItem> items,
                                         final String srcFolderUri,
                                         final String srcUser, final String srcPass,
                                         final String destFolderUri, final boolean destIsSmb,
                                         final String destUser, final String destPass,
                                         final String destTitle, final SmbClient smb,
                                         final boolean allowSignInAsk,
                                         final boolean isMove,
                                         final BatchListener listener) {
        if (activity == null || activity.isFinishing() || items == null || items.isEmpty()
                || listener == null || destFolderUri == null || destFolderUri.isEmpty()) {
            return false;
        }
        // A local side needs the storage permission — ask FIRST,
        // never attempt a copy that is guaranteed to fail.
        boolean anyLocal = !destIsSmb;
        for (MediaItem it : items) if (!it.isSmb) { anyLocal = true; break; }
        if (anyLocal && storagePermissionMissing(activity)) {
            askStoragePermission(activity);
            return false;
        }
        // Resolve the logins for the SMB sides now, on the UI
        // thread (Prefs reads are cheap). A missing login bounces
        // to onNeedsSignIn before any I/O is attempted.
        String smbUri = null;
        for (MediaItem it : items) if (it.isSmb) { smbUri = it.uri; break; }
        final Creds srcCreds = smbUri != null
                ? resolveCreds(activity, smbUri, srcUser, srcPass) : null;
        final Creds destCreds = destIsSmb
                ? resolveCreds(activity, destFolderUri, destUser, destPass) : null;
        if (smbUri != null && srcCreds == null) {
            if (allowSignInAsk) {
                listener.onNeedsSignIn(SIDE_SOURCE);
            } else {
                // Second attempt, still no login: nothing can be
                // read from the SMB side — report it as the batch
                // result instead of starting work that cannot go.
                final java.util.List<String> failures = new java.util.ArrayList<>();
                failures.add("Sign-in rejected — NexPlayer could not copy these files.");
                FileCopier.runOnUi(activity, new Runnable() {
                    @Override public void run() {
                        listener.onFinished(0, failures, new java.util.ArrayList<String>(),
                                new java.util.ArrayList<DestinationMapping>());
                    }
                });
            }
            return false;
        }
        if (destIsSmb && destCreds == null) {
            if (allowSignInAsk) {
                listener.onNeedsSignIn(SIDE_DESTINATION);
            } else {
                // Second attempt, still no login: nothing can be
                // written to the SMB side — report it as the batch
                // result instead of starting work that cannot go.
                final java.util.List<String> failures = new java.util.ArrayList<>();
                failures.add("Sign-in rejected — NexPlayer could not copy these files.");
                FileCopier.runOnUi(activity, new Runnable() {
                    @Override public void run() {
                        listener.onFinished(0, failures, new java.util.ArrayList<String>(),
                                new java.util.ArrayList<DestinationMapping>());
                    }
                });
            }
            return false;
        }
        // The batch runs on ONE background thread; the dialog is
        // created here, on the UI thread, and only now that the
        // work is really starting.
        final java.util.concurrent.atomic.AtomicBoolean cancelled =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        // 4.1 Phase 4: the design's progress sheet (§4.14).
        final CopySheet progress = new CopySheet(activity,
                CopySheet.titleFor(activity, items.size(), isMove), isMove,
                () -> cancelled.set(true));
        progress.show();
        // R10: sources are busy until the transfer (and, for a move,
        // the delete + key migration) finishes — rename/delete/
        // move/share on them is refused meanwhile, sheet hidden or
        // not. Unregistered in runBatchCopy's completion, except a
        // move handed to the listener, which unregisters after its
        // delete step.
        java.util.List<String> srcUris = new java.util.ArrayList<>();
        for (MediaItem it : items) srcUris.add(it.uri);
        TransferService.registerInFlight(srcUris);
        final CopyPolicy policy = new CopyPolicy();
        new Thread(new Runnable() {
            @Override public void run() {
                FileCopierBatchChunk.runBatchCopy(activity, items, srcFolderUri, srcCreds,
                        destFolderUri, destIsSmb, destCreds, destTitle,
                        smb, policy, cancelled, progress, isMove, listener);
            }
        }).start();
        return true;
    }

    /** v2.5-phone: the batch itself, on a background thread. Prep
     *  first (size every item, walk every folder, refuse self-copies,
     *  check the destination has room for all of it), then copy
     *  item by item. A failure in prep skips that item — no byte
     *  moves for it.
     *  v3.4.1-phone: the foreground service is started here (the
     *  batch's prep does I/O too, and the copy must survive the
     *  app going to the background at any point) and stopped in
     *  the completion block at the end of this method. */
}
