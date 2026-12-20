package neel.nex.player;


import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** v4.0: the listing half of the old god BrowserActivity — one small
 *  class per listing mode, so another dev can change how a mode
 *  lists without touching the activity, the selection, the search
 *  or the playback. The activity owns the mode/URI/credentials and
 *  just asks this class for the items; this class never touches a
 *  View, the adapter or the history. Moved verbatim from
 *  BrowserActivity.loadItems() — same behaviour, only the home
 *  changed. */
final class ItemSource {
    private final BrowserActivity activity;

    ItemSource(BrowserActivity activity) {
        this.activity = activity;
    }

    /** The items for one listing. Runs off the UI thread (see
     *  BrowserActivity.load) — it does network and disk I/O. Every
     *  input is a snapshot taken on the UI thread when the load was
     *  started: reading the activity's live fields from here raced
     *  with navigation (a slow listing could list the NEXT folder
     *  and show it under the previous title). */
    List<MediaItem> loadItems(int mode, String uri, String user, String pass,
                              boolean pickMode, boolean pickRoot, boolean pickUsbList,
                              boolean showingShares, List<MediaItem> moduleRows) {
        List<MediaItem> all = loadAll(mode, uri, user, pass, pickMode, pickRoot,
                pickUsbList, showingShares, moduleRows);
        // 5.1: switched-on NexModuleBrowser modules may hide entries
        // or label them (privacy, metadata, duplicates). Share and
        // server lists are host navigation, not folder content.
        if (!showingShares && mode != BrowserActivity.MODE_MODULE) all = applyModules(all);
        // 4.1 Phase 4: the Copy/Move picker lists folders only
        // (design §4.13) — a file can't be a destination.
        if (!pickMode) return all;
        List<MediaItem> dirs = new ArrayList<>();
        for (MediaItem it : all) if (it.isDirectory) dirs.add(it);
        return dirs;
    }

    private List<MediaItem> applyModules(List<MediaItem> items) {
        if (!new Prefs(activity).modulesTabShown()) return items;
        List<BrowserModuleFilter.Entry> entries = new ArrayList<>();
        for (ModuleLoader.Loaded l : ModuleLoader.installed(activity)) {
            // Needs the "listing" disclosure: it sees every file name.
            if (l.module instanceof neel.nex.player.modules.host.NexModuleBrowser
                    && l.manifest.permissions.contains("listing"))
                entries.add(new BrowserModuleFilter.Entry(l.manifest.id,
                        (neel.nex.player.modules.host.NexModuleBrowser) l.module));
        }
        return BrowserModuleFilter.apply(items, entries,
                (moduleId, featureId) -> ModuleFeatureStore.enabled(activity, moduleId, featureId));
    }

    private List<MediaItem> loadAll(int mode, String currentUri, String smbUser,
                                    String smbPass, boolean pickMode, boolean pickRoot,
                                    boolean pickUsbList, boolean showingShares,
                                    List<MediaItem> moduleRows) {
        List<MediaItem> out = new ArrayList<>();
        // 5.3: a network-source module's folder (DLNA): the module
        // lists it through the host's LAN calls; nothing SMB here.
        if (mode == BrowserActivity.MODE_MODULE) {
            out.addAll(NetworkSourceSlots.listBlocking(activity, activity.sourceModuleId,
                    currentUri, LanMedia.LIST_TIMEOUT_MS + 1000));
            sortItems(out, clampSort(new Prefs(activity).folderSort()));
            return out;
        }
        // v2.4-phone: pick-mode root — the three storages a copy
        // can go to (Internal / Local Network / USB, only when a
        // drive is attached). Shown instead of a real listing.
        if (pickMode && pickRoot) {
            out.add(new MediaItem(activity.getString(R.string.pick_root_internal), "nexplayer://root-internal", true, false, 0));
            out.add(new MediaItem(activity.getString(R.string.pick_root_local), "nexplayer://root-local", true, true, 0));
            List<UsbStorageMonitor.UsbVolume> vols = UsbStorageMonitor.listVolumes(activity);
            if (vols != null && !vols.isEmpty()) {
                out.add(new MediaItem(activity.getString(R.string.pick_root_usb), "nexplayer://root-usb", true, false, 0));
            }
            return out;
        }
        // v2.4-phone: pick-mode USB volume list — one row per
        // attached drive (tap one to enter it as a local folder).
        if (pickMode && pickUsbList) {
            List<UsbStorageMonitor.UsbVolume> vols = UsbStorageMonitor.listVolumes(activity);
            if (vols != null) {
                for (UsbStorageMonitor.UsbVolume v : vols) {
                    out.add(new MediaItem(v.label, v.path, true, false, 0));
                }
            }
            return out;
        }
        if (mode == BrowserActivity.MODE_LOCAL && !showingShares) {
            // v3.3-phone: NO "Scan network for servers" row any more
            // — port of the TV 3.0.1 removal. The "Add a new server"
            // card on Home already opens SmbSetupActivity, which
            // scans and saves the server. This list is now just the
            // saved servers. Scan discovery itself is untouched.
            for (String host : new Prefs(activity).savedHosts()) {
                // v3: show the hostname the server emits (a Windows PC /
                // the home router), not a bare IP, when one is known.
                String label = SmbClient.displayNameFor(host);
                if (!label.equals(host)) label = label + " (" + host + ")";
                out.add(new MediaItem(label, "smb://" + host + "/", true, true, 0));
            }
            // 5.3: rows from network-source modules (DLNA servers),
            // read on the UI thread before this listing started.
            if (moduleRows != null) out.addAll(moduleRows);
            return out;
        }
        // 4.1 bug 2: the "Show hidden media folders" setting governs
        // dot-names everywhere, not just .nomedia in All videos. Off
        // (default): dot folders/files are hidden, as before. On:
        // they list like anything else. (.nomedia itself is never a
        // media file, so it never shows either way.)
        boolean showHidden = new Prefs(activity).showNomediaVideos();
        if (mode == BrowserActivity.MODE_SMB) {
            // libVLC first (same engine as stock VLC), JCIFS fallback.
            // A server-root URI (smb://host/) returns its shares here.
            for (MediaItem it : activity.smb.listFiles(activity, currentUri, smbUser, smbPass)) {
                if (!showHidden && it.name != null && it.name.startsWith(".")) continue;
                out.add(it);
            }
        } else if (mode == BrowserActivity.MODE_ALL_VIDEOS) {
            // v2.5.8-phone: the flat All Videos list — one list,
            // most recent first. v3.4: read from Android's media
            // catalogue (VideoIndex) instead of a depth-4 walk.
            out.addAll(VideoIndex.allVideos(activity));
        } else {
            File dir = new File(currentUri == null ? "/" : currentUri);
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (!showHidden && f.getName().startsWith(".")) continue;
                    boolean isDir = f.isDirectory();
                    MediaItem m = new MediaItem(f.getName(), f.getAbsolutePath(), isDir, false, isDir ? 0 : f.length());
                    // v2.0: .apk files are listed in local folders too
                    // (internal storage AND USB volumes) so they can be
                    // installed with the v1.2 flow — tapping one never
                    // plays it (see onItemClick).
                    if (isDir || m.isMedia() || m.isApk()) out.add(m);
                }
            }
        }
        // v2.5.8-phone: All Videos keeps its own order (most
        // recent first) — the folder sort (folders first, then
        // natural name order) would destroy it.
        // 4.1 R4: the folder sort must not scramble lists that are
        // not folders — the picker's destination list and a server's
        // share list always read in natural name order, whatever
        // sort the last media folder used.
        if (mode != BrowserActivity.MODE_ALL_VIDEOS) {
            boolean plainName = pickMode
                    || (mode == BrowserActivity.MODE_SMB && SmbClient.isServerRoot(currentUri));
            sortItems(out, plainName ? SORT_NAME
                    : clampSort(new Prefs(activity).folderSort()));
        }
        return out;
    }

    /** 4.1: folder sort orders (Sort button, design §4.5). Folders
     *  always stay above files. "Newest" uses the file date, which
     *  only local folders have; network folders fall back to name. */
    static final int SORT_NAME = 0, SORT_NAME_DESC = 1, SORT_NEWEST = 2, SORT_OLDEST = 3, SORT_LARGEST = 4;
    static final int[] SORT_LABELS = {R.string.sort_name_az, R.string.sort_name_za,
            R.string.sort_newest, R.string.sort_oldest, R.string.sort_largest};
    /** Short labels for the portrait sort button (bug 14). */
    static final int[] SORT_LABELS_SHORT = {R.string.sort_name_az_short,
            R.string.sort_name_za_short, R.string.sort_newest_short,
            R.string.sort_oldest_short, R.string.sort_largest_short};

    /** 4.1 R4: a stored sort value outside the known range (older
     *  build, restored backup) must never crash the label lookup. */
    static int clampSort(int order) {
        return order < 0 || order >= SORT_LABELS.length ? SORT_NAME : order;
    }

    /** Re-sort in place. Runs on a background thread for the date
     *  orders (one lastModified per file, read once). */
    static void sortItems(List<MediaItem> items, int orderIn) {
        final int order = clampSort(orderIn);
        if (order == SORT_NAME) { sortItems(items); return; }
        final java.util.Map<String, Long> dates = new java.util.HashMap<>();
        if (order == SORT_NEWEST || order == SORT_OLDEST) {
            for (MediaItem m : items) {
                if (m.uri != null && !m.isSmb) dates.put(m.uri, new java.io.File(m.uri).lastModified());
            }
        }
        Collections.sort(items, new Comparator<MediaItem>() {
            @Override public int compare(MediaItem a, MediaItem b) {
                if (a.isDirectory != b.isDirectory) return a.isDirectory ? -1 : 1;
                int c = 0;
                switch (order) {
                    case SORT_NAME_DESC: return naturalCompare(b.name, a.name);
                    case SORT_LARGEST: c = Long.compare(b.size, a.size); break;
                    case SORT_NEWEST: case SORT_OLDEST: {
                        Long da = dates.get(a.uri), db = dates.get(b.uri);
                        c = Long.compare(db == null ? 0 : db, da == null ? 0 : da);
                        if (order == SORT_OLDEST) c = -c;
                        break;
                    }
                }
                return c != 0 ? c : naturalCompare(a.name, b.name);
            }
        });
    }

    /** Folders first, then files — both in natural (episode-aware) order. */
    static void sortItems(List<MediaItem> items) {
        Collections.sort(items, new Comparator<MediaItem>() {
            @Override public int compare(MediaItem a, MediaItem b) {
                if (a.isDirectory != b.isDirectory) return a.isDirectory ? -1 : 1;
                return naturalCompare(a.name, b.name);
            }
        });
    }

    /** Compare strings with digit runs compared numerically (E2 < E10). */
    static int naturalCompare(String a, String b) {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            char ca = a.charAt(i), cb = b.charAt(j);
            if (Character.isDigit(ca) && Character.isDigit(cb)) {
                int si = i, sj = j;
                while (i < a.length() && Character.isDigit(a.charAt(i))) i++;
                while (j < b.length() && Character.isDigit(b.charAt(j))) j++;
                // Numeric compare without parseLong: skip leading
                // zeros, longer run wins, then lexicographic. Same
                // order as before, no substring/parse allocation per
                // comparison (sorting a big folder does thousands),
                // and no overflow on very long digit runs.
                while (si < i - 1 && a.charAt(si) == '0') si++;
                while (sj < j - 1 && b.charAt(sj) == '0') sj++;
                int la = i - si, lb = j - sj;
                if (la != lb) return la < lb ? -1 : 1;
                for (int k = 0; k < la; k++) {
                    char da = a.charAt(si + k), db = b.charAt(sj + k);
                    if (da != db) return da < db ? -1 : 1;
                }
            } else {
                if (ca != cb) return Character.toLowerCase(ca) - Character.toLowerCase(cb);
                i++;
                j++;
            }
        }
        return (a.length() - i) - (b.length() - j);
    }
}
