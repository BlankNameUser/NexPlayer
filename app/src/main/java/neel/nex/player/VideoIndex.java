package neel.nex.player;

import android.content.Context;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** v3.4: every video on internal storage, newest first — the All
 *  Videos list and the Home "N videos" count. Both read this one
 *  class, so they always agree.
 *
 *  Source: Android's media catalogue (MediaStore), not a folder
 *  walk. The 2.5.8 walk stopped at folder depth 4 and 2,000 files,
 *  so deeper folders such as
 *  Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video (depth
 *  5) never showed up. MediaStore already indexes every video, at
 *  any depth, and answers in one query.
 *
 *  If the query fails (no media permission, a broken provider),
 *  it falls back to a folder walk with no practical depth limit.
 *
 *  The catalogue leaves out folders holding a .nomedia file. With
 *  the "Show hidden media folders" setting on, the walk is used
 *  instead — it lists those, and dot folders/files too, at the cost
 *  of reading every folder.
 *
 *  Runs on a background thread — never call it on the UI thread. */
final class VideoIndex {
    private static final String TAG = "VideoIndex";
    /** Fallback walk limits: deep enough for any real layout,
     *  bounded so a symlink loop can never run forever. */
    static final int WALK_MAX_DEPTH = 24;
    static final int WALK_MAX_FILES = 50_000;

    private VideoIndex() {}

    /** One video with its timestamp read ONCE, so sorting never
     *  touches the filesystem (the 2.5.8 comparator called
     *  lastModified() on every comparison — ~22,000 calls for
     *  2,000 files). */
    static final class Entry {
        final MediaItem item;
        final long modified;
        Entry(MediaItem item, long modified) { this.item = item; this.modified = modified; }
    }

    static List<MediaItem> allVideos(Context ctx) {
        File root = new File(BottomNav.primaryStorageRoot(ctx));
        // 4.1 bug 2: with "Show hidden media folders" on, the walk
        // runs AND includes dot folders/files (before, the walk
        // still skipped every dot-name, so .folder never showed
        // anywhere). With it off, MediaStore answers; if that query
        // fails, the fallback walk keeps dot-names hidden.
        Prefs prefs = new Prefs(ctx);
        boolean showHidden = prefs.showNomediaVideos();
        List<Entry> found = showHidden ? null : queryMediaStore(ctx, root);
        if (found == null) found = walk(root, showHidden);
        // 4.5.2: hidden-folder privacy — dot-path videos never
        // enter All Videos / Recently added / counts while on,
        // whatever the browsing toggle says.
        if (prefs.hiddenFoldersPrivate()) {
            java.util.Iterator<Entry> it = found.iterator();
            while (it.hasNext()) {
                if (HiddenPaths.isHidden(it.next().item.uri)) it.remove();
            }
        }
        sortNewestFirst(found);
        List<MediaItem> out = new ArrayList<>(found.size());
        for (Entry e : found) out.add(e.item);
        return out;
    }

    static int count(Context ctx) {
        return allVideos(ctx).size();
    }

    /** Newest first; equal times in natural name order. Pure — no
     *  filesystem access. */
    static void sortNewestFirst(List<Entry> list) {
        Collections.sort(list, new Comparator<Entry>() {
            @Override public int compare(Entry a, Entry b) {
                int c = Long.compare(b.modified, a.modified);
                if (c != 0) return c;
                return BrowserActivity.naturalCompare(a.item.name, b.item.name);
            }
        });
    }

    /** Ask the media scanner to index a file that just landed on
     *  this device (a copy from SMB/USB). Android 11+ does this on
     *  its own for most writes; older versions need the nudge. */
    static void registerNewFile(Context ctx, String path) {
        if (ctx == null || path == null) return;
        if (!new MediaItem(new File(path).getName(), path, false, false, 0).isVideo()) return;
        try {
            MediaScannerConnection.scanFile(ctx.getApplicationContext(),
                    new String[]{path}, null, null);
        } catch (Exception e) {
            Log.w(TAG, "media scan request failed for " + path, e);
        }
    }

    /** null = the query could not run (fall back to the walk). */
    private static List<Entry> queryMediaStore(Context ctx, File root) {
        Uri collection = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        String[] projection = {
                MediaStore.Video.Media.DATA,
                MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.DATE_MODIFIED,
        };
        String rootPath = root.getAbsolutePath();
        String rootPrefix = rootPath.endsWith("/") ? rootPath : rootPath + "/";
        List<Entry> out = new ArrayList<>();
        try (Cursor c = ctx.getContentResolver().query(collection, projection, null, null, null)) {
            if (c == null) return null;
            int iData = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATA);
            int iSize = c.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE);
            int iDate = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED);
            while (c.moveToNext()) {
                String path = c.getString(iData);
                if (!isListable(path, rootPrefix)) continue;
                File f = new File(path);
                // The catalogue can lag behind a delete — never list
                // a file that is no longer there.
                if (!f.isFile()) continue;
                MediaItem m = new MediaItem(f.getName(), path, false, false, c.getLong(iSize));
                if (!m.isVideo()) continue;
                out.add(new Entry(m, c.getLong(iDate) * 1000L));
            }
        } catch (Exception e) {
            Log.w(TAG, "MediaStore query failed; walking folders instead", e);
            return null;
        }
        return out;
    }

    /** Under internal storage and not inside a hidden (dot) folder
     *  or a hidden file — the same scope the folder walk had. */
    static boolean isListable(String path, String rootPrefix) {
        return isListable(path, rootPrefix, false);
    }

    /** As above; with the hidden-folders setting on, dot folders
     *  and dot files count as listable too. */
    static boolean isListable(String path, String rootPrefix, boolean showHidden) {
        if (path == null || !path.startsWith(rootPrefix)) return false;
        if (showHidden) return true;
        return !path.substring(rootPrefix.length()).startsWith(".")
                && !path.contains("/.");
    }

    private static List<Entry> walk(File root, boolean showHidden) {
        List<Entry> out = new ArrayList<>();
        walk(root, out, 0, showHidden);
        return out;
    }

    private static void walk(File dir, List<Entry> out, int depth, boolean showHidden) {
        if (dir == null || depth > WALK_MAX_DEPTH || out.size() >= WALK_MAX_FILES) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (out.size() >= WALK_MAX_FILES) return;
            if (!showHidden && f.getName().startsWith(".")) continue;
            if (f.isDirectory()) {
                walk(f, out, depth + 1, showHidden);
            } else {
                MediaItem m = new MediaItem(f.getName(), f.getAbsolutePath(), false, false, f.length());
                if (m.isVideo()) out.add(new Entry(m, f.lastModified()));
            }
        }
    }
}
