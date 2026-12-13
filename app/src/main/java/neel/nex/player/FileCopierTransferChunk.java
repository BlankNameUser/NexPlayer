package neel.nex.player;

import android.app.Activity;
import android.util.Log;


import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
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
abstract class FileCopierTransferChunk extends FileCopierRunChunk {
    protected static String transferFile(Activity activity, MediaItem src, Creds srcCreds,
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

    protected static String transferBytes(Activity activity, MediaItem src, Creds srcCreds,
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
    protected static String sequentialTransfer(Activity activity, MediaItem src, Creds srcCreds,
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
        final String signingMode = copySigningMode(activity);
        try {
            // v3.5-phone: try the SMBJ engine first — one
            // connection per SMB side, streams over it. Any
            // failure falls back to the jcifs streams below
            // (the copy still goes, only slower).
            try {
                if (src.isSmb) srcSmbj = connectSmbjFor(src.uri, srcCreds, signingMode);
                if (destIsSmb) dstSmbj = connectSmbjFor(destFileUri, destCreds, signingMode);
                if (srcSmbj != null || dstSmbj != null) {
                    SmbjCopy probe = srcSmbj != null ? srcSmbj : dstSmbj;
                    Log.i("NexPlayer", "copy engine=smbj (sequential)"
                            + " mode=" + probe.modeLabel()
                            + " dialect=" + probe.dialect()
                            + " signing=" + probe.signingLabel()
                            + " maxWrite=" + probe.maxWriteSize());
                }
            } catch (Exception e) {
                Log.w("NexPlayer", "smbj unavailable (mode=" + signingMode
                        + "), falling back to jcifs signing="
                        + SmbSigning.jcifsSigned(smb.signingMode()) + ": " + e);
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
                if (FileCopier.isCancelled(cancelled)) return null;
                out.write(buf, 0, n);
                sharedCopied.addAndGet(n);
                reportProgress(activity, progress, sharedCopied, totalBytes, lastReportAt);
            }
            out.flush();
            return null;
        } catch (Exception e) {
            return FileCopierBatchStartChunk.classifyError(e, false);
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
    protected static String tryParallelTransfer(final Activity activity, final MediaItem src,
            final Creds srcCreds, final String destFileUri, final boolean destIsSmb,
            final Creds destCreds, final SmbClient smb,
            final java.util.concurrent.atomic.AtomicBoolean cancelled,
            final java.util.concurrent.atomic.AtomicLong sharedCopied, final long totalBytes,
            final CopySheet progress, final long size) {
        final String signingMode = copySigningMode(activity);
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
                if (src.isSmb) srcProbe = connectSmbjFor(src.uri, srcCreds, signingMode);
                if (destIsSmb) dstProbe = connectSmbjFor(destFileUri, destCreds, signingMode);
                SmbjCopy probe = srcProbe != null ? srcProbe : dstProbe;
                Log.i("NexPlayer", "copy engine=smbj"
                        + " mode=" + probe.modeLabel()
                        + " dialect=" + probe.dialect()
                        + " signing=" + probe.signingLabel()
                        + " maxWrite=" + probe.maxWriteSize());
            } catch (Exception e) {
                Log.w("NexPlayer", "smbj unavailable (mode=" + signingMode
                        + "), falling back to jcifs copySigning="
                        + SmbSigning.copySigned(signingMode) + ": " + e);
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
                    if (src.isSmb) srcSmbj[i] = connectSmbjFor(src.uri, srcCreds, signingMode);
                    if (destIsSmb) dstSmbj[i] = connectSmbjFor(destFileUri, destCreds, signingMode);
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
                    protected final java.util.concurrent.atomic.AtomicInteger n =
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
                        if (FileCopier.isCancelled(cancelled) || failure.get() != null) return;
                        int c = nextChunk.getAndIncrement();
                        if (c >= totalChunks) return;
                        long start = (long) c * chunkSize;
                        long len = Math.min(chunkSize, size - start);
                        try {
                            srcIO.seek(start);
                            long got = 0;
                            while (got < len) {
                                if (FileCopier.isCancelled(cancelled) || failure.get() != null) return;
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
                            failure.compareAndSet(null, FileCopierBatchStartChunk.classifyError(e, false));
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
        if (FileCopier.isCancelled(cancelled)) return null;
        return failure.get();
    }

    /** v2.5.7: release the per-worker contexts from
     *  tryParallelTransfer (closes each one's transport pool —
     *  its TCP connection and session). Best effort, never throws.
     *  Null entries (a worker that fell back to the shared
     *  context) are skipped — the shared context is never closed
     *  here, it belongs to the SmbClient. */
    protected static void closeWorkerContexts(jcifs.CIFSContext[] ctxs) {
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
    protected static void deletePartial(final Activity activity, final SmbClient smb,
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
    protected static String firstFreeName(Activity activity, SmbClient smb,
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
                    exists = smb.openFile(FileCopierBatchStartChunk.joinName(destFolderUri, candidate),
                            destCreds.user, destCreds.pass).exists();
                } else {
                    exists = new File(FileCopierBatchStartChunk.joinName(destFolderUri, candidate)).exists();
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
}
