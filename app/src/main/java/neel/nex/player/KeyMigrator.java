package neel.nex.player;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 4.1: when a file or folder is renamed or moved, everything NexPlayer
 * remembers about it moves with it: resume position + watched state
 * (HistoryStore), per-file audio/subtitle picks (TrackPrefs), the
 * per-folder audio/subtitle memory (FolderAudioPrefs /
 * FolderSubtitlePrefs) and favourites.
 *
 * All of those are keyed by the credentials-stripped URI (a local
 * path, or smb://host/share/path). A FILE moves its one exact key; a
 * FOLDER moves its own key and every key underneath it. Keys are
 * compared without a trailing slash, so "smb://h/s/TV" and
 * "smb://h/s/TV/" are the same folder.
 *
 * A move can produce several mappings at once (the folder, plus each
 * file inside a merged folder whose actual destination name differs —
 * "Keep both" inside a merge, an overwritten episode, …). moveAll()
 * applies them in ONE pass per store, most specific mapping wins, so
 * an inner file's real destination beats the folder-prefix mapping.
 *
 * Overwrite semantics are deliberate, not an accident of map order:
 * the destination item was replaced by the moved one, so remembered
 * state at the destination is dropped and the source's state (if any)
 * takes its place. A MERGED folder is the one exception for its
 * contents: destination-only files keep their state, only the folder
 * key itself and the files actually overwritten/kept-both change.
 *
 * Writes go through each store's own save path (loadCopy/replaceAll),
 * so the 1,000-entry caps, backup-before-overwrite and the stores'
 * locks hold for a migration exactly as for a playback save. All new
 * store contents are computed before any is written; if a write
 * throws part-way, the previous contents are written back as far as
 * possible (rollback), so a migration is all-or-nothing in practice.
 *
 * Move ordering (R2): the originals are deleted FIRST and keys
 * migrated after, so a failed delete leaves the originals with their
 * state. FileDeleter's post-delete cleanup removes history/favourite
 * entries for what it deleted, so the move flow snapshots the state
 * before deleting (capture()) and applies it after (applySnapshot()),
 * only for mappings whose source is really gone.
 */
final class KeyMigrator {
    private KeyMigrator() {}

    /** One source -> actual-destination key mapping. */
    static final class Mapping {
        final String from, to;
        final boolean isFolder;
        /** True when the destination subtree was replaced wholesale
         *  (a folder landing on a name that did not exist, or "Keep
         *  both"): stale state under the destination is dropped.
         *  False for a merged folder: destination-only contents keep
         *  their state. Ignored for files (exact key always replaced). */
        final boolean replaceSubtree;

        Mapping(String from, String to, boolean isFolder, boolean replaceSubtree) {
            this.from = norm(from);
            this.to = norm(to);
            this.isFolder = isFolder;
            this.replaceSubtree = replaceSubtree;
        }
    }

    static void move(Context ctx, String oldUri, String newUri, boolean isFolder) {
        if (ctx == null || oldUri == null || newUri == null) return;
        List<Mapping> one = new ArrayList<>();
        one.add(new Mapping(oldUri, newUri, isFolder, isFolder));
        moveAll(ctx, one);
    }

    static void moveAll(Context ctx, List<Mapping> mappings) {
        if (ctx == null || mappings == null || mappings.isEmpty()) return;
        List<Mapping> ms = usable(mappings);
        if (ms.isEmpty()) return;
        apply(ctx, ms, null);
    }

    // ------------------------------------------------------- snapshot

    /** Remembered state captured before a move's delete step. */
    static final class Snapshot {
        final List<Mapping> mappings;
        /** Per store: [mappingIndex, destKey, value] rows to write. */
        final List<Object[]> history = new ArrayList<>();
        final List<Object[]> tracks = new ArrayList<>();
        final List<Object[]> folderAudio = new ArrayList<>();
        final List<Object[]> folderSubs = new ArrayList<>();
        /** Favourite entries to re-add, as [mappingIndex, entry]. */
        final List<Object[]> favorites = new ArrayList<>();
        Snapshot(List<Mapping> m) { mappings = m; }
    }

    static Snapshot capture(Context ctx, List<Mapping> mappings) {
        List<Mapping> ms = usable(mappings);
        Snapshot snap = new Snapshot(ms);
        if (ctx == null || ms.isEmpty()) return snap;
        try {
            captureStore(new HistoryStore(ctx).loadCopy(), ms, snap.history);
            captureStore(new TrackPrefs(ctx).loadCopy(), ms, snap.tracks);
            captureStore(new FolderAudioPrefs(ctx).loadCopy(), ms, snap.folderAudio);
            captureStore(new FolderSubtitlePrefs(ctx).loadCopy(), ms, snap.folderSubs);
            for (String entry : new Prefs(ctx).favorites()) {
                String uri = Prefs.favoriteUri(entry);
                int idx = bestMapping(ms, norm(uri));
                if (idx < 0) continue;
                String moved = mapKey(uri, ms.get(idx));
                if (moved == null) continue;
                // The full label survives a '|' in the folder name:
                // the separator is the one starting the URI
                // (Prefs.favoriteLabel), never the first '|'.
                String title = Prefs.favoriteLabel(entry);
                if (norm(uri).equals(ms.get(idx).from)) title = lastSegment(ms.get(idx).to);
                snap.favorites.add(new Object[]{idx, title + "|" + moved});
            }
        } catch (Exception e) {
            NexLog.survived("capture remembered keys", e);
        }
        return snap;
    }

    private static void captureStore(JSONObject store, List<Mapping> ms, List<Object[]> out)
            throws Exception {
        Iterator<String> it = store.keys();
        while (it.hasNext()) {
            String k = it.next();
            int idx = bestMapping(ms, norm(k));
            if (idx < 0) continue;
            String moved = mapKey(k, ms.get(idx));
            if (moved != null) out.add(new Object[]{idx, moved, store.get(k)});
        }
    }

    /**
     * Apply a captured snapshot after the delete step. onlyIndices
     * says which mappings' sources are really gone (null = all);
     * mappings not listed keep their state on the surviving original
     * untouched. Destination state for applied mappings is replaced
     * deliberately (see class comment); source keys of applied
     * mappings are removed (the delete cleanup already removed
     * history/favourites; track/folder keys are removed here).
     */
    static void applySnapshot(Context ctx, Snapshot snap, java.util.Set<Integer> onlyIndices) {
        if (ctx == null || snap == null || snap.mappings.isEmpty()) return;
        apply(ctx, snap.mappings, snap, onlyIndices);
    }

    // ------------------------------------------------------------ core

    private static List<Mapping> usable(List<Mapping> mappings) {
        List<Mapping> out = new ArrayList<>();
        if (mappings == null) return out;
        for (Mapping m : mappings) {
            if (m == null || m.from.isEmpty() || m.to.isEmpty()) continue;
            if (m.from.equals(m.to)) continue;
            out.add(m);
        }
        return out;
    }

    private static void apply(Context ctx, List<Mapping> ms, Snapshot snap) {
        apply(ctx, ms, snap, null);
    }

    private static void apply(Context ctx, List<Mapping> ms, Snapshot snap,
                              java.util.Set<Integer> onlyIndices) {
        HistoryStore history = new HistoryStore(ctx);
        TrackPrefs tracks = new TrackPrefs(ctx);
        FolderAudioPrefs folderAudio = new FolderAudioPrefs(ctx);
        FolderSubtitlePrefs folderSubs = new FolderSubtitlePrefs(ctx);
        Prefs prefs = new Prefs(ctx);
        // Previous contents, for rollback if a write throws part-way.
        JSONObject oldHistory = null, oldTracks = null, oldFA = null, oldFS = null;
        List<String> oldFavs = null;
        try {
            oldHistory = history.loadCopy();
            oldTracks = tracks.loadCopy();
            oldFA = folderAudio.loadCopy();
            oldFS = folderSubs.loadCopy();
            oldFavs = prefs.favorites();

            JSONObject newHistory = rekey(oldHistory, ms, snap == null ? null : snap.history, onlyIndices);
            JSONObject newTracks = rekey(oldTracks, ms, snap == null ? null : snap.tracks, onlyIndices);
            JSONObject newFA = rekey(oldFA, ms, snap == null ? null : snap.folderAudio, onlyIndices);
            JSONObject newFS = rekey(oldFS, ms, snap == null ? null : snap.folderSubs, onlyIndices);
            List<String> newFavs = rekeyFavorites(oldFavs, ms, snap, onlyIndices);

            // Everything computed — now write, through each store's
            // own save (cap + backup + lock).
            history.replaceAll(newHistory);
            tracks.replaceAll(newTracks);
            folderAudio.replaceAll(newFA);
            folderSubs.replaceAll(newFS);
            if (!newFavs.equals(oldFavs)) prefs.setFavorites(newFavs);
            migrateDiskThumbs(ctx, ms, onlyIndices);
        } catch (Exception e) {
            NexLog.survived("move remembered keys", e);
            // Roll back as far as feasible: previous contents back
            // through the same save paths.
            try { if (oldHistory != null) history.replaceAll(oldHistory); } catch (Exception ignored) {}
            try { if (oldTracks != null) tracks.replaceAll(oldTracks); } catch (Exception ignored) {}
            try { if (oldFA != null) folderAudio.replaceAll(oldFA); } catch (Exception ignored) {}
            try { if (oldFS != null) folderSubs.replaceAll(oldFS); } catch (Exception ignored) {}
            try { if (oldFavs != null) prefs.setFavorites(oldFavs); } catch (Exception ignored) {}
        }
    }

    /**
     * One store, one pass. Without a snapshot (rename): source keys
     * are rekeyed to their destination. With a snapshot (move after
     * delete): source keys of applied mappings are dropped and the
     * captured values written at the destination; unapplied mappings'
     * keys stay exactly as they are. Either way, pre-existing
     * destination state that the moved item replaces is dropped
     * first, so the source state wins deliberately — and when the
     * source had no state, the replaced destination does not keep
     * the old item's resume position.
     */
    private static JSONObject rekey(JSONObject in, List<Mapping> ms, List<Object[]> captured,
                                    java.util.Set<Integer> onlyIndices) throws Exception {
        JSONObject out = new JSONObject();
        Iterator<String> it = in.keys();
        while (it.hasNext()) {
            String k = it.next();
            String nk = norm(k);
            int idx = bestMapping(ms, nk);
            if (idx >= 0 && applied(idx, onlyIndices)) {
                if (captured == null) {
                    String moved = mapKey(k, ms.get(idx));
                    if (moved != null) out.put(moved, in.get(k));
                }
                // With a snapshot the value comes from the capture
                // (the delete cleanup may already have removed it).
                continue;
            }
            if (isReplacedDestination(nk, ms, onlyIndices)) continue;
            out.put(k, in.get(k));
        }
        if (captured != null) {
            for (Object[] row : captured) {
                int idx = (Integer) row[0];
                if (applied(idx, onlyIndices)) out.put((String) row[1], row[2]);
            }
        }
        return out;
    }

    private static List<String> rekeyFavorites(List<String> favs, List<Mapping> ms,
                                               Snapshot snap, java.util.Set<Integer> onlyIndices) {
        List<String> out = new ArrayList<>();
        for (String entry : favs) {
            String uri = Prefs.favoriteUri(entry);
            String nk = norm(uri);
            int idx = bestMapping(ms, nk);
            if (idx >= 0 && applied(idx, onlyIndices)) {
                if (snap == null) {
                    String moved = mapKey(uri, ms.get(idx));
                    if (moved != null) {
                        String title = Prefs.favoriteLabel(entry);
                        if (nk.equals(ms.get(idx).from)) title = lastSegment(ms.get(idx).to);
                        addUnique(out, title + "|" + moved);
                    }
                }
                continue; // snapshot case: re-added from the capture
            }
            if (isReplacedDestination(nk, ms, onlyIndices)) continue;
            addUnique(out, entry);
        }
        if (snap != null) {
            for (Object[] row : snap.favorites) {
                if (applied((Integer) row[0], onlyIndices)) addUnique(out, (String) row[1]);
            }
        }
        return out;
    }

    private static void addUnique(List<String> out, String entry) {
        // One favourite per URI: a merged folder that was already a
        // favourite must not end up pinned twice.
        String uri = Prefs.favoriteUri(entry);
        for (String e : out) if (Prefs.favoriteUri(e).equals(uri)) return;
        out.add(entry);
    }

    private static boolean applied(int idx, java.util.Set<Integer> onlyIndices) {
        return onlyIndices == null || onlyIndices.contains(idx);
    }

    /** Is this key remembered state of a destination item that an
     *  applied mapping replaces? Exact destination key: always.
     *  Under a folder destination: only when the folder replaced the
     *  subtree wholesale (not a merge). */
    private static boolean isReplacedDestination(String nk, List<Mapping> ms,
                                                 java.util.Set<Integer> onlyIndices) {
        for (int i = 0; i < ms.size(); i++) {
            if (!applied(i, onlyIndices)) continue;
            Mapping m = ms.get(i);
            if (nk.equals(m.to)) return true;
            if (m.isFolder && m.replaceSubtree && nk.startsWith(m.to + "/")) return true;
        }
        return false;
    }

    /** Index of the most specific mapping covering nk, or -1. A file
     *  mapping inside a moved folder beats the folder mapping. */
    private static int bestMapping(List<Mapping> ms, String nk) {
        int best = -1, bestLen = -1;
        for (int i = 0; i < ms.size(); i++) {
            Mapping m = ms.get(i);
            boolean hit = nk.equals(m.from)
                    || (m.isFolder && nk.startsWith(m.from + "/"));
            if (hit && m.from.length() > bestLen) { best = i; bestLen = m.from.length(); }
        }
        return best;
    }

    /** New key for k under mapping m, or null when not covered.
     *  Keeps k's own trailing-slash style. */
    private static String mapKey(String k, Mapping m) {
        if (k == null) return null;
        String nk = norm(k);
        String slash = k.endsWith("/") ? "/" : "";
        if (nk.equals(m.from)) return m.to + slash;
        if (m.isFolder && nk.startsWith(m.from + "/")) {
            return m.to + nk.substring(m.from.length()) + slash;
        }
        return null;
    }

    static String norm(String uri) {
        if (uri == null) return "";
        String u = uri.startsWith("smb://") ? SmbClient.stripCredentials(uri) : uri;
        while (u.length() > 1 && u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u;
    }

    private static String lastSegment(String u) {
        int i = u.lastIndexOf('/');
        String s = i >= 0 ? u.substring(i + 1) : u;
        // Percent-decode only — URLDecoder would turn a literal '+'
        // in the folder name into a space.
        return android.net.Uri.decode(s);
    }

    /**
     * URI-keyed disk thumbnail cache: ThumbnailLoader names each
     * cached frame md5(uri)+"."+host-tag+".jpg" (plus a ".res"
     * resolution sidecar) under cache/thumbs_v11. For exact file mappings the frame can
     * simply be renamed to the new URI's name, so the moved file
     * keeps its thumbnail and resolution badge. (The in-memory
     * caches in ThumbnailLoader/MediaAdapter are per-instance and
     * cannot be reached from here — see the report for that patch;
     * they only cost a re-thumbnail/re-count, never wrong state,
     * because the old URI no longer lists.)
     */
    private static void migrateDiskThumbs(Context ctx, List<Mapping> ms,
                                          java.util.Set<Integer> onlyIndices) {
        try {
            File dir = new File(ctx.getCacheDir(), ThumbnailLoader.DISK_DIR);
            if (!dir.isDirectory()) return;
            for (int i = 0; i < ms.size(); i++) {
                Mapping m = ms.get(i);
                if (m.isFolder || !applied(i, onlyIndices)) continue;
                renameThumb(dir, m.from, m.to);
            }
        } catch (Exception ignored) {}
    }

    private static void renameThumb(File dir, String fromUri, String toUri) {
        // 4.5.0: names carry the host tag, so a move across hosts
        // re-tags the frame to its new host as well.
        String a = ThumbnailLoader.diskFileName(fromUri);
        String b = ThumbnailLoader.diskFileName(toUri);
        if (a.equals(b)) return;
        // The destination file was replaced: its old frame/badge go.
        new File(dir, b).delete();
        new File(dir, b + ".res").delete();
        new File(dir, a).renameTo(new File(dir, b));
        new File(dir, a + ".res").renameTo(new File(dir, b + ".res"));
    }

}
