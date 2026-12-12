package neel.nex.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

import androidx.core.app.ActivityCompat;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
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
public class FileCopier {

    /** Runtime storage-permission request for a copy on Android 8
     *  and below (WRITE_EXTERNAL_STORAGE). Android 10+ uses the
     *  all-files settings screen instead — no runtime request
     *  exists for it. */
    public static final int REQ_COPY_STORAGE = 2102;

    /** v2.5.3: stream buffer for the sequential copy, 64 KB (the
     *  v2.5.1 512 KB is reverted with the JCIFS uncap — see
     *  SmbClient: a Java buffer larger than the transport ceiling
     *  is pointless, the SMB layer chunks every request to ~64 KB
     *  anyway. The parallel engine below uses its own chunk
     *  buffers. One bounded 64 KB array per copy thread; a whole
     *  file is never loaded into RAM. */
    private static final int COPY_BUFFER_SIZE = 64 * 1024;

    /** Which side of the copy needs a login. */
    public static final String SIDE_SOURCE = "source";
    public static final String SIDE_DESTINATION = "destination";

    public interface Listener {
        /** The file is copied. destTitle is the friendly name of
         *  the folder it landed in (for the toast). */
        void onCopied(String destUri, String destTitle);
        /** The file was NOT copied; reason is a real one, in plain
         *  words. No partial file is left behind. */
        void onFailed(String reason);
        /** No login on file for one SMB side — the caller should
         *  ask the user to sign in first (BrowserActivity does
         *  this through its pendingCopy flow, the same shape as
         *  pendingDeleteItem), then retry with allowSignInAsk=false. */
        void onNeedsSignIn(String side);
        /** The user cancelled (progress dialog or conflict
         *  dialog) — nothing was copied, no partial file left. */
        void onCancelled();
    }

    /** One resolved login for an SMB side. */
    private static final class Creds {
        final String user, pass;
        Creds(String u, String p) { user = u; pass = p; }
    }

    /** True when a LOCAL side of the copy would fail for permission
     *  reasons — the caller must ask first (see askStoragePermission),
     *  never attempt the copy and report a generic failure. SMB-only
     *  copies need no storage permission. */
    public static boolean storagePermissionMissing(Activity activity) {
        return FileDeleter.storagePermissionMissing(activity);
    }

    /** Ask for the storage permission a local copy needs, in plain
     *  words. Android 10+: the all-files-access system screen (the
     *  same screen PermissionsActivity uses). Android 8 and below:
     *  a normal runtime permission request, whose result lands in
     *  onRequestPermissionsResult(REQ_COPY_STORAGE). */
    public static void askStoragePermission(final Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        new AlertDialog.Builder(activity)
                .setTitle(R.string.copy_no_permission_title)
                .setMessage(R.string.copy_no_permission_msg)
                .setPositiveButton(R.string.copy_open_settings,
                        new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            try {
                                Intent i = new Intent(
                                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                                i.setData(Uri.parse("package:" + activity.getPackageName()));
                                activity.startActivity(i);
                            } catch (Exception e) {
                                activity.startActivity(new Intent(
                                        Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                            }
                        } else {
                            ActivityCompat.requestPermissions(activity,
                                    new String[]{android.Manifest.permission
                                            .WRITE_EXTERNAL_STORAGE},
                                    REQ_COPY_STORAGE);
                        }
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /**
     * Entry point, called on the UI thread after the user picked a
     * destination folder in the picker. srcUser/srcPass are the
     * login the SOURCE folder was opened with; destUser/destPass
     * are the login the DESTINATION folder was opened with (both
     * may be empty — saved logins in Prefs are tried next, exactly
     * like delete). allowSignInAsk=false means: do NOT bounce back
     * to onNeedsSignIn (the user already signed in once and it
     * still failed) — report "Sign-in rejected" instead, so it can
     * never loop dialogs.
     */
    public static void startCopy(final Activity activity, final MediaItem src,
                                 final String srcFolderUri,
                                 final String srcUser, final String srcPass,
                                 final String destFolderUri, final boolean destIsSmb,
                                 final String destUser, final String destPass,
                                 final String destTitle,
                                 final SmbClient smb,
                                 final boolean allowSignInAsk,
                                 final Listener listener) {
        if (activity == null || activity.isFinishing() || src == null
                || listener == null || destFolderUri == null
                || destFolderUri.isEmpty()) {
            return;
        }
        if (src.isDirectory) return; // files only, one at a time
        // A local side needs the storage permission — ask FIRST,
        // never attempt a copy that is guaranteed to fail.
        if ((!src.isSmb || !destIsSmb) && storagePermissionMissing(activity)) {
            askStoragePermission(activity);
            return;
        }
        // Resolve the logins for the SMB sides now, on the UI
        // thread (Prefs reads are cheap). A missing login bounces
        // to onNeedsSignIn before any I/O is attempted.
        final Creds srcCreds = src.isSmb ? resolveCreds(activity, src.uri, srcUser, srcPass) : null;
        final Creds destCreds = destIsSmb ? resolveCreds(activity, destFolderUri, destUser, destPass) : null;
        if (src.isSmb && srcCreds == null) {
            if (allowSignInAsk) listener.onNeedsSignIn(SIDE_SOURCE);
            else listener.onFailed("Sign-in rejected — NexPlayer could not copy this file.");
            return;
        }
        if (destIsSmb && destCreds == null) {
            if (allowSignInAsk) listener.onNeedsSignIn(SIDE_DESTINATION);
            else listener.onFailed("Sign-in rejected — NexPlayer could not copy this file.");
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                prepareAndCopy(activity, src, srcFolderUri, srcCreds,
                        destFolderUri, destIsSmb, destCreds, destTitle,
                        smb, listener);
            }
        }).start();
    }

    /** Prep on a background thread (stat + free space + conflict
     *  check are all I/O): size the source, refuse a same-file
     *  copy, check free space on the destination, and find whether
     *  the name already exists there. A conflict is asked on the
     *  UI thread; the actual copy runs after the answer. */
    private static void prepareAndCopy(final Activity activity, final MediaItem src,
                                       final String srcFolderUri, final Creds srcCreds,
                                       final String destFolderUri, final boolean destIsSmb,
                                       final Creds destCreds, final String destTitle,
                                       final SmbClient smb, final Listener listener) {
        // Safety: only copy a file that lives inside the folder the
        // user was browsing — never anything outside it.
        if (!isInsideFolder(src, srcFolderUri)) {
            failOnUi(activity, listener, "That file is not in this folder.");
            return;
        }
        // v3.4: the name comes from the server — refuse one that
        // could climb out of the destination ("../x", "a/b").
        if (!FolderTree.isSafeName(src.name)) {
            failOnUi(activity, listener, "This file's name could write outside the "
                    + "destination folder, so it was not copied.");
            return;
        }
        final String destFileUri = joinName(destFolderUri, src.name);
        // Same-file guard: copying a file onto itself must never
        // truncate it to zero bytes.
        if (sameFile(src, destFileUri)) {
            failOnUi(activity, listener, "Source and destination are the same file.");
            return;
        }
        // Stat the source (for progress + the free-space check).
        long size = -1;
        try {
            if (src.isSmb) {
                SmbFile sf = smb.openFile(src.uri, srcCreds.user, srcCreds.pass);
                size = sf.length();
            } else {
                size = new File(src.uri).length();
            }
        } catch (Exception e) {
            failOnUi(activity, listener, classifyError(e, true));
            return;
        }
        // Free space on the destination — refuse before copying a
        // single byte when it cannot fit. A failed check (some
        // servers do not report it) is skipped, never fatal.
        if (size > 0) {
            try {
                long free = -1;
                if (destIsSmb) {
                    SmbFile df = smb.openFile(ensureTrailingSlash(destFolderUri),
                            destCreds.user, destCreds.pass);
                    try { free = df.getDiskFreeSpace(); } catch (Exception ignored) {}
                } else {
                    free = new File(destFolderUri).getUsableSpace();
                }
                if (free >= 0 && free < size) {
                    failOnUi(activity, listener,
                            "Not enough space on the destination — this file needs "
                            + MediaItem.formatSize(size) + ".");
                    return;
                }
            } catch (Exception ignored) { /* check skipped */ }
        }
        // Does the name already exist at the destination?
        boolean exists = false;
        try {
            if (destIsSmb) {
                exists = smb.openFile(destFileUri, destCreds.user, destCreds.pass).exists();
            } else {
                exists = new File(destFileUri).exists();
            }
        } catch (Exception e) {
            failOnUi(activity, listener, classifyError(e, false));
            return;
        }
        final long fSize = size;
        final boolean fExists = exists;
        runOnUi(activity, new Runnable() {
            @Override public void run() {
                if (activity.isFinishing()) return;
                if (fExists) {
                    // Conflict — ask, never silently overwrite or
                    // silently skip. "Keep both" is pre-computed on
                    // the background thread below (first free name),
                    // so the dialog itself never does I/O.
                    new Thread(new Runnable() {
                        @Override public void run() {
                            final String keepBoth = firstFreeName(activity, smb,
                                    destFolderUri, destIsSmb, destCreds, src.name);
                            runOnUi(activity, new Runnable() {
                                @Override public void run() {
                                    if (activity.isFinishing()) return;
                                    showConflictDialog(activity, src, srcCreds,
                                            destFolderUri,
                                            destIsSmb, destCreds, destTitle, smb,
                                            fSize, keepBoth, listener);
                                }
                            });
                        }
                    }).start();
                } else {
                    runCopy(activity, src, srcCreds, destFileUri, destIsSmb,
                            destCreds, destTitle, smb, fSize, listener);
                }            }
        });
    }

    /** The conflict ask: Overwrite / Keep both ("name (1).ext") /
     *  Cancel. The destination path is shown plainly so there is
     *  no doubt where the file is going. srcCreds is carried
     *  through (the source login may be passed-in, not saved — it
     *  must not be re-resolved from Prefs only). */
    private static void showConflictDialog(final Activity activity, final MediaItem src,
                                           final Creds srcCreds,
                                           final String destFolderUri, final boolean destIsSmb,
                                           final Creds destCreds, final String destTitle,
                                           final SmbClient smb, final long size,
                                           final String keepBothName,
                                           final Listener listener) {
        // 4.1 Phase 4: the design's conflict dialog (§4.14) — Keep
        // both, Overwrite, Cancel (one file: nothing else to skip to).
        CopySheet.askConflict(activity, src.name, destFolderUri, keepBothName, 0, false,
                (choice, applyAll) -> {
                    if (choice == 0) {
                        runCopy(activity, src, srcCreds, joinName(destFolderUri, src.name),
                                destIsSmb, destCreds, destTitle, smb, size, listener);
                    } else if (choice == 1) {
                        runCopy(activity, src, srcCreds, joinName(destFolderUri, keepBothName),
                                destIsSmb, destCreds, destTitle, smb, size, listener);
                    } else {
                        listener.onCancelled();
                    }
                });
    }

    /** The actual copy, on a background thread, with a progress
     *  dialog (percent + Cancel). srcCreds may be null here only
     *  when it comes from the conflict dialog — re-resolve it from
     *  Prefs the same way startCopy did (the source login never
     *  changes mid-copy). Cancelling stops the copy and removes
     *  the partial destination file. Any failure removes the
     *  partial destination file too. */
    private static void runCopy(final Activity activity, final MediaItem src,
                                Creds srcCreds, final String destFileUri,
                                final boolean destIsSmb, final Creds destCreds,
                                final String destTitle, final SmbClient smb,
                                final long size, final Listener listener) {
        // Safety net only: the conflict dialog always carries the
        // resolved source login through, and startCopy refuses an
        // SMB copy with no login at all — so this should never fire.
        // If it ever does, fail honestly instead of copying as guest.
        if (src.isSmb && srcCreds == null) {
            srcCreds = resolveCreds(activity, src.uri, "", "");
            if (srcCreds == null) {
                failOnUi(activity, listener,
                        "Sign-in rejected — NexPlayer could not copy this file.");
                return;
            }
        }
        final Creds fSrcCreds = srcCreds;
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        // 4.1 Phase 4: the design's progress sheet (§4.14). Hide keeps
        // the copy going; only Cancel (or the notification) stops it.
        final CopySheet progress = new CopySheet(activity,
                CopySheet.titleFor(activity, 1, false), false, () -> cancelled.set(true));
        progress.setNow(activity.getString(R.string.copy_sheet_now, src.name, 1, 1));
        progress.setIndeterminate(size <= 0);
        progress.show();
        TransferService.registerInFlight(src.uri);
        TransferService.registerInFlight(destFileUri);
        new Thread(new Runnable() {
            @Override public void run() {
                final java.util.concurrent.atomic.AtomicLong copied =
                        new java.util.concurrent.atomic.AtomicLong(0);
                // v3.4.1-phone: from here on bytes are moving — the
                // foreground service keeps Wi-Fi + CPU awake and the
                // copy alive while the app is in the background or
                // the screen is off. It is stopped in the completion
                // block below, on every path.
                TransferService.begin(activity.getApplicationContext());
                String failure = transferFile(activity, src, fSrcCreds, destFileUri,
                        destIsSmb, destCreds, smb, cancelled, copied, size, progress, size);
                final boolean wasCancelled = isCancelled(cancelled);
                final String fail = failure;
                runOnUi(activity, new Runnable() {
                    public void run() {
                        try { progress.dismiss(); } catch (Exception ignored) {}
                        TransferService.end(activity.getApplicationContext());
                        TransferService.unregisterInFlight(src.uri);
                        TransferService.unregisterInFlight(destFileUri);
                        if (wasCancelled || fail != null) {
                            // Never leave a partial file behind.
                            deletePartial(activity, smb, destFileUri, destIsSmb, destCreds);
                            // v3.4.1-phone: the activity may have
                            // been destroyed while the copy ran in
                            // the background — a Toast/AlertDialog on
                            // it would crash (BadToken). The folder
                            // refreshes on resume anyway (load() in
                            // onResume), so the result UI is skipped
                            // when there is no activity to show it on.
                            if (activity.isFinishing() || activity.isDestroyed()) return;
                            if (wasCancelled) listener.onCancelled();
                            else listener.onFailed(fail);
                        } else {
                            if (activity.isFinishing() || activity.isDestroyed()) return;
                            listener.onCopied(destFileUri, destTitle);
                        }
                    }
                });
            }
        }).start();
    }

    // ---------------------------------------------------------------
    // v2.5.3: PARALLEL CHUNKED TRANSFER — real SMB speed WITHOUT
    // breaking the 64 KB per-request limit.
    //
    // Why this exists: 64 KB is the size of ONE SMB request, not a
    // speed limit. Speed = request size x requests in flight. Other
    // SMB apps reach 40+ MB/s by keeping many requests in flight at
    // once. JCIFS sends one request at a time and waits (~13 ms per
    // round-trip on the home router = ~5 MB/s), and the transport
    // ceiling (maximumBufferSize = 65536, hardcoded in jcifs-ng's
    // BaseConfiguration, no property to raise it) forbids any single
    // request bigger than that — v2.5.1 proved it by breaking every
    // write. So: keep every request at ~64 KB and run several of
    // them CONCURRENTLY instead.
    //
    // How it works (verified against the jcifs-ng 2.1.10 sources):
    // the file is split into 512 KB chunks; up to 8 workers each
    // own one chunk at a time (work-stealing via an AtomicInteger,
    // so a slow chunk never blocks the rest). Every worker opens
    // its OWN random-access handles — SmbRandomAccessFile for SMB
    // (one unshared file handle per instance with its own file
    // pointer; reads/writes carry explicit offsets, so concurrent
    // workers never race each other) or java.io.RandomAccessFile
    // for local files — seeks to its chunk, reads it, seeks the
    // destination to the same offset and writes it. Chunks cover
    // [0, size) exactly once, in any order, so the finished file
    // is byte-identical to a sequential copy. All handles are
    // opened UPFRONT: if any open fails, nothing has been written
    // yet and the caller falls back to the sequential copy, which
    // fails honestly if the problem is real.
    //
    // Bounds: 16 workers x 512 KB chunk buffers = 8 MB peak, plus
    // the ~64 KB per-request JCIFS buffers. A whole file is never
    // loaded into RAM. Progress is one shared AtomicLong (bytes
    // actually written); cancel stops every worker and the caller
    // removes the partial file, exactly as the sequential copy
    // does; the FIRST failure wins and is reported with the real
    // reason. Files under 2 MB, and copies with no SMB side at
    // all, stay sequential — threads would only add overhead
    // there. Folder copies and multi-select batches use this
    // engine automatically (they all funnel through transferFile).
    // ---------------------------------------------------------------

    /** Smallest file worth threading: below this, starting workers
     *  costs more than it saves. */
    private static final long PARALLEL_MIN_SIZE = 2L * 1024 * 1024;
    /** One chunk = 8 SMB requests of ~64 KB each. */
    private static final int PARALLEL_CHUNK_SIZE = 512 * 1024;
    /** Concurrent in-flight chunks. v3.4: 16 (was 8). Speed =
     *  request size x requests in flight: 8 x 64 KB per ~19 ms
     *  write round-trip is ~28 MB/s on the home router — exactly
     *  what Neel measured against CX File Explorer's 39 MB/s on
     *  the same file, same router, same Wi-Fi (videos, 10 Dec
     *  2026). The router + Wi-Fi demonstrably sustain 44 MB/s,
     *  so the ceiling was our in-flight count, not the hardware.
     *  16 x 64 KB per ~19 ms is ~54 MB/s in theory, Wi-Fi-capped
     *  around 44 in practice. Bounds: 16 workers x 512 KB chunk
     *  buffers = 8 MB peak — fine on a 2 GB TV and on phones.
     *  More threads than this would only add contention on the
     *  phone and the router. */
    private static final int PARALLEL_WORKERS = 16;
    /** v3.5.4-phone: uploads (destination is SMB) over SMBJ run
     *  16 workers x 512 KB — the SAME shape as downloads, i.e.
     *  no upload special-case at all. Why: 3.5.3 (signing OFF)
     *  changed everything. Neel's test, 10 Dec 2026: upload 76
     *  peak / 39-41 stable (was 37 / 33 with signing on), and
     *  download 69 stable, min 46.7 (was 44). The signing tax
     *  was the whole story — upload is at CX level now and
     *  download is far past it. What is left is STABILITY: the
     *  upload peaks at 76 but settles at 39-41, the download
     *  dips to 46.7. The old worker-count data (4 vs 16) was
     *  all measured WITH the signing tax, so it is worthless
     *  now; with signing off, more, smaller chunks should
     *  balance better (work-stealing with 512 KB chunks) and
     *  keep more requests in flight to smooth latency jitter.
     *  If the stable speed does not rise toward the peak, the
     *  next step is async pipelined writes on one connection.
     *  Downloads and the jcifs fallback already use 16 x
     *  512 KB. */
    private static final int PARALLEL_UPLOAD_WORKERS_SMBJ = 16;
    private static final int PARALLEL_UPLOAD_CHUNK_SIZE_SMBJ = 512 * 1024;
    /** tryParallelTransfer returns this when its setup failed
     *  before any byte was written — transferFile must run the
     *  sequential copy instead. Never shown to the user. */
    private static final String PARALLEL_FALLBACK = "__PARALLEL_FALLBACK__";

    /** One random-access side of a parallel copy (SMB or local).
     *  SmbRandomAccessFile and java.io.RandomAccessFile share no
     *  interface, so this one hides the difference. */
    private interface ChunkIO {
        void seek(long pos) throws Exception;
        /** Reads up to len bytes; -1 on end of file. */
        int read(byte[] b, int off, int len) throws Exception;
        /** Writes all len bytes at the current position. */
        void write(byte[] b, int off, int len) throws Exception;
        void close();
    }

    private static final class SmbChunkIO implements ChunkIO {
        private final jcifs.smb.SmbRandomAccessFile raf;
        SmbChunkIO(jcifs.smb.SmbRandomAccessFile raf) { this.raf = raf; }
        public void seek(long pos) throws Exception { raf.seek(pos); }
        public int read(byte[] b, int off, int len) throws Exception { return raf.read(b, off, len); }
        public void write(byte[] b, int off, int len) throws Exception { raf.write(b, off, len); }
        public void close() { try { raf.close(); } catch (Exception ignored) {} }
    }

    private static final class LocalChunkIO implements ChunkIO {
        private final java.io.RandomAccessFile raf;
        LocalChunkIO(java.io.RandomAccessFile raf) { this.raf = raf; }
        public void seek(long pos) throws Exception { raf.seek(pos); }
        public int read(byte[] b, int off, int len) throws Exception { return raf.read(b, off, len); }
        public void write(byte[] b, int off, int len) throws Exception { raf.write(b, off, len); }
        public void close() { try { raf.close(); } catch (Exception ignored) {} }
    }

    /** v3.5-phone: the same ChunkIO over an SMBJ handle. The
     *  position is tracked here (SMBJ takes the offset per call),
     *  so several handles on one file never share a cursor. */
    private static final class SmbjChunkIO implements ChunkIO {
        private final SmbjCopy.SmbjFile f;
        private long pos;
        SmbjChunkIO(SmbjCopy.SmbjFile f) { this.f = f; }
        public void seek(long pos) { this.pos = pos; }
        public int read(byte[] b, int off, int len) throws Exception {
            int r = f.read(b, off, len, pos);
            if (r > 0) pos += r;
            return r;
        }
        public void write(byte[] b, int off, int len) throws Exception {
            f.write(b, off, len, pos);
            pos += len;
        }
        public void close() { try { f.close(); } catch (Exception ignored) {} }
    }

    /** Open one SMB side through an already-connected SmbjCopy
     *  (one per worker). forWrite=false opens for reading;
     *  forWrite=true opens for writing WITHOUT truncating — the
     *  parallel engine truncates the destination once up front,
     *  and a re-truncate here would wipe another worker's chunks
     *  (see SmbjCopy.openWrite). Throws on any failure. */
    private static ChunkIO openSmbjChunkIO(String uri, SmbjCopy smbj,
                                           boolean forWrite) throws Exception {
        String[] parts = SmbjCopy.split(
                SmbClient.stripCredentials(SmbClient.decodeSmbPath(uri)));
        if (forWrite) {
            return new SmbjChunkIO(smbj.openWrite(parts[2], false));
        }
        return new SmbjChunkIO(smbj.openRead(parts[2]));
    }

    /** Connects one SmbjCopy for a URI's share, using the resolved
     *  login (never guest). Throws on any failure — the caller
     *  falls back to the jcifs engine. */
    private static SmbjCopy connectSmbjFor(String uri, Creds creds) throws Exception {
        String[] parts = SmbjCopy.split(
                SmbClient.stripCredentials(SmbClient.decodeSmbPath(uri)));
        return SmbjCopy.connect(parts[0], parts[1], creds.user, creds.pass);
    }

    /** Best-effort close of per-worker SMBJ connections. Never
     *  throws; null entries are skipped. */
    private static void closeSmbjCopies(SmbjCopy[] copies) {
        if (copies == null) return;
        for (int i = 0; i < copies.length; i++) {
            if (copies[i] != null) {
                try { copies[i].close(); } catch (Exception ignored) {}
                copies[i] = null;
            }
        }
    }

    /** Open one random-access side. forWrite = destination side.
     *  SMB opens use the resolved login (never guest). Throws on
     *  any failure — the caller falls back to sequential.
     *
     *  v2.5.7: workerCtx is a per-worker CIFSContext from
     *  SmbClient instance's newWorkerContext() (one TCP connection + credit
     *  pool per worker — the speed fix); null means the shared
     *  context (the per-worker fallback when a worker context
     *  could not be built).
     *
     *  Note on SmbRandomAccessFile "rw": its open flags include
     *  O_APPEND, but every read/write it issues carries an EXPLICIT
     *  offset (Smb2WriteRequest.setOffset(fp)), and in SMB2 an
     *  explicit offset always wins over append (append only applies
     *  to offset 0xFFFFFFFFFFFFFFFF, which JCIFS never sends). So
     *  offset writes land exactly where seek() put them — that is
     *  what this class is for. */
    private static ChunkIO openChunkIO(String uri, boolean isSmb, Creds creds,
                                       SmbClient smb, boolean forWrite,
                                       jcifs.CIFSContext workerCtx) throws Exception {
        if (isSmb) {
            jcifs.smb.SmbFile f = smb.openFileInContext(uri, creds.user, creds.pass, workerCtx);
            return new SmbChunkIO(new jcifs.smb.SmbRandomAccessFile(f, forWrite ? "rw" : "r"));
        }
        return new LocalChunkIO(new java.io.RandomAccessFile(new File(uri), forWrite ? "rw" : "r"));
    }

    private static void closeChunkIOs(ChunkIO[] ios) {
        if (ios == null) return;
        for (int i = 0; i < ios.length; i++) {
            if (ios[i] != null) ios[i].close();
        }
    }

    /** Throttled progress report shared by both engines: at most
     *  one UI post per ~300 ms (plus the final 100%). The old
     *  percent-change throttle froze the speed/ETA line for whole
     *  percent steps of a multi-GB file — minutes at a time — then
     *  jumped; a time throttle keeps it smooth and honest. */
    private static void reportProgress(final Activity activity, final CopySheet progress,
            java.util.concurrent.atomic.AtomicLong sharedCopied, long totalBytes,
            java.util.concurrent.atomic.AtomicLong lastReportAt) {
        if (progress == null || totalBytes <= 0) return;
        final long done = sharedCopied.get();
        long now = android.os.SystemClock.elapsedRealtime();
        long last = lastReportAt.get();
        if (done < totalBytes && now - last < 300) return;
        if (!lastReportAt.compareAndSet(last, now) && done < totalBytes) return;
        // v3.4.1-phone: the same update also refreshes the
        // foreground-service notification, so the copy keeps
        // showing progress while the app is in the background.
        // The service call is cheap (one intent; TransferService
        // itself throttles to % changes) and safe if the
        // activity is gone — it
        // uses the application context.
        try {
            if (activity != null) {
                TransferService.updateProgress(activity.getApplicationContext(),
                        sharedCopied.get(), totalBytes);
            }
        } catch (Exception ignored) {}
        runOnUi(activity, new Runnable() {
            @Override public void run() {
                try { progress.setBytes(done, totalBytes); } catch (Exception ignored) {}
            }
        });
    }

    /** Transfer one file's bytes — parallel when it pays,
     *  sequential otherwise. Returns null on success OR on cancel
     *  (callers check cancelled themselves, exactly as before);
     *  the real reason on failure. Progress is reported through
     *  sharedCopied/totalBytes into the given dialog. Never shows
     *  UI itself. */
    private static String transferFile(Activity activity, MediaItem src, Creds srcCreds,
            String destFileUri, boolean destIsSmb, Creds destCreds, SmbClient smb,
            java.util.concurrent.atomic.AtomicBoolean cancelled,
            java.util.concurrent.atomic.AtomicLong sharedCopied, long totalBytes,
            CopySheet progress, long size) {
        // v3.4.1-phone: tell the foreground service which file is
        // moving, so its notification names it (single copies and
        // every file of a batch funnel through here).
        TransferService.setCurrentFile(src != null ? src.name : null);
        String r = transferBytes(activity, src, srcCreds, destFileUri, destIsSmb, destCreds,
                smb, cancelled, sharedCopied, totalBytes, progress, size);
        // v3.4: tell Android's media catalogue about a video that
        // landed on this device, so All Videos (which reads that
        // catalogue) shows it straight away.
        if (r == null && !destIsSmb && !cancelled.get()) {
            VideoIndex.registerNewFile(activity, destFileUri);
        }
        return r;
    }

    private static String transferBytes(Activity activity, MediaItem src, Creds srcCreds,
            String destFileUri, boolean destIsSmb, Creds destCreds, SmbClient smb,
            java.util.concurrent.atomic.AtomicBoolean cancelled,
            java.util.concurrent.atomic.AtomicLong sharedCopied, long totalBytes,
            CopySheet progress, long size) {
        if (size >= PARALLEL_MIN_SIZE && (src.isSmb || destIsSmb)) {
            String r = tryParallelTransfer(activity, src, srcCreds, destFileUri, destIsSmb,
                    destCreds, smb, cancelled, sharedCopied, totalBytes, progress, size);
            if (r == null) return null;
            if (!PARALLEL_FALLBACK.equals(r)) return r;
            // Setup failed before any byte was written — fall
            // through to the sequential copy, which fails honestly
            // if the problem is real.
        }
        return sequentialTransfer(activity, src, srcCreds, destFileUri, destIsSmb,
                destCreds, smb, cancelled, sharedCopied, totalBytes, progress);
    }

    /** The original sequential copy (one request at a time), kept
     *  for small files, local-only copies, and as the fallback when
     *  the parallel setup fails. Unchanged behaviour from v2.5. */
    private static String sequentialTransfer(Activity activity, MediaItem src, Creds srcCreds,
            String destFileUri, boolean destIsSmb, Creds destCreds, SmbClient smb,
            java.util.concurrent.atomic.AtomicBoolean cancelled,
            java.util.concurrent.atomic.AtomicLong sharedCopied, long totalBytes,
            CopySheet progress) {
        InputStream in = null;
        OutputStream out = null;
        // v3.5-phone: SMBJ connections for the sequential path
        // (closed in the finally below, after the streams).
        SmbjCopy srcSmbj = null;
        SmbjCopy dstSmbj = null;
        java.util.concurrent.atomic.AtomicLong lastReportAt =
                new java.util.concurrent.atomic.AtomicLong(0);
        try {
            // v3.5-phone: try the SMBJ engine first — one
            // connection per SMB side, streams over it. Any
            // failure falls back to the jcifs streams below
            // (the copy still goes, only slower).
            try {
                if (src.isSmb) srcSmbj = connectSmbjFor(src.uri, srcCreds);
                if (destIsSmb) dstSmbj = connectSmbjFor(destFileUri, destCreds);
                if (srcSmbj != null || dstSmbj != null) {
                    SmbjCopy probe = srcSmbj != null ? srcSmbj : dstSmbj;
                    Log.i("NexPlayer", "copy engine=smbj (sequential)"
                            + " dialect=" + probe.dialect()
                            + " maxWrite=" + probe.maxWriteSize());
                }
            } catch (Exception e) {
                Log.w("NexPlayer", "smbj unavailable, falling back to jcifs: " + e);
                closeSmbjCopies(new SmbjCopy[]{srcSmbj});
                closeSmbjCopies(new SmbjCopy[]{dstSmbj});
                srcSmbj = null;
                dstSmbj = null;
            }
            if (src.isSmb) {
                in = srcSmbj != null
                        ? srcSmbj.openInputStream(
                                SmbjCopy.split(SmbClient.stripCredentials(
                                        SmbClient.decodeSmbPath(src.uri)))[2])
                        : smb.openFile(src.uri, srcCreds.user, srcCreds.pass).getInputStream();
            } else {
                in = new FileInputStream(new File(src.uri));
            }
            if (destIsSmb) {
                out = dstSmbj != null
                        ? dstSmbj.openOutputStream(
                                SmbjCopy.split(SmbClient.stripCredentials(
                                        SmbClient.decodeSmbPath(destFileUri)))[2])
                        : smb.openFile(destFileUri, destCreds.user, destCreds.pass).getOutputStream();
            } else {
                out = new FileOutputStream(new File(destFileUri));
            }
            byte[] buf = new byte[COPY_BUFFER_SIZE];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (isCancelled(cancelled)) return null;
                out.write(buf, 0, n);
                sharedCopied.addAndGet(n);
                reportProgress(activity, progress, sharedCopied, totalBytes, lastReportAt);
            }
            out.flush();
            return null;
        } catch (Exception e) {
            return classifyError(e, false);
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
            try { if (out != null) out.close(); } catch (Exception ignored) {}
            closeSmbjCopies(new SmbjCopy[]{srcSmbj});
            closeSmbjCopies(new SmbjCopy[]{dstSmbj});
        }
    }

    /** The parallel engine. Returns null on success OR on cancel,
     *  PARALLEL_FALLBACK when setup failed before any byte was
     *  written, or the real reason on failure. */
    private static String tryParallelTransfer(final Activity activity, final MediaItem src,
            final Creds srcCreds, final String destFileUri, final boolean destIsSmb,
            final Creds destCreds, final SmbClient smb,
            final java.util.concurrent.atomic.AtomicBoolean cancelled,
            final java.util.concurrent.atomic.AtomicLong sharedCopied, final long totalBytes,
            final CopySheet progress, final long size) {
        // The source must still exist RIGHT NOW: SmbRandomAccessFile
        // opens "r" with O_CREAT, which would create an empty file
        // at the source path if it had just been deleted. A missing
        // source falls back to the sequential copy, which fails
        // honestly with "file not found".
        try {
            boolean srcExists = src.isSmb
                    ? smb.openFile(src.uri, srcCreds.user, srcCreds.pass).exists()
                    : new File(src.uri).exists();
            if (!srcExists) return PARALLEL_FALLBACK;
        } catch (Exception e) {
            return PARALLEL_FALLBACK;
        }
        // Create/truncate the destination first, with the same call
        // the sequential copy uses (SmbFileOutputStream opens
        // O_CREAT|O_TRUNC; FileOutputStream truncates) — so
        // overwrite semantics are identical, including dropping a
        // longer stale tail. If this fails, fall back: the
        // sequential copy reports the real reason.
        try {
            if (destIsSmb) {
                smb.openFile(destFileUri, destCreds.user, destCreds.pass).getOutputStream().close();
            } else {
                new java.io.FileOutputStream(new File(destFileUri)).close();
            }
        } catch (Exception e) {
            return PARALLEL_FALLBACK;
        }
        // v3.5.1-phone — probe the SMBJ engine FIRST (one
        // connection per SMB side), because the worker count and
        // chunk size now depend on the engine AND the direction:
        // an SMBJ upload runs 4 workers x 2 MB (see the
        // PARALLEL_UPLOAD_*_SMBJ constants); everything else runs
        // 16 x 512 KB. The probe connections are closed again —
        // the per-worker ones are built below once workers is
        // known. If ANY probe fails, the whole transfer runs on
        // the jcifs engine exactly as before.
        boolean useSmbj = src.isSmb || destIsSmb;
        if (useSmbj) {
            SmbjCopy srcProbe = null;
            SmbjCopy dstProbe = null;
            try {
                if (src.isSmb) srcProbe = connectSmbjFor(src.uri, srcCreds);
                if (destIsSmb) dstProbe = connectSmbjFor(destFileUri, destCreds);
                SmbjCopy probe = srcProbe != null ? srcProbe : dstProbe;
                Log.i("NexPlayer", "copy engine=smbj"
                        + " dialect=" + probe.dialect()
                        + " maxWrite=" + probe.maxWriteSize());
            } catch (Exception e) {
                Log.w("NexPlayer", "smbj unavailable, falling back to jcifs: " + e);
                useSmbj = false;
            } finally {
                closeSmbjCopies(new SmbjCopy[]{srcProbe});
                closeSmbjCopies(new SmbjCopy[]{dstProbe});
            }
        }
        final boolean uploadSmbj = useSmbj && destIsSmb;
        final int chunkSize = uploadSmbj
                ? PARALLEL_UPLOAD_CHUNK_SIZE_SMBJ : PARALLEL_CHUNK_SIZE;
        final int totalChunks = (int) ((size + chunkSize - 1) / chunkSize);
        final int workers = Math.min(uploadSmbj
                ? PARALLEL_UPLOAD_WORKERS_SMBJ : PARALLEL_WORKERS, totalChunks);
        final ChunkIO[] srcIOs = new ChunkIO[workers];
        final ChunkIO[] dstIOs = new ChunkIO[workers];
        // v3.5-phone — SMBJ connections, one per worker per SMB
        // side (the same per-worker model as the JCIFS contexts
        // below). A per-worker connect failure after the probe
        // passed falls the whole transfer back to sequential
        // (the existing catch below) rather than mixing engines
        // mid-copy. All SMBJ connections are closed in the
        // finally below — they hold open TCP connections and
        // sessions, and must never leak one per large file.
        final SmbjCopy[] srcSmbj = new SmbjCopy[workers];
        final SmbjCopy[] dstSmbj = new SmbjCopy[workers];
        // v2.5.7 — one JCIFS context per worker (the speed fix):
        // every worker on the shared context funnels through ONE
        // TCP connection and ONE SMB2 credit pool (the pool hands
        // every caller on one context the same transport), so 8
        // workers could never put more than the server's granted
        // credits in flight — ~1 credit x 64 KB / RTT = ~10 MB/s
        // sustained, exactly what Neel measured. A context per
        // worker is a connection + credit pool per worker, so the 8
        // workers genuinely run in parallel. A worker whose context
        // fails to build falls back to the shared context (that
        // worker is slow, the copy still goes); only a failed
        // ChunkIO open falls the whole transfer back to sequential,
        // exactly as before. All worker contexts are closed in the
        // finally below — they hold open TCP connections and
        // sessions, and must never leak one per large file.
        // v3.5: skipped entirely when SMBJ is in use — the SMBJ
        // connections above are the per-worker connections then.
        final jcifs.CIFSContext[] workerCtxs = new jcifs.CIFSContext[workers];
        try {
            if (useSmbj) {
                for (int i = 0; i < workers; i++) {
                    if (src.isSmb) srcSmbj[i] = connectSmbjFor(src.uri, srcCreds);
                    if (destIsSmb) dstSmbj[i] = connectSmbjFor(destFileUri, destCreds);
                }
            }
            for (int i = 0; i < workers; i++) {
                if ((src.isSmb || destIsSmb) && !useSmbj) {
                    try { workerCtxs[i] = smb.newWorkerContext(); } catch (Exception ignored) {}
                }
                srcIOs[i] = (useSmbj && src.isSmb)
                        ? openSmbjChunkIO(src.uri, srcSmbj[i], false)
                        : openChunkIO(src.uri, src.isSmb, srcCreds, smb, false, workerCtxs[i]);
                dstIOs[i] = (useSmbj && destIsSmb)
                        ? openSmbjChunkIO(destFileUri, dstSmbj[i], true)
                        : openChunkIO(destFileUri, destIsSmb, destCreds, smb, true, workerCtxs[i]);
            }
        } catch (Exception e) {
            closeChunkIOs(srcIOs);
            closeChunkIOs(dstIOs);
            closeWorkerContexts(workerCtxs);
            closeSmbjCopies(srcSmbj);
            closeSmbjCopies(dstSmbj);
            return PARALLEL_FALLBACK;
        }
        final java.util.concurrent.atomic.AtomicInteger nextChunk =
                new java.util.concurrent.atomic.AtomicInteger(0);
        final java.util.concurrent.atomic.AtomicReference<String> failure =
                new java.util.concurrent.atomic.AtomicReference<String>(null);
        final java.util.concurrent.atomic.AtomicLong lastReportAt =
                new java.util.concurrent.atomic.AtomicLong(0);
        java.util.concurrent.ExecutorService pool =
                java.util.concurrent.Executors.newFixedThreadPool(workers,
                        new java.util.concurrent.ThreadFactory() {
                    private final java.util.concurrent.atomic.AtomicInteger n =
                            new java.util.concurrent.atomic.AtomicInteger(0);
                    @Override public Thread newThread(Runnable r) {
                        Thread t = new Thread(r, "nex-copy-" + n.getAndIncrement());
                        t.setDaemon(true);
                        return t;
                    }
                });
        for (int i = 0; i < workers; i++) {
            final ChunkIO srcIO = srcIOs[i];
            final ChunkIO dstIO = dstIOs[i];
            pool.execute(new Runnable() {
                @Override public void run() {
                    byte[] buf = new byte[chunkSize];
                    while (true) {
                        if (isCancelled(cancelled) || failure.get() != null) return;
                        int c = nextChunk.getAndIncrement();
                        if (c >= totalChunks) return;
                        long start = (long) c * chunkSize;
                        long len = Math.min(chunkSize, size - start);
                        try {
                            srcIO.seek(start);
                            long got = 0;
                            while (got < len) {
                                if (isCancelled(cancelled) || failure.get() != null) return;
                                int r = srcIO.read(buf, (int) got, (int) (len - got));
                                if (r <= 0) {
                                    throw new java.io.IOException(
                                            "Unexpected end of file while reading");
                                }
                                got += r;
                            }
                            dstIO.seek(start);
                            dstIO.write(buf, 0, (int) len);
                            sharedCopied.addAndGet(len);
                            reportProgress(activity, progress, sharedCopied,
                                    totalBytes, lastReportAt);
                        } catch (Exception e) {
                            failure.compareAndSet(null, classifyError(e, false));
                            return;
                        }
                    }
                }
            });
        }
        pool.shutdown();
        try {
            // No timeout: workers always exit (the chunk loop ends,
            // or cancel/failure stops them). A stuck SMB request is
            // bounded by jcifs' own 3 s timeouts, so a wait here
            // cannot hang forever.
            pool.awaitTermination(Long.MAX_VALUE, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            cancelled.set(true);
            pool.shutdownNow();
        } finally {
            closeChunkIOs(srcIOs);
            closeChunkIOs(dstIOs);
            closeWorkerContexts(workerCtxs);
            closeSmbjCopies(srcSmbj);
            closeSmbjCopies(dstSmbj);
        }
        if (isCancelled(cancelled)) return null;
        return failure.get();
    }

    /** v2.5.7: release the per-worker contexts from
     *  tryParallelTransfer (closes each one's transport pool —
     *  its TCP connection and session). Best effort, never throws.
     *  Null entries (a worker that fell back to the shared
     *  context) are skipped — the shared context is never closed
     *  here, it belongs to the SmbClient. */
    private static void closeWorkerContexts(jcifs.CIFSContext[] ctxs) {
        if (ctxs == null) return;
        for (int i = 0; i < ctxs.length; i++) {
            if (ctxs[i] != null) {
                SmbClient.closeWorkerContext(ctxs[i]);
                ctxs[i] = null;
            }
        }
    }

    /** Best-effort removal of a partial destination file after a
     *  cancel or a failure. Never reports — the copy result is
     *  what matters, not the cleanup. */
    private static void deletePartial(final Activity activity, final SmbClient smb,
                                      final String destFileUri, final boolean destIsSmb,
                                      final Creds destCreds) {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    if (destIsSmb) {
                        smb.openFile(destFileUri, destCreds.user, destCreds.pass).delete();
                    } else {
                        new File(destFileUri).delete();
                    }
                } catch (Exception ignored) {}
            }
        }).start();
    }

    /** First free "name (n).ext" in the destination folder — the
     *  "Keep both" name. Runs on a background thread (it does I/O).
     *  Falls back to "name (1).ext" when the check itself fails. */
    private static String firstFreeName(Activity activity, SmbClient smb,
                                        String destFolderUri, boolean destIsSmb,
                                        Creds destCreds, String name) {
        // v3.4: the extension is looked for in the LAST path segment
        // only — a rel path like "Season.1/ep" has no extension.
        int dot = name.lastIndexOf('.');
        if (dot <= name.lastIndexOf('/') + 1) dot = -1;
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int n = 1; n < 1000; n++) {
            String candidate = base + " (" + n + ")" + ext;
            try {
                boolean exists;
                if (destIsSmb) {
                    exists = smb.openFile(joinName(destFolderUri, candidate),
                            destCreds.user, destCreds.pass).exists();
                } else {
                    exists = new File(joinName(destFolderUri, candidate)).exists();
                }
                if (!exists) return candidate;
            } catch (Exception e) {
                return base + " (1)" + ext;
            }
        }
        return base + " (1)" + ext;
    }

    /** v3.4: true when a local path resolves (symlinks and ".."
     *  included) to somewhere inside the given folder. */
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
    private static Creds resolveCreds(Activity activity, String uri,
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

    private static String joinName(String folderUri, String name) {
        return ensureTrailingSlash(folderUri) + name;
    }

    private static String ensureTrailingSlash(String u) {
        return u.endsWith("/") ? u : u + "/";
    }

    /** Same-file guard: local = canonical paths equal; SMB =
     *  stripped URIs equal (case-insensitive — servers differ on
     *  case, and copying a file onto itself must never truncate
     *  it to zero bytes). */
    private static boolean sameFile(MediaItem src, String destFileUri) {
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
    private static boolean isInsideFolder(MediaItem item, String folderUri) {
        if (item == null || item.uri == null || folderUri == null || folderUri.isEmpty()) {
            return false;
        }
        if (item.uri.equals(folderUri)) return false;
        try {
            if (item.isSmb) {
                String folder = folderUri.endsWith("/") ? folderUri : folderUri + "/";
                return item.uri.startsWith(folder);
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
    private static String classifyError(Exception e, boolean isSource) {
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
    private static final class CopyPolicy {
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
    private static final class Prepared {
        final MediaItem item;
        long size;
        java.util.List<FolderTree.Entry> tree;
        String failure;
        Prepared(MediaItem item) { this.item = item; }
    }

    /** v2.5-phone: one file-copy outcome inside a batch. */
    private static final int FILE_OK = 0;
    private static final int FILE_SKIPPED = 1;
    private static final int FILE_FAILED = 2;

    /** v2.5-phone: one folder-copy outcome inside a batch. */
    private static final int BATCH_COPIED = 0;
    private static final int BATCH_SKIPPED = 1;
    private static final int BATCH_FAILED = 2;

    /** v2.5-phone: one conflict answer from the user (file). */
    private static final class ConflictAnswer {
        int choice; // 0 overwrite, 1 keep both, 2 cancel/skip
        boolean applyAll;
    }

    /** v2.5-phone: one folder-conflict answer from the user. */
    private enum FolderAnswer { MERGE, KEEP_BOTH, CANCEL }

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
                runOnUi(activity, new Runnable() {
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
                runOnUi(activity, new Runnable() {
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
                runBatchCopy(activity, items, srcFolderUri, srcCreds,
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
    private static void runBatchCopy(final Activity activity,
                                     final java.util.List<MediaItem> items,
                                     final String srcFolderUri, final Creds srcCreds,
                                     final String destFolderUri, final boolean destIsSmb,
                                     final Creds destCreds, final String destTitle,
                                     final SmbClient smb, final CopyPolicy policy,
                                     final java.util.concurrent.atomic.AtomicBoolean cancelled,
                                     final CopySheet progress, final boolean isMove,
                                     final BatchListener listener) {
        TransferService.begin(activity.getApplicationContext());
        final java.util.List<Prepared> prepared = new java.util.ArrayList<>();
        long totalBytes = 0;
        for (MediaItem item : items) {
            Prepared p = new Prepared(item);
            if (!isInsideFolder(item, srcFolderUri)) {
                p.failure = "That file is not in this folder.";
                prepared.add(p);
                continue;
            }
            if (item.isDirectory) {
                if (isSelfCopyFolder(item, destFolderUri)) {
                    p.failure = "Cannot copy “" + item.name + "” into itself.";
                    prepared.add(p);
                    continue;
                }
                try {
                    if (item.isSmb) {
                        if (srcCreds == null) {
                            p.failure = "Sign-in rejected — NexPlayer could not copy this folder.";
                        } else {
                            p.tree = FolderTree.walkSmb(smb, item.uri, srcCreds.user, srcCreds.pass);
                        }
                    } else {
                        p.tree = FolderTree.walkLocal(new File(item.uri));
                    }
                    if (p.tree != null) {
                        p.size = FolderTree.totalBytes(p.tree);
                        totalBytes += p.size;
                    }
                } catch (Exception e) {
                    p.failure = classifyError(e, true);
                }
            } else {
                if (item.isSmb && srcCreds == null) {
                    p.failure = "Sign-in rejected — NexPlayer could not copy this file.";
                } else {
                    try {
                        if (item.isSmb) {
                            p.size = smb.openFile(item.uri, srcCreds.user, srcCreds.pass).length();
                        } else {
                            p.size = new File(item.uri).length();
                        }
                        totalBytes += p.size;
                    } catch (Exception e) {
                        p.failure = classifyError(e, true);
                    }
                }
            }
            prepared.add(p);
        }
        // Free space for the whole batch — refuse before a single
        // byte moves when it cannot fit. A failed check (some
        // servers do not report it) is skipped, never fatal.
        if (totalBytes > 0) {
            try {
                long free = -1;
                if (destIsSmb) {
                    SmbFile df = smb.openFile(ensureTrailingSlash(destFolderUri),
                            destCreds.user, destCreds.pass);
                    try { free = df.getDiskFreeSpace(); } catch (Exception ignored) {}
                } else {
                    free = new File(destFolderUri).getUsableSpace();
                }
                if (free >= 0 && free < totalBytes) {
                    String need = "Not enough space on the destination — these files need "
                            + MediaItem.formatSize(totalBytes) + ".";
                    for (Prepared p : prepared) {
                        if (p.failure == null) p.failure = need;
                    }
                }
            } catch (Exception ignored) { /* check skipped */ }
        }
        for (Prepared p : prepared) {
            if (p.failure != null) continue;
            if (p.item.isDirectory) {
                if (p.tree != null) for (FolderTree.Entry en : p.tree) if (!en.isDir) policy.filesTotal++;
            } else {
                policy.filesTotal++;
            }
        }
        final long fTotal = totalBytes;
        runOnUi(activity, new Runnable() {
            @Override public void run() {
                try { progress.setIndeterminate(fTotal <= 0); } catch (Exception ignored) {}
            }
        });
        int copiedItems = 0;
        final java.util.List<String> failures = new java.util.ArrayList<>();
        final java.util.List<String> skipped = new java.util.ArrayList<>();
        final java.util.List<DestinationMapping> destinations = new java.util.ArrayList<>();
        final long[] copiedBytes = new long[] { 0 };
        for (Prepared p : prepared) {
            if (isCancelled(cancelled)) break;
            if (p.failure != null) {
                failures.add(p.item.name + " — " + p.failure);
                continue;
            }
            if (p.item.isDirectory) {
                int r = copyFolderBatch(activity, p, srcCreds, destFolderUri, destIsSmb,
                        destCreds, smb, policy, cancelled, progress,
                        fTotal, copiedBytes, failures, skipped, destinations);
                if (r == BATCH_COPIED) copiedItems++;
            } else {
                java.util.List<String> created = new java.util.ArrayList<>();
                int r = copyFileBatch(activity, p.item, p.item.uri, srcCreds, destFolderUri,
                        destFolderUri, destIsSmb,
                        destCreds, smb, policy, cancelled, progress, fTotal, copiedBytes,
                        created, failures, skipped, destinations, p.size);
                if (r == FILE_OK) copiedItems++;
            }
        }
        final int fCopied = copiedItems;
        final boolean wasCancelled = isCancelled(cancelled);
        final java.util.List<String> srcUris = new java.util.ArrayList<>();
        for (MediaItem it : items) srcUris.add(it.uri);
        runOnUi(activity, new Runnable() {
            @Override public void run() {
                try { progress.dismiss(); } catch (Exception ignored) {}
                TransferService.end(activity.getApplicationContext());
                if (activity.isFinishing() || activity.isDestroyed()) {
                    // R10: the screen is gone but the transfer is
                    // not abandoned. A finished move still deletes
                    // its originals and migrates remembered state
                    // (application context, background thread) and
                    // posts a result notification; anything less
                    // keeps the originals and says so. No silent
                    // duplicates, no originals deleted blind.
                    if (isMove && !wasCancelled) {
                        finalizeMoveWithoutActivity(activity, items, srcCreds, smb,
                                fCopied, failures, skipped, destinations, destTitle);
                    } else {
                        TransferService.unregisterInFlight(srcUris);
                        if (isMove) {
                            TransferService.notifyResult(activity.getApplicationContext(),
                                    activity.getString(R.string.move_kept_title),
                                    activity.getString(R.string.copy_cancelled));
                        }
                    }
                    return;
                }
                // A move handed to the listener stays registered
                // until its delete + migration step finishes there;
                // every other outcome ends here.
                if (!isMove || wasCancelled) TransferService.unregisterInFlight(srcUris);
                if (wasCancelled) listener.onCancelled();
                else listener.onFinished(fCopied, failures, skipped, destinations);
            }
        });
    }

    /** v2.5-phone: copy ONE file inside a batch. Returns FILE_OK /
     *  FILE_SKIPPED / FILE_FAILED; the reason goes in failures (or
     *  the name in skipped) — the caller never has to guess. The
     *  shared CopyPolicy carries an "apply to all" answer across
     *  the whole batch. Progress is reported through the shared
     *  dialog (overall bytes). The created list gets the destination
     *  file when it lands (so a later cancel of the enclosing folder
     *  copy can remove it). A cancelled or failed copy never leaves
     *  a partial file behind. */
    private static int copyFileBatch(final Activity activity, final MediaItem src,
                                     final String sourceKeyUri,
                                     final Creds srcCreds, final String destFolderUri,
                                     final String destKeyFolderUri,
                                     final boolean destIsSmb, final Creds destCreds,
                                     final SmbClient smb, final CopyPolicy policy,
                                     final java.util.concurrent.atomic.AtomicBoolean cancelled,
                                     final CopySheet progress, final long totalBytes,
                                     final long[] copiedBytes,
                                     final java.util.List<String> created,
                                     final java.util.List<String> failures,
                                     final java.util.List<String> skipped,
                                     final java.util.List<DestinationMapping> destinations,
                                     final long size) {
        // v3.4: top-level files arrive as a plain name, files inside a
        // copied folder as their rel path ("a/b.mkv") — every segment
        // must be a safe name (no "..", no separators).
        policy.filesDone++;
        String leaf = src.name.substring(src.name.lastIndexOf('/') + 1);
        setProgressMessage(activity, progress, activity.getString(R.string.copy_sheet_now, leaf,
                policy.filesDone, Math.max(policy.filesDone, policy.filesTotal)));
        if (!FolderTree.isSafeRel(src.name)) {
            failures.add(src.name + " — this name could write outside the destination folder, so it was not copied.");
            return FILE_FAILED;
        }
        String destFileUri = joinName(destFolderUri, src.name);
        // Same-file guard: copying a file onto itself must never
        // truncate it to zero bytes.
        if (sameFile(src, destFileUri)) {
            failures.add(src.name + " — source and destination are the same file.");
            return FILE_FAILED;
        }
        if (src.isSmb && srcCreds == null) {
            failures.add(src.name + " — sign-in rejected.");
            return FILE_FAILED;
        }
        if (destIsSmb && destCreds == null) {
            failures.add(src.name + " — sign-in rejected.");
            return FILE_FAILED;
        }
        // Conflict at the destination?
        boolean exists = false;
        try {
            if (destIsSmb) {
                exists = smb.openFile(destFileUri, destCreds.user, destCreds.pass).exists();
            } else {
                exists = new File(destFileUri).exists();
            }
        } catch (Exception e) {
            failures.add(src.name + " — " + classifyError(e, false));
            return FILE_FAILED;
        }
        String finalDestUri = destFileUri;
        String actualRel = src.name;
        if (exists) {
            int how = policy.fileConflict;
            String keepBoth = null;
            if (how == CopyPolicy.SKIP) {
                // "Apply to all + Skip" really applies: no re-ask.
                skipped.add(src.name);
                return FILE_SKIPPED;
            }
            if (how == CopyPolicy.ASK) {
                keepBoth = firstFreeName(activity, smb, destFolderUri, destIsSmb, destCreds, src.name);
                ConflictAnswer ans = askFileConflictBatch(activity, progress, leaf, destFolderUri,
                        keepBoth, Math.max(0, policy.filesTotal - policy.filesDone));
                if (ans.applyAll) {
                    policy.fileConflict = ans.choice == 0 ? CopyPolicy.OVERWRITE
                            : ans.choice == 1 ? CopyPolicy.KEEP_BOTH : CopyPolicy.SKIP;
                }
                if (ans.choice == 2) {
                    skipped.add(src.name);
                    return FILE_SKIPPED;
                }
                how = ans.choice == 0 ? CopyPolicy.OVERWRITE : CopyPolicy.KEEP_BOTH;
            }
            if (how == CopyPolicy.KEEP_BOTH) {
                if (keepBoth == null) {
                    keepBoth = firstFreeName(activity, smb, destFolderUri, destIsSmb, destCreds, src.name);
                }
                actualRel = keepBoth;
                finalDestUri = joinName(destFolderUri, keepBoth);
            }
            // OVERWRITE: finalDestUri stays the existing file, and
            // actualRel stays the asked-for name — which IS the
            // actual destination in that case.
        }
        // v3.4: last line of defence — a local destination must still
        // resolve inside the folder it was meant for.
        if (!destIsSmb && !isInsideLocal(destFolderUri, finalDestUri)) {
            failures.add(src.name + " — this name could write outside the destination folder, so it was not copied.");
            return FILE_FAILED;
        }
        // The destination file is busy while it is being written:
        // renaming/deleting the partial from another screen must
        // not corrupt the transfer or the move completion.
        String destKeyUri = FileOps.childRelUri(destKeyFolderUri, actualRel, destIsSmb, false);
        TransferService.registerInFlight(destKeyUri);
        String failure;
        try {
            failure = streamCopy(activity, src, srcCreds, finalDestUri, destIsSmb,
                    destCreds, smb, cancelled, progress, totalBytes, copiedBytes, size);
        } finally {
            TransferService.unregisterInFlight(destKeyUri);
        }
        if (isCancelled(cancelled)) {
            deletePartial(activity, smb, finalDestUri, destIsSmb, destCreds);
            return FILE_FAILED;
        }
        if (failure != null) {
            failures.add(src.name + " — " + failure);
            deletePartial(activity, smb, finalDestUri, destIsSmb, destCreds);
            return FILE_FAILED;
        }
        created.add(finalDestUri);
        // Report where it ACTUALLY landed, in key form — a move
        // migrates remembered state to this, not to destFileUri.
        destinations.add(new DestinationMapping(sourceKeyUri, destKeyUri, false, false));
        return FILE_OK;
    }

    /** v2.5-phone: copy ONE folder inside a batch. Returns
     *  BATCH_COPIED / BATCH_SKIPPED / BATCH_FAILED. The top-level
     *  conflict (a folder with the same name already at the
     *  destination) asks Merge / Keep both / Cancel; inside, files
     *  follow the shared CopyPolicy. Everything this folder creates
     *  is tracked, so a cancel removes the partial destination
     *  folder instead of leaving half a copy behind. A failure on
     *  one file inside is recorded and the rest still go. */
    private static int copyFolderBatch(final Activity activity, final Prepared p,
                                       final Creds srcCreds, final String destFolderUri,
                                       final boolean destIsSmb, final Creds destCreds,
                                       final SmbClient smb, final CopyPolicy policy,
                                       final java.util.concurrent.atomic.AtomicBoolean cancelled,
                                       final CopySheet progress, final long totalBytes,
                                       final long[] copiedBytes,
                                       final java.util.List<String> failures,
                                       final java.util.List<String> skipped,
                                       final java.util.List<DestinationMapping> destinations) {
        MediaItem src = p.item;
        if (src.isSmb && srcCreds == null) {
            failures.add(src.name + " — sign-in rejected.");
            return BATCH_FAILED;
        }
        if (destIsSmb && destCreds == null) {
            failures.add(src.name + " — sign-in rejected.");
            return BATCH_FAILED;
        }
        if (!FolderTree.isSafeName(src.name)) {
            failures.add(src.name + " — this name could write outside the destination folder, so it was not copied.");
            return BATCH_FAILED;
        }
        String destTop = joinName(destFolderUri, src.name);
        // Copying a folder onto itself (into its own parent, where it
        // already exists) is a self-copy — refuse it outright, before
        // the conflict dialog can offer to merge it into itself.
        if (sameFolder(src, destTop)) {
            failures.add(src.name + " — that folder is already here.");
            return BATCH_FAILED;
        }
        // Top-level conflict: a folder with this name is already there.
        boolean topExists = false;
        try {
            if (destIsSmb) {
                topExists = smb.openFile(destTop, destCreds.user, destCreds.pass).exists();
            } else {
                topExists = new File(destTop).exists();
            }
        } catch (Exception e) {
            failures.add(src.name + " — " + classifyError(e, false));
            return BATCH_FAILED;
        }
        String finalTop = destTop;
        String actualTopName = src.name;
        boolean merging = false;
        if (topExists) {
            String keepBoth = firstFreeFolderName(activity, smb, destFolderUri, destIsSmb,
                    destCreds, src.name);
            FolderAnswer ans = askFolderConflictBatch(activity, progress, src.name,
                    destIsSmb ? SmbClient.stripCredentials(destFolderUri) : destFolderUri,
                    keepBoth);
            if (ans == FolderAnswer.CANCEL) {
                skipped.add(src.name);
                return BATCH_SKIPPED;
            }
            if (ans == FolderAnswer.KEEP_BOTH) {
                actualTopName = keepBoth;
                finalTop = joinName(destFolderUri, keepBoth);
            } else merging = true;
        }
        // Actual destinations inside this folder, collected locally
        // and only reported when the whole folder copied — a failed
        // or cancelled folder must not migrate any keys.
        final java.util.List<DestinationMapping> folderDestinations = new java.util.ArrayList<>();
        String destKeyTop = FileOps.childUri(destFolderUri, actualTopName, destIsSmb, true);
        // Everything this folder creates — removed on cancel.
        final java.util.List<String> created = new java.util.ArrayList<>();
        if (!merging) {
            try {
                if (destIsSmb) smb.openFile(finalTop, destCreds.user, destCreds.pass).mkdir();
                else new File(finalTop).mkdir();
                created.add(finalTop);
            } catch (Exception e) {
                failures.add(src.name + " — " + classifyError(e, false));
                return BATCH_FAILED;
            }
        }
        int failedFiles = 0;
        for (FolderTree.Entry en : p.tree) {
            if (isCancelled(cancelled)) break;
            // v3.4: a name from the server that is not a safe path
            // segment (or sits under one) is never written anywhere.
            if (en.unsafeName || !FolderTree.isSafeRel(en.rel)) {
                if (!en.isDir) {
                    failures.add(en.rel + " — this name could write outside the destination folder, so it was not copied.");
                    failedFiles++;
                }
                continue;
            }
            if (en.isDir) {
                // Create the subfolder (a merge may already have it).
                String destDir = joinName(finalTop, en.rel);
                try {
                    boolean exists;
                    if (destIsSmb) {
                        exists = smb.openFile(destDir, destCreds.user, destCreds.pass).exists();
                    } else {
                        exists = new File(destDir).exists();
                    }
                    if (!exists) {
                        if (destIsSmb) smb.openFile(destDir, destCreds.user, destCreds.pass).mkdir();
                        else new File(destDir).mkdir();
                        created.add(destDir);
                    }
                } catch (Exception e) {
                    failures.add(en.rel + " — " + classifyError(e, false));
                    failedFiles++;
                }
                continue;
            }
            // A file inside the folder: its name is the rel path
            // ("a/b.mkv"), so it is joined onto the TOP folder —
            // conflicts show the rel path, which is what the user
            // recognises. v3.4 fix: before, it was joined onto
            // top/a, giving top/a/a/b.mkv, so every file inside a
            // subfolder of a copied folder failed.
            String entryDestFolder = finalTop;
            MediaItem entryItem = new MediaItem(en.rel, en.uri, false, src.isSmb, en.size);
            // Source key in listing form (built from the folder's
            // listed URI + encoded rel), not the walk's raw URI.
            String sourceKey = FileOps.childRelUri(src.uri, en.rel, src.isSmb, false);
            int r = copyFileBatch(activity, entryItem, sourceKey, srcCreds, entryDestFolder,
                    destKeyTop, destIsSmb,
                    destCreds, smb, policy, cancelled, progress, totalBytes, copiedBytes,
                    created, failures, skipped, folderDestinations, en.size);
            if (r == FILE_FAILED) failedFiles++;
            // FILE_SKIPPED (a conflict answered Cancel) is not a
            // failure — it is already in the skipped list.
        }
        if (isCancelled(cancelled)) {
            // Remove the partial destination folder (everything this
            // folder created) — never leave half a copy behind.
            deleteCreated(activity, smb, created, destIsSmb, destCreds);
            return BATCH_FAILED;
        }
        if (failedFiles > 0) return BATCH_FAILED;
        destinations.add(new DestinationMapping(src.uri, destKeyTop, true, merging));
        destinations.addAll(folderDestinations);
        return BATCH_COPIED;
    }

    /** v2.5-phone: the stream copy itself (batch path). Copies src
     *  to destFileUri, updating the shared progress dialog (overall
     *  bytes) and stopping early when cancelled. Returns null on
     *  success, the real reason on failure. Never shows UI itself. */
    private static String streamCopy(Activity activity, MediaItem src, Creds srcCreds,
                                     String destFileUri, boolean destIsSmb, Creds destCreds,
                                     SmbClient smb,
                                     java.util.concurrent.atomic.AtomicBoolean cancelled,
                                     CopySheet progress, long totalBytes,
                                     long[] copiedBytes, long size) {
        java.util.concurrent.atomic.AtomicLong shared =
                new java.util.concurrent.atomic.AtomicLong(copiedBytes[0]);
        String failure = transferFile(activity, src, srcCreds, destFileUri, destIsSmb,
                destCreds, smb, cancelled, shared, totalBytes, progress, size);
        copiedBytes[0] = shared.get();
        return failure;
    }

    /** v2.5-phone: the file-conflict ask inside a batch — Overwrite
     *  / Keep both / Cancel, with an "Apply to all" checkbox so the
     *  user is not asked 50 times. Shown on the UI thread; the
     *  worker thread waits on the latch for the answer. Cancel (or
     *  dismissing the dialog) means: skip this file. */
    private static ConflictAnswer askFileConflictBatch(final Activity activity,
                                                       final CopySheet progress,
                                                       final String name, final String destFolderUri,
                                                       final String keepBothName, final int more) {
        final java.util.concurrent.CountDownLatch latch =
                new java.util.concurrent.CountDownLatch(1);
        final ConflictAnswer ans = new ConflictAnswer();
        ans.choice = 2; // skip by default — dismissing skips the file
        if (activity.isFinishing()) return ans;
        // Dialog wait is not transfer time (speed/ETA clock).
        runOnUi(activity, () -> { if (progress != null) progress.pauseClock(); });
        runOnUi(activity, new Runnable() {
            @Override public void run() {
                if (activity.isFinishing() || activity.isDestroyed()) { latch.countDown(); return; }
                // 4.1 Phase 4: the design's conflict dialog (§4.14).
                CopySheet.askConflict(activity, name, destFolderUri, keepBothName, more, true,
                        (choice, applyAll) -> {
                            ans.choice = choice;
                            ans.applyAll = applyAll;
                            latch.countDown();
                        });
            }
        });
        try { latch.await(); } catch (InterruptedException e) { ans.choice = 2; }
        runOnUi(activity, () -> { if (progress != null) progress.resumeClock(); });
        return ans;
    }

    /** v2.5-phone: the folder-conflict ask — Merge / Keep both /
     *  Cancel. Shown on the UI thread; the worker thread waits on
     *  the latch for the answer. Dismissing the dialog cancels. */
    private static FolderAnswer askFolderConflictBatch(final Activity activity,
                                                       final CopySheet progress,
                                                       final String name, final String destPath,
                                                       final String keepBothName) {
        final java.util.concurrent.CountDownLatch latch =
                new java.util.concurrent.CountDownLatch(1);
        final FolderAnswer[] ans = new FolderAnswer[] { FolderAnswer.CANCEL };
        if (activity.isFinishing()) return FolderAnswer.CANCEL;
        runOnUi(activity, () -> { if (progress != null) progress.pauseClock(); });
        runOnUi(activity, new Runnable() {
            @Override public void run() {
                if (activity.isFinishing()) { latch.countDown(); return; }
                new AlertDialog.Builder(activity)
                        .setTitle(R.string.copy_folder_conflict_title)
                        .setMessage(activity.getString(R.string.copy_folder_conflict_msg,
                                name, destPath))
                        .setPositiveButton(R.string.copy_folder_merge,
                                new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int which) {
                                ans[0] = FolderAnswer.MERGE;
                                latch.countDown();
                            }
                        })
                        .setNeutralButton(activity.getString(R.string.copy_folder_keep_both, keepBothName),
                                new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int which) {
                                ans[0] = FolderAnswer.KEEP_BOTH;
                                latch.countDown();
                            }
                        })
                        .setNegativeButton(android.R.string.cancel,
                                new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int which) {
                                ans[0] = FolderAnswer.CANCEL;
                                latch.countDown();
                            }
                        })
                        .setOnCancelListener(new DialogInterface.OnCancelListener() {
                            @Override public void onCancel(DialogInterface d) { latch.countDown(); }
                        })
                        .show();
            }
        });
        try { latch.await(); } catch (InterruptedException e) { ans[0] = FolderAnswer.CANCEL; }
        runOnUi(activity, () -> { if (progress != null) progress.resumeClock(); });
        return ans[0];
    }

    /** v2.5-phone: first free "name (n)" in the destination folder —
     *  the "Keep both" name for a FOLDER (no extension split — a
     *  folder called "v2.1" must become "v2.1 (1)", not "v2 (1).1"). */
    private static String firstFreeFolderName(Activity activity, SmbClient smb,
                                              String destFolderUri, boolean destIsSmb,
                                              Creds destCreds, String name) {
        for (int n = 1; n < 1000; n++) {
            String candidate = name + " (" + n + ")";
            try {
                boolean exists;
                if (destIsSmb) {
                    exists = smb.openFile(joinName(destFolderUri, candidate),
                            destCreds.user, destCreds.pass).exists();
                } else {
                    exists = new File(joinName(destFolderUri, candidate)).exists();
                }
                if (!exists) return candidate;
            } catch (Exception e) {
                return name + " (1)";
            }
        }
        return name + " (1)";
    }

    /** v2.5-phone: best-effort removal of everything a folder copy
     *  created (files first, then the dirs deepest-first), after a
     *  cancel — never leave half a copy behind. Never reports. */
    private static void deleteCreated(final Activity activity, final SmbClient smb,
                                      final java.util.List<String> created,
                                      final boolean destIsSmb, final Creds destCreds) {
        if (created == null || created.isEmpty()) return;
        java.util.Collections.sort(created, new java.util.Comparator<String>() {
            @Override public int compare(String a, String b) {
                return depthOf(b) - depthOf(a);
            }
        });
        for (final String uri : created) {
            try {
                if (destIsSmb) smb.openFile(uri, destCreds.user, destCreds.pass).delete();
                else new File(uri).delete();
            } catch (Exception ignored) {}
        }
    }

    private static int depthOf(String uri) {
        int d = 0;
        for (int i = 0; i < uri.length(); i++) if (uri.charAt(i) == '/') d++;
        return d;
    }

    /** v2.5-phone: a folder must never be copied into itself or one
     *  of its own subfolders (the copy would chase its own tail
     *  forever). Local: canonical paths. SMB: stripped URIs. */
    private static boolean isSelfCopyFolder(MediaItem src, String destFolderUri) {
        try {
            if (src.isSmb) {
                // Normalized: credentials, %-encoding, dot segments
                // and case cannot disguise a copy into itself.
                return FileOps.isSameOrInside(destFolderUri, src.uri);
            }
            String s = new File(src.uri).getCanonicalPath();
            String d = new File(destFolderUri).getCanonicalPath();
            return d.equals(s) || d.startsWith(s + File.separator);
        } catch (Exception e) {
            return false;
        }
    }

    /** v2.5-phone: is the destination folder the source folder
     *  itself (copying a folder into its own parent, where it
     *  already exists)? Local: canonical paths equal. SMB:
     *  stripped URIs equal. */
    private static boolean sameFolder(MediaItem src, String destTopUri) {
        try {
            if (src.isSmb) {
                return FileOps.samePlace(src.uri, destTopUri);
            }
            return new File(src.uri).getCanonicalPath()
                    .equals(new File(destTopUri).getCanonicalPath());
        } catch (Exception e) {
            return src.uri.equals(destTopUri);
        }
    }

    /** DestinationMappings -> KeyMigrator mappings (shared with
     *  SelectionManager's move completion). */
    static java.util.List<KeyMigrator.Mapping> toKeyMappings(
            java.util.List<DestinationMapping> destinations) {
        java.util.List<KeyMigrator.Mapping> out = new java.util.ArrayList<>();
        if (destinations != null) {
            for (DestinationMapping d : destinations) {
                out.add(new KeyMigrator.Mapping(d.sourceUri, d.actualDestUri,
                        d.isDirectory, d.isDirectory && !d.merged));
            }
        }
        return out;
    }

    /** Does this source still exist? Inconclusive (network error,
     *  no login) counts as YES — remembered state is only migrated
     *  away from an original that is certainly gone. */
    static boolean sourceStillExists(android.content.Context ctx, String uri,
                                     SmbClient smb, String user, String pass) {
        try {
            if (uri != null && uri.startsWith("smb://")) {
                String u = user, p = pass;
                if (u == null || u.isEmpty()) {
                    String[] saved = new Prefs(ctx).credsFor(SmbClient.hostOf(uri));
                    if (saved != null) { u = saved[0]; p = saved[1]; }
                    else { u = ""; p = ""; }
                }
                return smb.openFile(uri, u, p).exists();
            }
            return new File(uri).exists();
        } catch (Exception e) {
            return true;
        }
    }

    /**
     * R10: a move whose screen was destroyed mid-copy. Runs on a
     * background thread with the application context: same order as
     * the on-screen completion — snapshot remembered state, delete
     * the originals, then migrate keys only for sources really gone
     * — and a result notification either way. Anything less than a
     * complete copy keeps every original.
     */
    private static void finalizeMoveWithoutActivity(
            final Activity activity, final java.util.List<MediaItem> items,
            final Creds srcCreds, final SmbClient smb, final int copied,
            final java.util.List<String> failures, final java.util.List<String> skipped,
            final java.util.List<DestinationMapping> destinations, final String destTitle) {
        final android.content.Context app = activity.getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                java.util.List<String> srcUris = new java.util.ArrayList<>();
                for (MediaItem it : items) srcUris.add(it.uri);
                try {
                    if (!failures.isEmpty() || !skipped.isEmpty() || copied < items.size()) {
                        StringBuilder why = new StringBuilder();
                        why.append(app.getString(R.string.sel_copy_partial_title, copied, items.size()));
                        for (String s : skipped) why.append("\n• Skipped: ").append(s);
                        for (String f : failures) why.append("\n• ").append(f);
                        TransferService.notifyResult(app,
                                app.getString(R.string.move_kept_title),
                                app.getString(R.string.move_kept_msg, why.toString()));
                        return;
                    }
                    KeyMigrator.Snapshot snap = KeyMigrator.capture(app, toKeyMappings(destinations));
                    java.util.List<String> deleteFails = new java.util.ArrayList<>();
                    for (MediaItem it : items) {
                        String fail = deleteOriginalSync(app, it, srcCreds, smb);
                        if (fail != null) deleteFails.add(it.name + " — " + fail);
                    }
                    java.util.Set<Integer> gone = new java.util.HashSet<>();
                    for (int i = 0; i < snap.mappings.size(); i++) {
                        String from = snap.mappings.get(i).from;
                        if (!sourceStillExists(app, from, smb,
                                srcCreds == null ? "" : srcCreds.user,
                                srcCreds == null ? "" : srcCreds.pass)) {
                            gone.add(i);
                        }
                    }
                    KeyMigrator.applySnapshot(app, snap, gone);
                    if (deleteFails.isEmpty()) {
                        TransferService.notifyResult(app,
                                app.getString(R.string.move_done, items.size(), destTitle), destTitle);
                    } else {
                        StringBuilder msg = new StringBuilder(
                                app.getString(R.string.move_delete_failed, destTitle));
                        for (String f : deleteFails) msg.append("\n• ").append(f);
                        TransferService.notifyResult(app,
                                app.getString(R.string.move_kept_title), msg.toString());
                    }
                } catch (Exception e) {
                    NexLog.survived("finalize move without activity", e);
                } finally {
                    TransferService.unregisterInFlight(srcUris);
                }
            }
        }, "nex-move-finalize").start();
    }

    /** Synchronous recursive delete of one move original (the
     *  no-activity path; the on-screen path uses FileDeleter).
     *  Refuses when a file's size changed since the copy started —
     *  that is a different, recreated file, never deleted blind.
     *  Returns null on success, else the reason. */
    private static String deleteOriginalSync(android.content.Context ctx, MediaItem item,
                                             Creds srcCreds, SmbClient smb) {
        try {
            if (item.isSmb) {
                if (srcCreds == null) return "sign-in rejected.";
                SmbFile root = smb.openFile(item.uri, srcCreds.user, srcCreds.pass);
                if (!root.exists()) return null; // already gone
                if (!item.isDirectory) {
                    if (item.size > 0 && root.length() != item.size) {
                        return "it changed while moving, so it was kept.";
                    }
                    root.delete();
                    return null;
                }
                java.util.List<FolderTree.Entry> entries =
                        FolderTree.walkSmb(smb, item.uri, srcCreds.user, srcCreds.pass);
                for (int i = entries.size() - 1; i >= 0; i--) {
                    smb.openFile(entries.get(i).uri, srcCreds.user, srcCreds.pass).delete();
                }
                root.delete();
                return null;
            }
            File root = new File(item.uri);
            if (!root.exists()) return null;
            if (!item.isDirectory) {
                if (item.size > 0 && root.length() != item.size) {
                    return "it changed while moving, so it was kept.";
                }
                return root.delete() ? null : "could not be deleted.";
            }
            java.util.List<FolderTree.Entry> entries = FolderTree.walkLocal(root);
            for (int i = entries.size() - 1; i >= 0; i--) {
                if (!new File(entries.get(i).uri).delete()) {
                    return "some contents could not be deleted.";
                }
            }
            return root.delete() ? null : "could not be deleted.";
        } catch (Exception e) {
            return classifyError(e, true);
        }
    }

    private static void setProgressMessage(final Activity activity, final CopySheet progress,
                                           final String text) {
        runOnUi(activity, new Runnable() {
            @Override public void run() {
                try { progress.setNow(text); } catch (Exception ignored) {}
            }
        });
    }

    private static void failOnUi(Activity activity, final Listener listener,
                                 final String reason) {
        runOnUi(activity, new Runnable() {
            @Override public void run() {
                // v3.4.1-phone: onFailed shows an AlertDialog — it
                // crashes on a destroyed activity (BadToken). Skip
                // the UI when there is no activity to show it on.
                if (activity.isFinishing() || activity.isDestroyed()) return;
                listener.onFailed(reason);
            }
        });
    }

    /** v3.4.1-phone: one cancel check for every transfer loop.
     *  The dialog's Cancel button sets the per-copy flag; the
     *  TransferService notification's Cancel action sets the
     *  service-wide flag (the user may have minimised the app and
     *  only has the notification). Either one stops the copy. The
     *  service flag is cleared by TransferService.begin(), so a
     *  later copy never inherits an old cancel. */
    private static boolean isCancelled(java.util.concurrent.atomic.AtomicBoolean cancelled) {
        return cancelled.get() || TransferService.isCancelRequested();
    }

    private static void runOnUi(Activity activity, Runnable r) {
        if (activity == null) return;
        try {
            activity.runOnUiThread(r);
        } catch (Exception ignored) {}
    }
}
