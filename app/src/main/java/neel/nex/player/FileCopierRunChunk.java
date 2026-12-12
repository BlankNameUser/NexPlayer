package neel.nex.player;

import android.app.Activity;
import android.app.AlertDialog;


import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicBoolean;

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
abstract class FileCopierRunChunk extends FileCopierStartChunk {
    protected static void runCopy(final Activity activity, final MediaItem src,
                                Creds srcCreds, final String destFileUri,
                                final boolean destIsSmb, final Creds destCreds,
                                final String destTitle, final SmbClient smb,
                                final long size, final Listener listener) {
        // Safety net only: the conflict dialog always carries the
        // resolved source login through, and startCopy refuses an
        // SMB copy with no login at all — so this should never fire.
        // If it ever does, fail honestly instead of copying as guest.
        if (src.isSmb && srcCreds == null) {
            srcCreds = FileCopierBatchStartChunk.resolveCreds(activity, src.uri, "", "");
            if (srcCreds == null) {
                FileCopier.failOnUi(activity, listener,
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
                String failure = FileCopierTransferChunk.transferFile(activity, src, fSrcCreds, destFileUri,
                        destIsSmb, destCreds, smb, cancelled, copied, size, progress, size);
                final boolean wasCancelled = FileCopier.isCancelled(cancelled);
                final String fail = failure;
                FileCopier.runOnUi(activity, new Runnable() {
                    public void run() {
                        try { progress.dismiss(); } catch (Exception ignored) {}
                        TransferService.end(activity.getApplicationContext());
                        TransferService.unregisterInFlight(src.uri);
                        TransferService.unregisterInFlight(destFileUri);
                        if (wasCancelled || fail != null) {
                            // Never leave a partial file behind.
                            FileCopierTransferChunk.deletePartial(activity, smb, destFileUri, destIsSmb, destCreds);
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
    protected static final long PARALLEL_MIN_SIZE = 2L * 1024 * 1024;
    /** One chunk = 8 SMB requests of ~64 KB each. */
    protected static final int PARALLEL_CHUNK_SIZE = 512 * 1024;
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
    protected static final int PARALLEL_WORKERS = 16;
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
    protected static final int PARALLEL_UPLOAD_WORKERS_SMBJ = 16;
    protected static final int PARALLEL_UPLOAD_CHUNK_SIZE_SMBJ = 512 * 1024;
    /** tryParallelTransfer returns this when its setup failed
     *  before any byte was written — transferFile must run the
     *  sequential copy instead. Never shown to the user. */
    protected static final String PARALLEL_FALLBACK = "__PARALLEL_FALLBACK__";

    /** One random-access side of a parallel copy (SMB or local).
     *  SmbRandomAccessFile and java.io.RandomAccessFile share no
     *  interface, so this one hides the difference. */
    protected interface ChunkIO {
        void seek(long pos) throws Exception;
        /** Reads up to len bytes; -1 on end of file. */
        int read(byte[] b, int off, int len) throws Exception;
        /** Writes all len bytes at the current position. */
        void write(byte[] b, int off, int len) throws Exception;
        void close();
    }

    protected static final class SmbChunkIO implements ChunkIO {
        protected final jcifs.smb.SmbRandomAccessFile raf;
        SmbChunkIO(jcifs.smb.SmbRandomAccessFile raf) { this.raf = raf; }
        public void seek(long pos) throws Exception { raf.seek(pos); }
        public int read(byte[] b, int off, int len) throws Exception { return raf.read(b, off, len); }
        public void write(byte[] b, int off, int len) throws Exception { raf.write(b, off, len); }
        public void close() { try { raf.close(); } catch (Exception ignored) {} }
    }

    protected static final class LocalChunkIO implements ChunkIO {
        protected final java.io.RandomAccessFile raf;
        LocalChunkIO(java.io.RandomAccessFile raf) { this.raf = raf; }
        public void seek(long pos) throws Exception { raf.seek(pos); }
        public int read(byte[] b, int off, int len) throws Exception { return raf.read(b, off, len); }
        public void write(byte[] b, int off, int len) throws Exception { raf.write(b, off, len); }
        public void close() { try { raf.close(); } catch (Exception ignored) {} }
    }

    /** v3.5-phone: the same ChunkIO over an SMBJ handle. The
     *  position is tracked here (SMBJ takes the offset per call),
     *  so several handles on one file never share a cursor. */
    protected static final class SmbjChunkIO implements ChunkIO {
        protected final SmbjCopy.SmbjFile f;
        protected long pos;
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
    protected static ChunkIO openSmbjChunkIO(String uri, SmbjCopy smbj,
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
    protected static SmbjCopy connectSmbjFor(String uri, Creds creds,
                                             String signingMode) throws Exception {
        String[] parts = SmbjCopy.split(
                SmbClient.stripCredentials(SmbClient.decodeSmbPath(uri)));
        return SmbjCopy.connect(parts[0], parts[1], creds.user, creds.pass,
                signingMode);
    }

    /** The signing mode for a copy starting now (fresh from
     *  Prefs, so a Settings change applies to the next copy in
     *  either direction). Default Smart on any read failure. */
    protected static String copySigningMode(Activity activity) {
        try { return new Prefs(activity).smbSigningMode(); }
        catch (Exception e) { return SmbSigning.DEFAULT; }
    }

    /** Best-effort close of per-worker SMBJ connections. Never
     *  throws; null entries are skipped. */
    protected static void closeSmbjCopies(SmbjCopy[] copies) {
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
    protected static ChunkIO openChunkIO(String uri, boolean isSmb, Creds creds,
                                       SmbClient smb, boolean forWrite,
                                       jcifs.CIFSContext workerCtx) throws Exception {
        if (isSmb) {
            jcifs.smb.SmbFile f = smb.openFileInContext(uri, creds.user, creds.pass, workerCtx);
            return new SmbChunkIO(new jcifs.smb.SmbRandomAccessFile(f, forWrite ? "rw" : "r"));
        }
        return new LocalChunkIO(new java.io.RandomAccessFile(new File(uri), forWrite ? "rw" : "r"));
    }

    protected static void closeChunkIOs(ChunkIO[] ios) {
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
    protected static void reportProgress(final Activity activity, final CopySheet progress,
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
        FileCopier.runOnUi(activity, new Runnable() {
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
}
