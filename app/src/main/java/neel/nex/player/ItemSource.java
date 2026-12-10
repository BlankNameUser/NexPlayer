package neel.nex.player;

import android.content.Context;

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

    /** The items for the activity's current mode/URI. Runs off the
     *  UI thread (see BrowserActivity.load) — it does network and
     *  disk I/O. */
    List<MediaItem> loadItems() {
        List<MediaItem> out = new ArrayList<>();
        // v2.4-phone: pick-mode root — the three storages a copy
        // can go to (Internal / Local Network / USB, only when a
        // drive is attached). Shown instead of a real listing.
        if (activity.pickMode && activity.pickRoot) {
            out.add(new MediaItem("Internal storage", "nexplayer://root-internal", true, false, 0));
            out.add(new MediaItem("Local Network", "nexplayer://root-local", true, true, 0));
            List<UsbStorageMonitor.UsbVolume> vols = UsbStorageMonitor.listVolumes(activity);
            if (vols != null && !vols.isEmpty()) {
                out.add(new MediaItem("USB storage", "nexplayer://root-usb", true, false, 0));
            }
            return out;
        }
        // v2.4-phone: pick-mode USB volume list — one row per
        // attached drive (tap one to enter it as a local folder).
        if (activity.pickMode && activity.pickUsbList) {
            List<UsbStorageMonitor.UsbVolume> vols = UsbStorageMonitor.listVolumes(activity);
            if (vols != null) {
                for (UsbStorageMonitor.UsbVolume v : vols) {
                    out.add(new MediaItem(v.label, v.path, true, false, 0));
                }
            }
            return out;
        }
        if (activity.mode == BrowserActivity.MODE_LOCAL && !activity.showingShares) {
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
            return out;
        }
        if (activity.mode == BrowserActivity.MODE_SMB) {
            // libVLC first (same engine as stock VLC), JCIFS fallback.
            // A server-root URI (smb://host/) returns its shares here.
            out.addAll(activity.smb.listFiles(activity, activity.currentUri,
                    activity.smbUser, activity.smbPass));
        } else if (activity.mode == BrowserActivity.MODE_ALL_VIDEOS) {
            // v2.5.8-phone: the flat All Videos list — one list,
            // most recent first. v3.4: read from Android's media
            // catalogue (VideoIndex) instead of a depth-4 walk.
            out.addAll(VideoIndex.allVideos(activity));
        } else {
            File dir = new File(activity.currentUri == null ? "/" : activity.currentUri);
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.getName().startsWith(".")) continue;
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
        if (activity.mode != BrowserActivity.MODE_ALL_VIDEOS) sortItems(out);
        return out;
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
                long na = Long.parseLong(a.substring(si, i));
                long nb = Long.parseLong(b.substring(sj, j));
                if (na != nb) return Long.compare(na, nb);
            } else {
                if (ca != cb) return Character.toLowerCase(ca) - Character.toLowerCase(cb);
                i++;
                j++;
            }
        }
        return (a.length() - i) - (b.length() - j);
    }
}
