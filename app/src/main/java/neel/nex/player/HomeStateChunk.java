package neel.nex.player;

import android.content.BroadcastReceiver;
import android.widget.ImageButton;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Home — 4.1 redesign (docs/DESIGN_SPEC.md §4.4).
 *
 * Sections, top to bottom:
 *  - Header: Refresh (rescans videos) and Search (opens All videos).
 *    4.1.4: with the Videos tab hidden in Settings, Search (and the
 *    Recently added "All videos" link) hide too and Refresh glides
 *    into Search's place; re-enabling glides everything back.
 *  - Continue watching: the most recently played part-watched video
 *    (HistoryStore.latestInProgress). Tapping it opens the video's
 *    folder and plays it there (BrowserActivity.EXTRA_PLAY_URI), so
 *    subtitles, track memory and Up next all behave as usual.
 *  - Favorite: the first two pinned folders as equal cards; "See all"
 *    (and the heading) open the full picker when there are more.
 *  - Browsing: Internal memory, Local Network, USB storage (dimmed
 *    "Not connected" with no drive) and Add server, two columns.
 *  - Recently added: the three newest videos on this phone (the same
 *    MediaStore index All videos uses) + an "All videos" link.
 *  - Bottom tab bar, Home active. Settings and About live under the
 *    Settings tab now.
 * Sections with nothing to show are hidden.
 */
/** Chunk of HomeActivity — split for size only; behavior identical to the
 *  original single file. See HomeActivity for the assembled class. */
abstract class HomeStateChunk extends ThemedActivity {
    protected abstract HomeActivity selfHomeActivity();
    protected Prefs prefs;
    protected HistoryStore history;
    protected ThumbnailLoader thumbs;
    protected TextView tvRefreshStatus;
    protected ImageButton btnRefresh;
    protected ImageButton btnSearch;
    /** 4.1.4: Videos-tab state currently applied to the header
     *  (null = not applied yet, first apply is instant pre-draw). */
    protected Boolean appliedVideosShown = null;
    /** Search presence 0..1 while it fades/scales in or out and
     *  Refresh glides between its two resting places. */
    protected float searchFraction = 1f;
    protected android.animation.ValueAnimator searchAnimator;
    /** Pinned folders as "label|uri" entries, in Prefs order. */
    protected final List<String> favEntries = new ArrayList<>();
    /** v2.1-phone: live USB volumes for the USB storage tile. */
    protected BroadcastReceiver usbReceiver;
    protected List<UsbStorageMonitor.UsbVolume> usbVolumes = new ArrayList<>();
    /** v3.4: the .nomedia setting the last scan used (null = none yet). */
    protected Boolean countedWithNomedia = null;
    /** 4.5.2: the hidden-folder privacy setting the last scan used. */
    protected Boolean countedWithPrivacy = null;
    /** 4.1 perf/R12k: signatures of what is already on screen, so
     *  onResume does not rebuild rows / reload thumbnails / respawn
     *  count threads when nothing changed. Refresh forces a rebuild. */
    protected List<String> shownFavEntries = null;
    protected String shownContinueKey = null;
    protected List<String> shownRecentUris = null;
    protected boolean shownRecentEnabled = false;
    /** SMB continue-watching existence cache: uri -> {exists?1:0, atMs}.
     *  -1 = check failed (unknown; keep showing, retry later). */
    /** 4.5.0: static so forgetting a server / clearing cache can
     *  really drop these (they were per-instance and unreachable
     *  from the forget path). Entries still carry their timestamp
     *  and expire exactly as before. */
    protected static final java.util.Map<String, long[]> smbExistsCache =
            new java.util.concurrent.ConcurrentHashMap<>();
    protected static final java.util.Set<String> smbChecking = java.util.Collections.newSetFromMap(
            new java.util.concurrent.ConcurrentHashMap<String, Boolean>());

    /** 4.5.0: forget a server — its Continue-watching existence
     *  results go with everything else (see DataWipe). */
    static void purgeHosts(java.util.Set<String> normalizedHosts) {
        for (String uri : smbExistsCache.keySet()) {
            if (DataWipe.keyMatchesHosts(uri, normalizedHosts)) {
                smbExistsCache.remove(uri);
            }
        }
        for (String uri : smbChecking) {
            if (DataWipe.keyMatchesHosts(uri, normalizedHosts)) {
                smbChecking.remove(uri);
            }
        }
    }

    /** Cap the static existence cache: sweep expired past 512
     *  entries, clear past 1000 (checks simply re-run). */
    protected static void putSmbExists(String uri, long result) {
        smbExistsCache.put(uri, new long[]{result, System.currentTimeMillis()});
        if (smbExistsCache.size() <= 512) return;
        long now = System.currentTimeMillis();
        for (java.util.Map.Entry<String, long[]> e : smbExistsCache.entrySet()) {
            long ttl = e.getValue()[0] < 0 ? 60 * 1000L : 5 * 60 * 1000L;
            if (now - e.getValue()[1] >= ttl) smbExistsCache.remove(e.getKey());
        }
        if (smbExistsCache.size() > 1000) smbExistsCache.clear();
    }

    /** 4.5.0: Settings > Clear cache — existence-check memory. */
    static void clearMemoryCaches() {
        smbExistsCache.clear();
        smbChecking.clear();
    }
    /** Parsed continue candidates, keyed by the raw history string
     *  they came from (re-parsing up to 1,000 entries on every
     *  resume would be its own jank). */
    protected String candidatesRaw = null;
    protected List<Object[]> candidatesCache = null;
}
