package neel.nex.player;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import androidx.core.widget.ImageViewCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * 4.1.4: real launcher icons for APK rows, extracted from the APK
 * itself with PackageManager.getPackageArchiveInfo + loadIcon.
 *
 * The caller prepares the clean fallback first (the generic package
 * icon on the accent-soft tile); this loader only ever REPLACES it
 * when a real icon was extracted, so a corrupt / unreadable / huge
 * APK simply keeps the fallback. Nothing here blocks the UI thread:
 * parsing, copying and rendering all run on one background thread.
 *
 * Caching, so scrolling never re-parses:
 *  - memory LruCache of rendered icons (key: source + size, plus the
 *    SMB username so a failed guest attempt cannot poison the entry
 *    for the signed-in one — never the password);
 *  - disk cache of the rendered PNG in cacheDir/apk_icons (local
 *    files also key on last-modified, so a replaced APK re-extracts
 *    after a restart), pruned to a fixed budget;
 *  - a short negative cache for failures, so a broken APK is not
 *    re-parsed on every bind.
 *
 * Sources:
 *  - local path / file:// — parsed in place, no copy;
 *  - content:// and SMB — the APK is copied to a private temp file
 *    first (PackageManager needs a real file), bounded to
 *    MAX_COPY_BYTES, then deleted. SMB goes through the existing
 *    authenticated SmbClient.openFile with the credentials the
 *    browser already holds — no new login handling, no hardcoded
 *    host/share/credentials. One download at a time (single-thread
 *    executor), only for rows actually bound, and a copy aborts as
 *    soon as no visible row is waiting for it any more (the user
 *    scrolled away / left the folder), so browsing a folder of APKs
 *    never queues up unbounded network traffic. An APK over the cap
 *    keeps the fallback icon.
 *
 * Recycled-row safety: the target view's tag is set to a loader key
 * and every delivery re-checks it, exactly like ThumbnailLoader.
 * Callers must reset the tag when rebinding the view to something
 * else (MediaAdapter's icon/emoji/frame paths all do).
 */
final class ApkIconLoader {
    /** 4.5.0: disk cache dir. Bumped from apk_icons because file
     *  names now carry a host tag ("<sha256>.<host-tag>.png", see
     *  DataWipe) so forgetting a server deletes exactly its icons;
     *  the old bare-hash files cannot be attributed to a host and
     *  are deleted whole on migration/purge/clear. */
    static final String DISK_DIR = "apk_icons_v2";
    /** Rendered icon edge. Big enough for the grid tile and the
     *  Details hero, small enough to cache dozens in memory. */
    private static final int ICON_PX = 256;
    /** content:// / SMB copy bound. Above this the fallback stays —
     *  downloading a huge APK just for its icon is not worth it. */
    private static final long MAX_COPY_BYTES = 64L * 1024 * 1024;
    /** Local parse sanity bound (no copy is made, this only keeps a
     *  pathological file out of PackageManager). */
    private static final long MAX_LOCAL_BYTES = 512L * 1024 * 1024;
    private static final long DISK_CACHE_MAX_BYTES = 8L * 1024 * 1024;
    private static final long NEGATIVE_TTL_MS = 2 * 60 * 1000L;

    private static final LruCache<String, Bitmap> MEM =
            new LruCache<String, Bitmap>(6 * 1024) { // KiB
                @Override protected int sizeOf(String k, Bitmap v) {
                    return Math.max(1, v.getByteCount() / 1024);
                }
            };
    /** key -> failure expiry (System.currentTimeMillis based). */
    private static final Map<String, Long> FAILED = new HashMap<>();
    /** key -> views waiting for that icon (coalesces duplicate rows). */
    private static final Map<String, List<Waiter>> PENDING = new HashMap<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService EXEC =
            Executors.newSingleThreadExecutor(new ThreadFactory() {
                @Override public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "nex-apk-icon");
                    t.setDaemon(true);
                    return t;
                }
            });

    private ApkIconLoader() {}

    /** 4.5.0: forget a server — drop its icons, failure marks and
     *  waiting rows from memory (disk side is DataWipe's scan).
     *  Keys start with the credentials-stripped URI, so the host
     *  is read straight from the key. */
    static void purgeHosts(java.util.Set<String> normalizedHosts) {
        for (String key : MEM.snapshot().keySet()) {
            if (DataWipe.keyMatchesHosts(key, normalizedHosts)) MEM.remove(key);
        }
        synchronized (FAILED) {
            java.util.Iterator<String> it = FAILED.keySet().iterator();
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
        MEM.evictAll();
        synchronized (FAILED) { FAILED.clear(); }
        synchronized (PENDING) { PENDING.clear(); }
    }

    private static final class Waiter {
        final WeakReference<ImageView> view;
        final String tag;
        final int iconPaddingPx;
        Waiter(ImageView v, String tag, int pad) {
            view = new WeakReference<>(v);
            this.tag = tag;
            iconPaddingPx = pad;
        }
        boolean stillWanted() {
            ImageView v = view.get();
            return v != null && tag.equals(v.getTag());
        }
    }

    /**
     * Show item's real launcher icon in view when it can be extracted;
     * otherwise leave the caller's fallback untouched. iconPaddingPx
     * is the padding applied around the real icon (the fallback keeps
     * whatever padding the caller set). UI thread only.
     */
    static void load(Context ctx, final MediaItem item, ImageView view,
                     final String smbUser, final String smbPass,
                     final int iconPaddingPx) {
        if (ctx == null || item == null || view == null || item.uri == null) return;
        final String key = keyFor(item, smbUser);
        final String tag = "apkicon:" + key;
        view.setTag(tag);
        Bitmap cached = MEM.get(key);
        if (cached != null) {
            apply(view, cached, iconPaddingPx);
            return;
        }
        // Known-oversize copy sources keep the fallback without any
        // work (checked per bind, so it is never negative-cached).
        if ((item.isSmb || item.uri.startsWith("content://"))
                && item.size > MAX_COPY_BYTES) return;
        if (!item.isSmb && !item.uri.startsWith("content://")
                && item.size > MAX_LOCAL_BYTES) return;
        synchronized (FAILED) {
            Long until = FAILED.get(key);
            if (until != null && System.currentTimeMillis() < until) return;
        }
        final Context appCtx = ctx.getApplicationContext();
        final Waiter waiter = new Waiter(view, tag, iconPaddingPx);
        final boolean first;
        synchronized (PENDING) {
            List<Waiter> list = PENDING.get(key);
            if (list == null) {
                list = new ArrayList<>();
                PENDING.put(key, list);
                first = true;
            } else {
                first = false;
            }
            list.add(waiter);
        }
        if (!first) return; // the running task delivers to every waiter
        final long gen = DataWipe.generation();
        EXEC.execute(new Runnable() {
            @Override public void run() {
                Bitmap bmp = null;
                try {
                    // Nobody is looking at this row any more (scrolled
                    // past / left the folder): do no work at all, and
                    // do not negative-cache — a later bind may want it.
                    if (anyWanted(key)) bmp = extract(appCtx, item, smbUser, smbPass, key, gen);
                } catch (Throwable ignored) {
                    bmp = null;
                }
                // 4.5.0: forgotten/cleared while extracting — never
                // re-cache or deliver the stale icon.
                final Bitmap result = DataWipe.isStale(item.uri, gen) ? null : bmp;
                if (result != null) {
                    MEM.put(key, result);
                } else if (bmp == null && anyWanted(key)) {
                    synchronized (FAILED) {
                        if (FAILED.size() > 256) FAILED.clear();
                        FAILED.put(key, System.currentTimeMillis() + NEGATIVE_TTL_MS);
                    }
                }
                final List<Waiter> waiters;
                synchronized (PENDING) {
                    waiters = PENDING.remove(key);
                }
                if (result == null || waiters == null) return;
                MAIN.post(new Runnable() {
                    @Override public void run() {
                        for (Waiter w : waiters) {
                            if (w.stillWanted()) {
                                apply(w.view.get(), result, w.iconPaddingPx);
                            }
                        }
                    }
                });
            }
        });
    }

    private static boolean anyWanted(String key) {
        synchronized (PENDING) {
            List<Waiter> list = PENDING.get(key);
            if (list == null) return false;
            for (Waiter w : list) if (w.stillWanted()) return true;
            return false;
        }
    }

    private static void apply(ImageView view, Bitmap bmp, int iconPaddingPx) {
        if (view == null) return;
        ImageViewCompat.setImageTintList(view, null); // never tint a real icon
        view.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        view.setPadding(iconPaddingPx, iconPaddingPx, iconPaddingPx, iconPaddingPx);
        view.setImageBitmap(bmp);
    }

    /** Memory/pending key. The SMB username (never the password) is
     *  part of it so signing in retries instead of hitting a guest
     *  failure; credentials embedded in a URI are stripped first. */
    private static String keyFor(MediaItem item, String smbUser) {
        String uri = item.isSmb ? SmbClient.stripCredentials(item.uri) : item.uri;
        return uri + "|" + item.size + "|" + (item.isSmb && smbUser != null ? smbUser : "");
    }

    /** Background: disk cache, then extraction. Null = keep fallback. */
    private static Bitmap extract(Context appCtx, MediaItem item,
                                  String smbUser, String smbPass, String key,
                                  long gen)
            throws Exception {
        File dir = new File(appCtx.getCacheDir(), DISK_DIR);
        if (!dir.exists()) dir.mkdirs();
        // 4.5.0 migration: pre-tag icon cache, unattributable.
        deleteTreeQuietly(new File(appCtx.getCacheDir(), "apk_icons"));
        // Local files key the DISK cache on last-modified too, so an
        // APK replaced on disk (same name/size) re-extracts on the
        // next cold start instead of showing the old icon forever.
        String diskKey = key;
        String localPath = null;
        if (!item.isSmb && !item.uri.startsWith("content://")) {
            localPath = item.uri.startsWith("file://")
                    ? item.uri.substring("file://".length()) : item.uri;
            File f = new File(localPath);
            if (!f.isFile()) return null;
            if (f.length() > MAX_LOCAL_BYTES) return null;
            diskKey = key + "|" + f.lastModified();
        }
        File disk = new File(dir, sha256(diskKey) + "."
                + DataWipe.tagForUri(item.uri) + ".png");
        if (disk.isFile()) {
            Bitmap b = BitmapFactory.decodeFile(disk.getAbsolutePath());
            if (b != null && b.getWidth() > 0 && b.getWidth() <= ICON_PX * 2
                    && b.getHeight() > 0 && b.getHeight() <= ICON_PX * 2) {
                return b;
            }
            disk.delete(); // corrupt cache entry: re-extract below
        }
        Bitmap bmp;
        if (localPath != null) {
            bmp = iconFromApkFile(appCtx, localPath);
        } else {
            File tmp = File.createTempFile("apkicon", ".apk", dir);
            try {
                if (!copyBounded(appCtx, item, smbUser, smbPass, key, tmp)) return null;
                bmp = iconFromApkFile(appCtx, tmp.getAbsolutePath());
            } finally {
                tmp.delete();
            }
        }
        if (bmp != null && !DataWipe.isStale(item.uri, gen)) {
            writeDiskCache(disk, bmp);
            pruneDiskCache(dir);
        }
        return bmp;
    }

    /** Copy a content:// / SMB APK to tmp, bounded. False when the
     *  source is over the cap, unreadable, or no longer wanted. */
    private static boolean copyBounded(Context appCtx, MediaItem item,
                                       String smbUser, String smbPass,
                                       String key, File tmp) throws Exception {
        InputStream in = null;
        OutputStream out = null;
        try {
            if (item.isSmb) {
                in = new SmbClient(appCtx).openFile(item.uri,
                        smbUser == null ? "" : smbUser,
                        smbPass == null ? "" : smbPass).getInputStream();
            } else {
                in = appCtx.getContentResolver()
                        .openInputStream(android.net.Uri.parse(item.uri));
            }
            if (in == null) return false;
            out = new FileOutputStream(tmp);
            byte[] buf = new byte[64 * 1024];
            long total = 0;
            int n;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > MAX_COPY_BYTES) return false;
                out.write(buf, 0, n);
                // Abort promptly when the row(s) waiting for this icon
                // are gone — never finish a big copy nobody will see.
                if ((total & 0xFFFFF) < buf.length && !anyWanted(key)) return false;
            }
            out.flush();
            return total > 0;
        } finally {
            try { if (out != null) out.close(); } catch (Exception ignored) {}
            try { if (in != null) in.close(); } catch (Exception ignored) {}
        }
    }

    /** PackageManager archive parse + loadIcon, rendered to a bitmap.
     *  Adaptive icons (API 26+) and vector drawables have no usable
     *  intrinsic bitmap, so every drawable is drawn onto a canvas at
     *  a fixed size — that is also what makes the result cacheable. */
    @SuppressWarnings("deprecation") // getPackageArchiveInfo(String, int), as in ApkInstaller
    private static Bitmap iconFromApkFile(Context appCtx, String path) {
        try {
            PackageInfo info = appCtx.getPackageManager()
                    .getPackageArchiveInfo(path, 0);
            if (info == null || info.applicationInfo == null) return null;
            // Required for loadIcon to resolve the archive's resources.
            info.applicationInfo.sourceDir = path;
            info.applicationInfo.publicSourceDir = path;
            Drawable d = info.applicationInfo.loadIcon(appCtx.getPackageManager());
            if (d == null) return null;
            return render(d);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Bitmap render(Drawable d) {
        int iw = d.getIntrinsicWidth();
        int ih = d.getIntrinsicHeight();
        int w = ICON_PX, h = ICON_PX;
        if (iw > 0 && ih > 0 && iw != ih) {
            // Preserve a non-square icon's aspect inside the square.
            if (iw > ih) h = Math.max(1, ICON_PX * ih / iw);
            else w = Math.max(1, ICON_PX * iw / ih);
        }
        if (d instanceof BitmapDrawable) {
            ((BitmapDrawable) d).setFilterBitmap(true);
        }
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        d.setBounds(0, 0, w, h);
        d.draw(canvas);
        return bmp;
    }

    private static void writeDiskCache(File disk, Bitmap bmp) {
        OutputStream out = null;
        try {
            out = new FileOutputStream(disk);
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
            out.flush();
        } catch (Exception ignored) {
            disk.delete();
        } finally {
            try { if (out != null) out.close(); } catch (Exception ignored) {}
        }
    }

    private static void pruneDiskCache(File dir) {
        try {
            File[] files = dir.listFiles();
            if (files == null) return;
            long total = 0;
            for (File f : files) if (f.getName().endsWith(".png")) total += f.length();
            if (total <= DISK_CACHE_MAX_BYTES) return;
            java.util.Arrays.sort(files, new java.util.Comparator<File>() {
                @Override public int compare(File a, File b) {
                    return Long.compare(a.lastModified(), b.lastModified());
                }
            });
            for (File f : files) {
                if (total <= DISK_CACHE_MAX_BYTES) break;
                if (!f.getName().endsWith(".png")) continue;
                total -= f.length();
                f.delete();
            }
        } catch (Exception ignored) {}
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

    private static String sha256(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf(s.hashCode());
        }
    }
}
