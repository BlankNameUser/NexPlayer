package neel.nex.player;

import android.app.AlertDialog;
import android.view.View;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** v4.0: the playback half of the old god BrowserActivity — tapping
 *  a row (open / play / install), the Last-played / Up-next chip,
 *  and the Up-next offer after the player closes. The activity
 *  owns the mode/URI/credentials and the sign-in dialogs; this
 *  class owns what a tap DOES and what the player-return state
 *  is. Moved verbatim from BrowserActivity — same behaviour, only
 *  the home changed. The Up-next offer still appears ONLY when
 *  the episode genuinely ended (HistoryStore.isWatched); an
 *  intentional Back mid-episode returns quietly. */
/** Chunk of PlaybackLauncher — split for size only; behavior identical to the
 *  original single file. See PlaybackLauncher for the assembled class. */
abstract class PlaybackNextChunk extends PlaybackClickChunk {
    protected PlaybackNextChunk(BrowserActivity activity) { super(activity); }
    static MediaItem nextVideoAfter(List<MediaItem> items, MediaItem item) {
        if (items == null || item == null || item.uri == null) return null;
        String parent = parentKey(item.uri);
        List<MediaItem> videos = new ArrayList<>();
        for (MediaItem it : items) {
            if (it.isDirectory || !it.isVideo() || it.uri == null) continue;
            // 5.3: a module listing (DLNA) is one folder whatever its
            // links look like (Windows puts each file under its own id).
            boolean sameFolder = item.sourceModuleId != null
                    ? item.sourceModuleId.equals(it.sourceModuleId)
                    : parentKey(it.uri).equals(parent);
            if (sameFolder) videos.add(it);
        }
        java.util.Collections.sort(videos, new java.util.Comparator<MediaItem>() {
            @Override public int compare(MediaItem a, MediaItem b) {
                return ItemSource.naturalCompare(a.name, b.name);
            }
        });
        for (int i = 0; i < videos.size(); i++) {
            if (item.uri.equals(videos.get(i).uri)) {
                return i + 1 < videos.size() ? videos.get(i + 1) : null;
            }
        }
        return null;
    }

    /** Folder identity of a video URI/path (credentials stripped for
     *  SMB), for the same-folder test above. */
    protected static String parentKey(String uri) {
        String u = uri.startsWith("smb://") ? SmbClient.stripCredentials(uri) : uri;
        int slash = u.lastIndexOf('/');
        return slash >= 0 ? u.substring(0, slash + 1) : u;
    }

    /** v1-tv3: show the "Last played" chip when this folder
     *  has a last-played episode, hide it otherwise. v1.3: when the
     *  last-played episode is WATCHED, the chip points at the NEXT
     *  episode instead and says "Up next" — tapping it plays that
     *  next episode. When the last episode was only stopped part-way
     *  (not watched), the chip keeps saying "Last played" and resumes
     *  it. When the watched episode is the last one in the folder
     *  there is no next episode, so the chip stays "Last played" on
     *  it. v2.1-phone: the chip view now exists in the phone layout
     *  too (44dp, 14sp), so this works on phone as well as TV. */
    void updateLastPlayedChip() {
        // v2.4-phone: the picker is not a media folder — never
        // show the Last-played chip there.
        if (activity.pickMode) {
            if (lastPlayedChip != null) lastPlayedChip.setVisibility(View.GONE);
            return;
        }
        if (lastPlayedChip == null) return;
        MediaItem last = activity.history.lastPlayed(activity.adapter.getItems());
        if (last == null) {
            lastPlayedItem = null;
            lastPlayedChip.setVisibility(View.GONE);
            return;
        }
        MediaItem target = last;
        boolean upNext = false;
        if (activity.history.isWatched(last.uri)) {
            MediaItem next = nextVideoAfter(activity.adapter.getItems(), last);
            if (next != null) {
                target = next;
                upNext = true;
            }
        }
        lastPlayedItem = target;
        TextView prefix = activity.findViewById(R.id.lastPlayedLabel);
        if (prefix != null) {
            // 4.1: "Up next · S01E05" (design §4.5).
            prefix.setText(activity.getString(upNext ? R.string.up_next_title
                    : R.string.chip_last_played) + " \u00B7");
        }
        lastPlayedChip.setContentDescription(activity.getString(upNext
                ? R.string.chip_up_next_desc : R.string.chip_last_played_desc));
        TextView label = activity.findViewById(R.id.lastPlayedText);
        if (label != null) label.setText(lastPlayedLabel(target));
        lastPlayedChip.setVisibility(View.VISIBLE);
    }

    /** Chip label: short name + the episode token, so the episode
     *  number is always visible ("Example Show S01E06"). shortName()
     *  alone drops the episode token; humanizedName() keeps the whole
     *  release string. Movies (no episode token) show just the short
     *  name. */
    /** 4.1: "Severance · 1080p" — the folder name, plus the
     *  resolution once the thumbnail has been read. */
    protected String subLineFor(MediaItem item) {
        // 5.3: a module item's link folder is a server id, not a name:
        // the player's sub line is the folder being browsed.
        if (item.sourceModuleId != null) {
            CharSequence t = ((android.widget.TextView) activity.findViewById(R.id.tvTitle)).getText();
            return t == null ? "" : t.toString();
        }
        String folder = "";
        String parent = FileOps.parentOf(item);
        String p = parent.endsWith("/") ? parent.substring(0, parent.length() - 1) : parent;
        int slash = p.lastIndexOf('/');
        folder = slash >= 0 ? p.substring(slash + 1) : p;
        try { folder = java.net.URLDecoder.decode(folder.replace("+", "%2B"), "UTF-8"); } catch (Exception ignored) {}
        String res = activity.thumbs != null ? activity.thumbs.resolutionFor(item.uri) : null;
        if (res == null) return folder;
        return folder.isEmpty() ? res : folder + " \u00B7 " + res;
    }

    protected static String lastPlayedLabel(MediaItem item) {
        String shortName = MediaItem.shortName(item.name);
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?i)\\bS\\d+E\\d+\\b|\\bE\\d+\\b")
                .matcher(item.humanizedName());
        if (m.find()) {
            String ep = m.group().toUpperCase(java.util.Locale.US);
            if (!shortName.toUpperCase(java.util.Locale.US).contains(ep)) {
                return shortName + " " + ep;
            }
        }
        return shortName;
    }

    /** v1.3: "Up next" offer after the player closes.
     *  Runs on the UI thread, once per return, after the folder list
     *  has reloaded (so the order is the folder's real order). The
     *  next episode is the next VIDEO in this folder's existing order
     *  after the one just played — same folder only, never another
     *  folder, and never an APK / audio / subfolder. No next video
     *  (last episode, or a one-video folder) -> no offer at all.
     *  The flag is cleared here whatever happens, so a second load
     *  (rotation, coming back from a subfolder) never re-shows it.
     *  v2.1-phone: the TV-only gate is gone — the phone shows the
     *  same offer (touch-friendly AlertDialog); the dialog's sizes
     *  are scaled down on phone in showUpNextDialog(). */
}
