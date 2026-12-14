package neel.nex.player.modules.vault;

import android.util.Log;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.ArrayDeque;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

import neel.nex.player.modules.host.ModuleHost;

/** Pipelined vault crypto: reader thread -> bounded queue ->
 *  2-4 crypto workers -> ordered writer (calling thread).
 *  Chunks are independent (IV = base nonce + counter, AAD binds
 *  index), so encrypt/decrypt parallelizes without changing the
 *  blob format. Buffers are pooled and reused — no per-chunk
 *  allocation churn. Small files take a serial reused-buffer
 *  path. Progress is throttled to ~250 ms; stage timings are
 *  logged (VaultSpeed) so speedup is measured, not claimed. */
final class VaultPipeline {
    private VaultPipeline() {}

    private static final int MAX_IN_FLIGHT = 6; // 6 x 4 MiB x2 buffers ~= 48 MiB
    private static final long SERIAL_BELOW = 8L * 1024 * 1024;

    private static int workers() {
        int cores = Runtime.getRuntime().availableProcessors();
        return Math.max(2, Math.min(4, cores - 1));
    }

    private static final class Task {
        int idx; int len; byte[] in; byte[] out; int outLen;
    }

    private static final class Stats {
        final AtomicLong readNs = new AtomicLong(), cryptoNs = new AtomicLong(),
                writeNs = new AtomicLong();
        long startNs = System.nanoTime(), lastProgressNs;
        void progress(ModuleHost.Progress p, long done, long total, boolean force) {
            if (p == null) return;
            long now = System.nanoTime();
            if (!force && now - lastProgressNs < 250_000_000L) return;
            lastProgressNs = now;
            double sec = Math.max(0.001, (now - startNs) / 1e9);
            p.onProgress(done, total, done / sec / (1024.0 * 1024.0));
        }
        void log(String what, long bytes) {
            double total = (System.nanoTime() - startNs) / 1e9;
            Log.i("VaultSpeed", what + " " + (bytes / (1024 * 1024)) + " MiB in "
                    + String.format(java.util.Locale.US, "%.2f", total) + "s = "
                    + String.format(java.util.Locale.US, "%.0f",
                            bytes / Math.max(0.001, total) / (1024.0 * 1024.0))
                    + " MiB/s (read " + readNs.get() / 1_000_000 + "ms, crypto-sum "
                    + cryptoNs.get() / 1_000_000 + "ms, write "
                    + writeNs.get() / 1_000_000 + "ms)");
        }
    }

    /** Encrypt plainSize bytes from in as GCM chunks after header. */
    static void encryptChunks(InputStream in, OutputStream rawOut, SecretKey dek,
                              byte[] baseNonce, int chunkSize, long plainSize,
                              ModuleHost.Progress progress) throws Exception {
        OutputStream out = new BufferedOutputStream(rawOut, 8 * 1024 * 1024);
        Stats st = new Stats();
        if (plainSize <= SERIAL_BELOW) {
            byte[] buf = new byte[chunkSize], ct = new byte[chunkSize + 16];
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            long done = 0; int idx = 0;
            while (done < plainSize) {
                int want = (int) Math.min(chunkSize, plainSize - done);
                readFully(in, buf, want, st);
                long t0 = System.nanoTime();
                c.init(Cipher.ENCRYPT_MODE, dek,
                        new GCMParameterSpec(128, VaultCrypto.iv(baseNonce, idx)));
                c.updateAAD(VaultCrypto.aad(idx));
                int n = c.doFinal(buf, 0, want, ct, 0);
                st.cryptoNs.addAndGet(System.nanoTime() - t0);
                writeTimed(out, ct, n, st);
                done += want; idx++;
                st.progress(progress, done, plainSize, false);
            }
        } else {
            runPipeline(plainSize, chunkSize, progress, st,
                    (idx, want, buf) -> { readFully(in, buf, want, st); return want; },
                    (task) -> {
                        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                        c.init(Cipher.ENCRYPT_MODE, dek, new GCMParameterSpec(128,
                                VaultCrypto.iv(baseNonce, task.idx)));
                        c.updateAAD(VaultCrypto.aad(task.idx));
                        task.outLen = c.doFinal(task.in, 0, task.len, task.out, 0);
                    },
                    out, true);
        }
        out.flush();
        st.progress(progress, plainSize, plainSize, true);
        st.log("encrypt", plainSize);
    }

    /** Decrypt a whole blob (any chunk size, incl. old 1 MiB). */
    static void decryptAll(File blob, VaultCrypto.Header h, OutputStream rawOut,
                           ModuleHost.Progress progress) throws Exception {
        OutputStream out = new BufferedOutputStream(rawOut, 8 * 1024 * 1024);
        Stats st = new Stats();
        int chunkSize = h.chunkSize;
        try (RandomAccessFile raf = new RandomAccessFile(blob, "r")) {
            raf.seek(h.headerLen);
            if (h.plainSize <= SERIAL_BELOW) {
                byte[] ct = new byte[chunkSize + 16], pt = new byte[chunkSize];
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                long done = 0; int idx = 0;
                while (done < h.plainSize) {
                    int want = (int) Math.min(chunkSize, h.plainSize - done);
                    long t0 = System.nanoTime();
                    raf.readFully(ct, 0, want + 16);
                    st.readNs.addAndGet(System.nanoTime() - t0);
                    t0 = System.nanoTime();
                    c.init(Cipher.DECRYPT_MODE, h.dek, new GCMParameterSpec(128,
                            VaultCrypto.iv(h.baseNonce, idx)));
                    c.updateAAD(VaultCrypto.aad(idx));
                    int n = c.doFinal(ct, 0, want + 16, pt, 0);
                    st.cryptoNs.addAndGet(System.nanoTime() - t0);
                    writeTimed(out, pt, n, st);
                    done += want; idx++;
                    st.progress(progress, done, h.plainSize, false);
                }
            } else {
                runPipeline(h.plainSize, chunkSize, progress, st,
                        (idx, want, buf) -> {
                            long t0 = System.nanoTime();
                            synchronized (raf) { raf.readFully(buf, 0, want + 16); }
                            st.readNs.addAndGet(System.nanoTime() - t0);
                            return want + 16;
                        },
                        (task) -> {
                            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                            c.init(Cipher.DECRYPT_MODE, h.dek, new GCMParameterSpec(128,
                                    VaultCrypto.iv(h.baseNonce, task.idx)));
                            c.updateAAD(VaultCrypto.aad(task.idx));
                            task.outLen = c.doFinal(task.in, 0, task.len, task.out, 0);
                        },
                        out, false);
            }
        }
        out.flush();
        st.progress(progress, h.plainSize, h.plainSize, true);
        st.log("decrypt", h.plainSize);
    }

    private interface Reader { int read(int idx, int want, byte[] buf) throws Exception; }
    private interface Crypto { void run(Task t) throws Exception; }

    /** Reader thread fills pooled buffers, workers crypto in
     *  parallel, calling thread writes strictly in chunk order.
     *  Any failure cancels the rest; caller rolls back the file. */
    private static void runPipeline(long plainSize, int chunkSize,
                                    ModuleHost.Progress progress, Stats st,
                                    Reader reader, Crypto crypto,
                                    OutputStream out, boolean encrypt) throws Exception {
        int chunks = (int) ((plainSize + chunkSize - 1) / chunkSize);
        ArrayBlockingQueue<byte[]> inPool = new ArrayBlockingQueue<>(MAX_IN_FLIGHT);
        ArrayBlockingQueue<byte[]> outPool = new ArrayBlockingQueue<>(MAX_IN_FLIGHT);
        for (int i = 0; i < MAX_IN_FLIGHT; i++) {
            inPool.add(new byte[chunkSize + 16]);
            outPool.add(new byte[chunkSize + 16]);
        }
        ExecutorService pool = Executors.newFixedThreadPool(workers());
        ArrayDeque<Future<Task>> pending = new ArrayDeque<>();
        final Exception[] readError = new Exception[1];
        Thread readerThread = new Thread(() -> {
            try {
                for (int idx = 0; idx < chunks; idx++) {
                    int want = (int) Math.min(chunkSize, plainSize - (long) idx * chunkSize);
                    Task t = new Task();
                    t.idx = idx;
                    t.in = inPool.take();
                    t.out = outPool.take();
                    t.len = reader.read(idx, want, t.in);
                    Callable<Task> job = () -> {
                        long t0 = System.nanoTime();
                        crypto.run(t);
                        st.cryptoNs.addAndGet(System.nanoTime() - t0);
                        return t;
                    };
                    synchronized (pending) {
                        pending.addLast(pool.submit(job));
                        pending.notifyAll();
                    }
                }
            } catch (Exception e) {
                readError[0] = e;
            } finally {
                synchronized (pending) { pending.notifyAll(); }
            }
        }, "nex-vault-reader");
        readerThread.setDaemon(true);
        readerThread.start();
        long done = 0;
        try {
            for (int idx = 0; idx < chunks; idx++) {
                Future<Task> f;
                synchronized (pending) {
                    while (pending.isEmpty()) {
                        if (readError[0] != null) throw readError[0];
                        pending.wait(100);
                    }
                    f = pending.pollFirst();
                }
                Task t = f.get();
                writeTimed(out, t.out, t.outLen, st);
                done += encrypt ? t.len : t.outLen;
                st.progress(progress, done, plainSize, false);
                inPool.offer(t.in);
                outPool.offer(t.out);
            }
            readerThread.join();
            if (readError[0] != null) throw readError[0];
        } finally {
            pool.shutdownNow();
            readerThread.interrupt();
        }
    }

    private static void readFully(InputStream in, byte[] buf, int want, Stats st)
            throws Exception {
        long t0 = System.nanoTime();
        int got = 0;
        while (got < want) {
            int r = in.read(buf, got, want - got);
            if (r < 0) throw new java.io.IOException("source shrank during hide");
            got += r;
        }
        st.readNs.addAndGet(System.nanoTime() - t0);
    }

    private static void writeTimed(OutputStream out, byte[] buf, int len, Stats st)
            throws Exception {
        long t0 = System.nanoTime();
        out.write(buf, 0, len);
        st.writeNs.addAndGet(System.nanoTime() - t0);
    }
}
