package neel.nex.player.modules.updates;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** One update download at a time, into files/updates (the only folder
 *  ModuleHost.installAppUpdate accepts). HTTPS on every hop, size
 *  capped, size checked against the release asset. Progress lives in
 *  STATE so a reopened screen shows it; it survives the screen
 *  closing but not the app process being killed. */
final class UpdateDownloader {
    private UpdateDownloader() {}
    static final long MAX_BYTES = 300L * 1024 * 1024;
    private static final long SLACK = 1024L * 1024;
    private static final int MAX_HOPS = 5;

    static final class State {
        volatile long done, total;
        volatile boolean running;
        volatile String error;
        volatile File result;
    }
    static final State STATE = new State();

    static boolean hopAllowed(String url) {
        return url != null && url.regionMatches(true, 0, "https://", 0, 8);
    }

    static long cap(long assetSize) {
        if (assetSize <= 0) return MAX_BYTES;
        return Math.min(assetSize + SLACK, MAX_BYTES);
    }

    /** got must be non-empty, and equal the asset's size when known. */
    static boolean sizeOk(long got, long assetSize) {
        if (got <= 0) return false;
        return assetSize <= 0 || got == assetSize;
    }

    static File dir(Context c) { return new File(c.getFilesDir(), "updates"); }

    /** The finished, size-checked file for this asset, or null. */
    static File finished(Context c, String name, long size) {
        if (name == null || name.isEmpty()) return null;
        File f = new File(dir(c), UpdateCheck.safeFileName(name));
        return f.isFile() && sizeOk(f.length(), size) ? f : null;
    }

    /** Delete the downloaded update unless a download is running. */
    static void clearIfIdle(Context c) {
        if (!STATE.running) clear(c);
    }

    static void clear(Context c) {
        File[] old = dir(c).listFiles();
        if (old != null) for (File o : old) { try { o.delete(); } catch (Exception ignored) {} }
    }

    static synchronized void start(final Context c, final String url, final String name, final long size) {
        if (STATE.running) return;
        STATE.running = true;
        STATE.done = 0;
        STATE.total = size;
        STATE.error = null;
        STATE.result = null;
        final Context app = c.getApplicationContext();
        Thread t = new Thread(() -> {
            File part = null;
            try {
                File d = dir(app);
                if (!d.mkdirs() && !d.isDirectory()) throw new java.io.IOException("no folder");
                clear(app);
                String safe = UpdateCheck.safeFileName(name);
                part = new File(d, safe + ".part");
                long limit = cap(size);
                long got = 0;
                try (InputStream in = open(url); FileOutputStream out = new FileOutputStream(part)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) >= 0) {
                        got += n;
                        if (got > limit) throw new java.io.IOException("larger than the release says");
                        out.write(buf, 0, n);
                        STATE.done = got;
                    }
                }
                if (!sizeOk(got, size)) throw new java.io.IOException("incomplete download");
                File done = new File(d, safe);
                if (!part.renameTo(done)) throw new java.io.IOException("could not save");
                part = null;
                STATE.result = done;
            } catch (Exception | Error e) {
                STATE.error = "Download failed. Check the connection and try again.";
            } finally {
                if (part != null) { try { part.delete(); } catch (Exception ignored) {} }
                STATE.running = false;
            }
        }, "nex-update-download");
        t.setDaemon(true);
        t.start();
    }

    /** GET with redirects followed by hand: every hop must be HTTPS. */
    private static InputStream open(String url) throws java.io.IOException {
        String next = url;
        for (int hop = 0; hop <= MAX_HOPS; hop++) {
            if (!hopAllowed(next)) throw new java.io.IOException("not HTTPS");
            HttpURLConnection conn = (HttpURLConnection) new URL(next).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setRequestProperty("User-Agent", "NexPlayer-Updates/1.0.1");
            int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null) throw new java.io.IOException("bad redirect");
                next = new URL(new URL(next), loc).toString();
                continue;
            }
            if (code != HttpURLConnection.HTTP_OK) {
                conn.disconnect();
                throw new java.io.IOException("HTTP " + code);
            }
            return conn.getInputStream();
        }
        throw new java.io.IOException("too many redirects");
    }
}
