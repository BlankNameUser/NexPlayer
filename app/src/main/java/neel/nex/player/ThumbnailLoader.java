package neel.nex.player;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.core.widget.ImageViewCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import jcifs.smb.SmbFile;

/**
 * Local thumbnails, generated from the file itself — no online fetch.
 * Lazy (only for visible rows), memory + disk cached, 2 background threads.
 * For SMB files we download only a small head chunk (max 6 MB) and try the
 * retriever on it; if the file's index is at the end, that fails and the
 * generic video icon stays — documented v1 limitation.
 *
 * v16 — NO background playback, ever. The v15 libVLC thumbnailer
 * (SmbThumbnailer: a muted headless MediaPlayer that PLAYED each SMB
 * file to capture a frame) is DELETED — it leaked sound into the room
 * and produced no thumbnails at all after 30+ s of waiting. Nothing
 * in this class creates a MediaPlayer, attaches a video surface, or
 * plays a file: thumbnails come only from the passive head-chunk
 * retriever below (which never plays anything), and resolution comes
 * from a VLC parse (VlcSmb.videoDimensions — parsed video-track
 * metadata, VLC's own method, no playback, no sound). When no frame
 * can be read, the generic video icon stays — silently.
 */
public class ThumbnailLoader {
    private static final int MAX_HEAD_BYTES = 6 * 1024 * 1024;
    private static final long DISK_CACHE_MAX_BYTES = 50L * 1024 * 1024;

    /** 4.5.0: disk cache dir. Bumped from thumbs_v10 because file
     *  names now carry a host tag ("<md5>.<host-tag>.jpg", see
     *  DataWipe) so forgetting a server can delete exactly its
     *  frames/badges; the old bare-hash files cannot be attributed
     *  to a host and are deleted whole on migration/purge/clear. */
    static final String DISK_DIR = "thumbs_v11";

    /** 4.5.0: ONE memory cache for the whole app (was per-activity,
     *  so a forgotten host's frames survived in another screen's
     *  loader). Same size budget as before, now shared. */
    private static volatile LruCache<String, Bitmap> sharedMemCache;
    private final LruCache<String, Bitmap> memCache;
    /** One shared daemon pool for the whole app. Before, every
     *  Home/Browser/Details created its own 2-thread pool that was
     *  never shut down, so threads (and, via queued tasks, views)
     *  accumulated for the life of the process. */
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "nex-thumb");
        t.setDaemon(true);
        return t;
    });
    private static final android.os.Handler MAIN =
            new android.os.Handler(android.os.Looper.getMainLooper());
    /** In-flight loads by "uri|user" -> waiting views, coalescing
     *  duplicate binds of one file into a single load (mirrors
     *  ApkIconLoader.PENDING). */
    private static final Map<String, List<Waiter>> PENDING = new HashMap<>();
    private static final java.util.concurrent.atomic.AtomicBoolean MIGRATED = new java.util.concurrent.atomic.AtomicBoolean();

    private static final class Waiter {
        final WeakReference<ImageView> view;
        final WeakReference<TextView> emoji;
        final String uri;
        final Runnable onSuccess;
        Waiter(ImageView v, TextView e, String uri, Runnable ok) {
            view = new WeakReference<>(v);
            emoji = e == null ? null : new WeakReference<>(e);
            this.uri = uri;
            onSuccess = ok;
        }
        boolean stillWanted() { ImageView v = view.get(); return v != null && uri.equals(v.getTag()); }
    }

    private final File diskDir;
    private final SmbClient smb;
    private final Context appCtx;
    /** v12: video resolution label per URI ("4K"/"1080p"/"720p"/"SD"),
     *  read from the same MediaMetadataRetriever that extracts the
     *  frame — local files always, SMB head chunks when their header
     *  is present. Persisted in a sidecar file next to the cached
     *  frame so it survives restarts without re-opening the file. */
    /** 4.5.0: shared like the frame cache, for the same reason.
     *  Capped LRU (was unbounded): eldest labels evict past 1000;
     *  an evicted label re-reads from its ".res" sidecar. */
    private static final Map<String, String> resolutionCache =
            Collections.synchronizedMap(new LinkedHashMap<String, String>(128, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, String> e) {
                    return size() > 1000;
                }
            });

    /** 4.5.0: forget a server — drop its frames + resolution
     *  badges from memory (disk side is DataWipe's host-tag scan). */
    static void purgeHosts(java.util.Set<String> normalizedHosts) {
        LruCache<String, Bitmap> mem = sharedMemCache;
        if (mem != null) {
            for (String key : mem.snapshot().keySet()) {
                if (DataWipe.keyMatchesHosts(key, normalizedHosts)) mem.remove(key);
            }
        }
        synchronized (resolutionCache) {
            java.util.Iterator<String> it = resolutionCache.keySet().iterator();
            while (it.hasNext()) {
                if (DataWipe.keyMatchesHosts(it.next(), normalizedHosts)) it.remove();
            }
        }
        synchronized (PENDING) {
            java.util.Iterator<String> it = PENDING.keySet().iterator();
            while (it.hasNext()) {
                if (DataWipe.keyMatchesHosts(it.next(), normalizedHosts)) it.remove();
            }
        }
    }

    /** 4.5.0: Settings > Clear cache — memory side. Waiting rows
     *  are dropped too; their loads re-check and do no work. */
    static void clearMemoryCache() {
        LruCache<String, Bitmap> mem = sharedMemCache;
        if (mem != null) mem.evictAll();
        resolutionCache.clear();
        synchronized (PENDING) { PENDING.clear(); }
    }

    /** Resolution label for a URI, or null when not known (yet). */
    public String resolutionFor(String uri) { return resolutionCache.get(uri); }

    /** "4K" / "1440p" / "1080p" / "720p" / "SD" from pixel dimensions.
     *  v13 FIX: classified by the SHORTER side (the vertical
     *  resolution for landscape, the width for portrait). v12 used
     *  the LONG side, so a 1440x1080 video (4:3, height 1080 — a
     *  1080p BluRay) was mislabelled "720p" (1440 < 1920). Proof:
     *  Monster E48, Dimensions 1440 x 1080 in the file manager, must
     *  read "1080p". A portrait 720x1280 video reads "720p" too. */
    public static String resolutionLabel(int width, int height) {
        if (width <= 0 || height <= 0) return null;
        int shortSide = Math.min(width, height);
        if (shortSide >= 2160) return "4K";
        if (shortSide >= 1440) return "1440p";
        if (shortSide >= 1080) return "1080p";
        if (shortSide >= 720) return "720p";
        return "SD";
    }

    /** Read the resolution from a retriever and persist it: memory
     *  cache + a "<md5>.res" sidecar next to the cached frame file. */
    private void cacheResolution(MediaMetadataRetriever r, String uri, File disk) {
        try {
            String ws = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            String hs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            if (ws == null || hs == null) return;
            cacheResolutionLabel(Integer.parseInt(ws), Integer.parseInt(hs), uri, disk);
        } catch (Exception ignored) {}
    }

    /** Persist a resolution label from KNOWN dimensions (v16: from
     *  the parsed video track — VlcSmb.videoDimensions): memory cache
     *  + the "<md5>.res" sidecar next to the cached frame file. */
    private void cacheResolutionLabel(int width, int height, String uri, File disk) {
        String label = resolutionLabel(width, height);
        if (label == null) return;
        resolutionCache.put(uri, label);
        try {
            java.io.FileWriter w = new java.io.FileWriter(disk.getAbsolutePath() + ".res", false);
            w.write(label);
            w.close();
        } catch (Exception ignored) {}
    }

    /** v16: the background-play thumbnailer is DELETED (it leaked
     *  sound and produced nothing). There is nothing to stop any
     *  more — this method stays as a no-op so callers need no change,
     *  and so no future thumbnail path can silently re-add playback
     *  without touching this file. */
    public void stop() {
    }

    /** Background thumbnail work for one row. SMB files: resolution
     *  FIRST, from a VLC parse of the video track (no playback, no
     *  sound — see VlcSmb.videoDimensions), so the badge shows even
     *  when no thumbnail frame can be produced; then the passive
     *  head-chunk retriever (generate) for the frame itself. Local
     *  files use generate() directly, as before.
     *  v1.0 FINAL: the parse is SKIPPED when the resolution is already
     *  known — from the memory cache, or from the ".res" sidecar next
     *  to the disk-cached frame (which generate() would read anyway).
     *  Before this, EVERY bind of an uncached row re-ran a full
     *  libVLC parse (up to 8 s, synchronized on the single browsing
     *  instance) even for a file whose badge was already on screen —
     *  scrolling a folder re-parsed every episode, every time, and
     *  the parses queued behind each other. The badge value is
     *  identical either way: same label, same sidecar. */
    private Bitmap loadBackground(MediaItem item, String user, String pass, long gen) {
        if (item.isSmb) {
            if (resolutionFor(item.uri) == null && !DataWipe.isStale(item.uri, gen)) {
                readResolutionSidecar(diskFile(cacheKeyFor(item)), item.uri);
            }
            if (resolutionFor(item.uri) == null) {
                try {
                    int[] dims = VlcSmb.videoDimensions(appCtx, item.uri, user, pass);
                    if (dims != null && !DataWipe.isStale(item.uri, gen)) {
                        cacheResolutionLabel(dims[0], dims[1], item.uri, diskFile(cacheKeyFor(item)));
                    }
                } catch (Exception ignored) {}
            }
        }
        return generate(item, user, pass, gen);
    }

    /** Restore the resolution label from the sidecar of a disk-cached frame. */
    private void readResolutionSidecar(File disk, String uri) {
        try {
            File sidecar = new File(disk.getAbsolutePath() + ".res");
            if (!sidecar.exists()) return;
            java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(sidecar));
            String label = br.readLine();
            br.close();
            if (label != null && !label.trim().isEmpty()) resolutionCache.put(uri, label.trim());
        } catch (Exception ignored) {}
    }

    public ThumbnailLoader(Context ctx) {
        // Application context only: queued loads on the shared pool
        // must never keep a finished Activity alive.
        appCtx = ctx.getApplicationContext();
        smb = new SmbClient(appCtx);
        if (sharedMemCache == null) {
            int maxMem = (int) (Runtime.getRuntime().maxMemory() / 1024);
            sharedMemCache = new LruCache<String, Bitmap>(Math.min(maxMem / 8, 8 * 1024)) {
                @Override protected int sizeOf(String k, Bitmap v) { return v.getByteCount() / 1024; }
            };
        }
        memCache = sharedMemCache;
        // 4.5.0: new dir — file names carry a host tag now (see
        // DISK_DIR). The pre-4.5 dirs (thumbs_v10 bare-hash names,
        // thumbs_v9 before it) cannot be attributed to a host, so
        // they are deleted whole here once; frames/badges are
        // regenerated into the tagged cache as needed.
        diskDir = new File(appCtx.getCacheDir(), DISK_DIR);
        if (!diskDir.exists()) diskDir.mkdirs();
        if (MIGRATED.compareAndSet(false, true)) {
            final File cacheDir = appCtx.getCacheDir();
            Thread t = new Thread(() -> {
                deleteTreeQuietly(new File(cacheDir, "thumbs_v10"));
                deleteTreeQuietly(new File(cacheDir, "thumbs_v9"));
            }, "nex-thumb-migrate");
            t.setDaemon(true);
            t.start();
        }
    }

    public void load(final MediaItem item, final ImageView view, final String user, final String pass) {
        load(item, view, user, pass, null);
    }

    /**
     * Load a video frame into a thumb view. v6: while loading (and if no
     * frame can ever be extracted — e.g. an SMB file whose index sits at
     * the end of the file, beyond the head chunk) the view shows a proper
     * blue video icon on the light tile, NEVER the old dark navy
     * thumb_placeholder (an empty black rectangle). On success the frame
     * replaces the icon, full-bleed. onSuccess runs on the UI thread
     * only when a real frame was loaded. v8: a frame is only ever a
     * non-near-black sampled frame (see generate()) — a black/fade-in
     * frame is never cached or shown.
     */
    public void load(final MediaItem item, final ImageView view, final String user, final String pass,
                     final Runnable onSuccess) {
        load(item, view, user, pass, onSuccess, null);
    }

    /**
     * 4.1.4: like load(), but the placeholder is the caller's emoji
     * TextView (🎬, text/size preset by the caller, overlaid on the
     * thumb) instead of the old vector video glyph — the same way
     * audio rows show 🎵. The emoji shows while loading and stays
     * when no frame can be extracted; a real frame hides it. The
     * recycled-row tag guard covers the emoji too: a completion for
     * a row that has since been rebound never touches it.
     */
    public void load(final MediaItem item, final ImageView view, final String user, final String pass,
                     final Runnable onSuccess, final TextView placeholderEmoji) {
        view.setTag(item.uri);
        final String cacheKey = cacheKeyFor(item);
        Bitmap cached = memCache.get(cacheKey);
        if (cached != null) {
            if (item.uri.equals(view.getTag())) {
                if (placeholderEmoji != null) placeholderEmoji.setVisibility(View.GONE);
                ImageViewCompat.setImageTintList(view, null);
                view.setScaleType(ImageView.ScaleType.CENTER_CROP);
                view.setPadding(0, 0, 0, 0);
                view.setImageBitmap(cached);
                if (onSuccess != null) onSuccess.run();
            }
            return;
        }
        if (placeholderEmoji != null) {
            placeholderEmoji.setVisibility(View.VISIBLE);
            ImageViewCompat.setImageTintList(view, null);
            view.setPadding(0, 0, 0, 0);
            view.setImageDrawable(null);
        } else {
            int pad = (int) (12 * view.getResources().getDisplayMetrics().density + 0.5f);
            view.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            view.setPadding(pad, pad, pad, pad);
            view.setImageResource(R.drawable.ic_video);
            // The glyph's own fill is a fixed blue (wrong in Dimm);
            // tint it with the theme accent like every other tile
            // icon. Cleared again when a real frame lands.
            ImageViewCompat.setImageTintList(view,
                    android.content.res.ColorStateList.valueOf(
                            Themes.color(view.getContext(), R.attr.nexAccentFg)));
        }
        // Coalesce duplicate binds of one file (same login) into a
        // single load; later waiters are delivered with the first.
        final String key = item.uri + "|" + (user == null ? "" : user);
        final List<Waiter> waiters;
        final boolean first;
        synchronized (PENDING) {
            List<Waiter> list = PENDING.get(key);
            first = list == null;
            if (first) { list = new ArrayList<>(); PENDING.put(key, list); }
            list.add(new Waiter(view, placeholderEmoji, item.uri, onSuccess));
            waiters = list;
        }
        if (!first) return;
        final long gen = DataWipe.generation();
        POOL.execute(new Runnable() {
            @Override public void run() {
                // Nobody is looking at this file any more (scrolled
                // past / left the screen): do no work at all.
                if (!anyWanted(waiters)) {
                    removePending(key, waiters);
                    return;
                }
                final Bitmap bmp = loadBackground(item, user, pass, gen);
                // 4.5.0: forgotten/cleared while loading — never
                // re-cache or show the stale frame/badge.
                final boolean stale = DataWipe.isStale(item.uri, gen);
                if (bmp != null && !stale) memCache.put(cacheKey, bmp);
                removePending(key, waiters);
                if (stale) return;
                MAIN.post(new Runnable() {
                    @Override public void run() {
                        for (Waiter w : waiters) {
                            if (!w.stillWanted()) continue;
                            ImageView v = w.view.get();
                            if (bmp != null) {
                                if (w.emoji != null && w.emoji.get() != null) {
                                    w.emoji.get().setVisibility(View.GONE);
                                }
                                ImageViewCompat.setImageTintList(v, null);
                                v.setScaleType(ImageView.ScaleType.CENTER_CROP);
                                v.setPadding(0, 0, 0, 0);
                                v.setImageBitmap(bmp);
                                if (w.onSuccess != null) w.onSuccess.run();
                            } else if (w.onSuccess != null
                                    && resolutionFor(item.uri) != null) {
                                // v16: no frame, but the resolution IS
                                // now known (parsed from the video
                                // track) — the badge still shows. The
                                // callback reads resolutionFor itself.
                                w.onSuccess.run();
                            }
                            // bmp == null and no resolution: keep the
                            // placeholder. Never a black box.
                        }
                    }
                });
            }
        });
    }

    private static boolean anyWanted(List<Waiter> waiters) {
        synchronized (PENDING) { for (Waiter w : waiters) if (w.stillWanted()) return true; }
        return false;
    }

    /** Drop only this load's waiter list — a purge/clear may have
     *  already dropped it and a newer load of the same file may
     *  have registered its own list under the same key. */
    private static void removePending(String key, List<Waiter> waiters) {
        synchronized (PENDING) { if (PENDING.get(key) == waiters) PENDING.remove(key); }
    }

    private Bitmap generate(MediaItem item, String user, String pass, long gen) {
        try {
            File disk = diskFile(cacheKeyFor(item));
            if (disk.exists()) {
                Bitmap b = BitmapFactory.decodeFile(disk.getAbsolutePath());
                // v8/v9: a previously cached BLACK or UNIFORM-GREY frame
                // (e.g. the 1 s fade-in frame v7 cached forever, or
                // E48's uniform dark-grey frame) must not be reused —
                // delete it and regenerate with the non-black sampler.
                if (b != null && !isNearBlack(b)) {
                    if (!DataWipe.isStale(item.uri, gen)) {
                        readResolutionSidecar(disk, item.uri);
                    }
                    return b;
                }
                if (b != null) b.recycle();
                disk.delete();
            }
            String localPath = null;
            File tmp = null;
            if (item.isSmb) {
                tmp = File.createTempFile("smbhead", ".bin", diskDir);
                // v3.5.4 hotfix: the closes live in a finally.
                // Before, out.close()/in.close() sat after the read
                // loop — if in.read() or out.write() threw, in was
                // NEVER closed, so the JCIFS stream (and the
                // server-side file handle) leaked until the app
                // died, and the file could not be deleted
                // ("File is in use") long after the thumbnail
                // attempt was over.
                InputStream in = null;
                OutputStream out = null;
                try {
                    SmbFile f = smb.openFile(item.uri, user, pass);
                    in = f.getInputStream();
                    out = new FileOutputStream(tmp);
                    byte[] buf = new byte[64 * 1024];
                    int total = 0, n;
                    while ((n = in.read(buf)) != -1 && total < MAX_HEAD_BYTES) {
                        int w = Math.min(n, MAX_HEAD_BYTES - total);
                        out.write(buf, 0, w);
                        total += w;
                    }
                } catch (Exception e) {
                    if (tmp != null) tmp.delete();
                    return null;
                } finally {
                    try { if (out != null) out.close(); } catch (Exception ignored) {}
                    try { if (in != null) in.close(); } catch (Exception ignored) {}
                }
                localPath = tmp.getAbsolutePath();
            } else {
                localPath = item.uri.startsWith("file://") ? item.uri.substring(7) : item.uri;
            }
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            try {
                r.setDataSource(localPath);
                // v12: resolution badge — dimensions from this same
                // retriever (even when every sampled frame is
                // near-black and no thumbnail is produced, the
                // resolution is still known and the badge still shows).
                if (!DataWipe.isStale(item.uri, gen)) cacheResolution(r, item.uri, disk);
                // v8: NEVER cache or display a near-black frame. 1 s
                // into a Monster episode is a black/fade-in frame, and
                // v7 cached exactly that frame to disk + memory forever
                // — every row showed a black rectangle. Sample 1/5/10/
                // 20/30 s and take the FIRST frame whose mean luminance
                // clears the near-black threshold. Same sampling for SMB
                // head-chunk frames (same code path). If every sample is
                // near-black, return null and the blue video icon stays.
                Bitmap frame = null;
                long[] sampleUs = {1_000_000L, 5_000_000L, 10_000_000L, 20_000_000L, 30_000_000L};
                for (long us : sampleUs) {
                    Bitmap cand = null;
                    try { cand = r.getFrameAtTime(us); } catch (Exception ignored) {}
                    if (cand == null) continue;
                    if (!isNearBlack(cand)) { frame = cand; break; }
                    cand.recycle();
                }
                if (frame == null) return null;
                Bitmap scaled = Bitmap.createScaledBitmap(frame, 320, (int) (320f * frame.getHeight() / frame.getWidth()), true);
                if (scaled != frame) frame.recycle();
                // 4.5.0: forgotten/cleared while generating — the
                // frame must not be written back to the disk cache.
                if (DataWipe.isStale(item.uri, gen)) return scaled;
                pruneDiskCache();
                FileOutputStream fos = new FileOutputStream(disk);
                scaled.compress(Bitmap.CompressFormat.JPEG, 70, fos);
                fos.close();
                return scaled;
            } finally {
                try { r.release(); } catch (Exception ignored) {}
                if (tmp != null) tmp.delete();
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Mean luminance below this (0–255) counts as near-black: a fade-in
     *  / black frame, never a real scene. Threshold 12 keeps very dark
     *  but real scenes (night shots) while rejecting pure black. */
    private static final double NEAR_BLACK_LUMINANCE = 12.0;

    /** Luminance standard deviation below this counts as near-uniform:
     *  a flat grey box, never a real scene. v9: E48's stale v7-cached
     *  frame is a UNIFORM dark-grey frame (luminance >= 12), so the v8
     *  mean-only purge kept it forever. A real scene — even a dark one
     *  — varies across the frame; a uniform box does not. */
    private static final double NEAR_UNIFORM_STDDEV = 8.0;

    /** True if the bitmap is unusable as a thumbnail: (near-)black OR
     *  near-uniform (a flat grey box). Mean luminance AND standard
     *  deviation are computed over a small downscaled sample of its
     *  pixels. Such a frame is never cached or displayed — the blue
     *  video icon stays instead. */
    static boolean isNearBlack(Bitmap bmp) {
        if (bmp == null) return true;
        try {
            int w = bmp.getWidth(), h = bmp.getHeight();
            if (w <= 0 || h <= 0) return true;
            Bitmap small = Bitmap.createScaledBitmap(bmp, 32, Math.max(1, 32 * h / w), true);
            int sw = small.getWidth(), sh = small.getHeight();
            int[] px = new int[sw * sh];
            small.getPixels(px, 0, sw, 0, 0, sw, sh);
            if (small != bmp) small.recycle();
            double sum = 0;
            for (int c : px) {
                int r = (c >> 16) & 0xff, g = (c >> 8) & 0xff, b = c & 0xff;
                sum += (r * 299 + g * 587 + b * 114) / 1000.0;
            }
            double mean = sum / px.length;
            double var = 0;
            for (int c : px) {
                int r = (c >> 16) & 0xff, g = (c >> 8) & 0xff, b = c & 0xff;
                double lum = (r * 299 + g * 587 + b * 114) / 1000.0;
                var += (lum - mean) * (lum - mean);
            }
            double stddev = Math.sqrt(var / px.length);
            return mean < NEAR_BLACK_LUMINANCE || stddev < NEAR_UNIFORM_STDDEV;
        } catch (Exception e) {
            return false;
        }
    }

    private File diskFile(String uri) {
        return new File(diskDir, diskFileName(uri));
    }

    /** Cache identity includes size and (local) mtime when
     *  available, so a replaced file does not inherit the old
     *  frame. Unknown size/mtime contribute 0. */
    static String cacheKeyFor(MediaItem item) {
        long mtime = 0;
        if (item != null && !item.isSmb && item.uri != null) {
            try { mtime = new File(item.uri).lastModified(); }
            catch (Exception ignored) {}
        }
        return (item == null ? "" : item.uri) + "|"
                + (item == null ? 0 : item.size) + "|" + mtime;
    }

    /** 4.5.0: "<md5(uri)>.<host-tag>.jpg" — the tag (DataWipe) is
     *  what lets a host purge find exactly its own frames. */
    static String diskFileName(String uri) {
        String tag = DataWipe.tagForUri(uri);
        try {
            // VAPT: SHA-256 (first 128 bits) instead of MD5, so scanners
            // don't flag a weak hash. It is only a cache file name; old
            // MD5-named frames are simply regenerated once.
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(uri.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 16; i++) sb.append(String.format("%02x", d[i]));
            return sb.toString() + "." + tag + ".jpg";
        } catch (Exception e) {
            return String.valueOf(uri.hashCode()) + "." + tag + ".jpg";
        }
    }

    private static void deleteTreeQuietly(File dir) {
        try {
            File[] fs = dir.listFiles();
            if (fs != null) {
                for (File f : fs) {
                    if (f.isDirectory()) deleteTreeQuietly(f);
                    else f.delete();
                }
            }
            dir.delete();
        } catch (Exception ignored) {}
    }

    private void pruneDiskCache() {
        try {
            File[] files = diskDir.listFiles();
            if (files == null) return;
            long total = 0;
            for (File f : files) total += f.length();
            if (total <= DISK_CACHE_MAX_BYTES) return;
            java.util.Arrays.sort(files, new java.util.Comparator<File>() {
                @Override public int compare(File a, File b) { return Long.compare(a.lastModified(), b.lastModified()); }
            });
            for (File f : files) {
                if (total <= DISK_CACHE_MAX_BYTES) break;
                total -= f.length();
                f.delete();
            }
        } catch (Exception ignored) {}
    }
}
