package neel.nex.player;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.animation.Animation;
import android.view.animation.LinearInterpolator;
import android.view.animation.RotateAnimation;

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
public class HomeActivity extends HomeContinueChunk {
    @Override protected HomeActivity selfHomeActivity() { return this; }
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ModuleAppEvents.appStarted(this);
        setContentView(R.layout.activity_home);
        UpdatesMovedNote.maybeShow(this);
        prefs = new Prefs(this);
        history = new HistoryStore(this);
        thumbs = new ThumbnailLoader(this);
        tvRefreshStatus = findViewById(R.id.tvRefreshStatus);
        btnRefresh = findViewById(R.id.btnRefresh);
        btnSearch = findViewById(R.id.btnHomeSearch);

        setTile(R.id.btnInternal, R.drawable.ic_storage, R.string.browse_internal,
                getString(R.string.browse_internal_sub));
        setTile(R.id.btnLocal, R.drawable.ic_server, R.string.browse_local,
                getString(R.string.browse_local_sub_short));
        setTile(R.id.btnUsb, R.drawable.ic_usb, R.string.browse_usb,
                getString(R.string.browse_usb_sub));
        setTile(R.id.btnAddServer, R.drawable.ic_add, R.string.browse_add_server,
                getString(R.string.browse_add_server_sub));

        findViewById(R.id.btnInternal).setOnClickListener(v -> openInternal());
        findViewById(R.id.btnLocal).setOnClickListener(v -> openLocal());
        findViewById(R.id.btnUsb).setOnClickListener(v -> openUsb());
        findViewById(R.id.btnAddServer).setOnClickListener(v ->
                startActivity(new Intent(HomeActivity.this, SmbSetupActivity.class)));
        findViewById(R.id.tvFavHeading).setOnClickListener(v -> openFavoriteCard());
        findViewById(R.id.favSeeAll).setOnClickListener(v -> openFavoriteCard());
        findViewById(R.id.recentAll).setOnClickListener(v -> openAllVideos());
        btnSearch.setOnClickListener(v -> openAllVideos());
        btnRefresh.setOnClickListener(v -> {
            shownFavEntries = null;
            shownContinueKey = null;
            loadFavorites();
            loadContinue();
            startRefreshFeedback();
            scanVideos(true);
        });
        // 4.1.3: no fading edges / overscroll glow on Home either —
        // cards clip cleanly at the scroll bounds above the pill;
        // clipToPadding=false + bottom padding lets the last card
        // scroll fully clear (see activity_home.xml).
        View homeScroll = findViewById(R.id.homeScroll);
        if (homeScroll != null) {
            homeScroll.setVerticalFadingEdgeEnabled(false);
            homeScroll.setHorizontalFadingEdgeEnabled(false);
            homeScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        }
        // 4.1.4: header Search/Refresh state, instant on first
        // apply (before first draw, so no flash of Search when the
        // Videos tab is hidden).
        applyVideosTabUi(false);
        // Generic module Home slot beside Refresh (5.4.9):
        // shown only while a home-actions module is installed
        // with its feature on; refreshed again on resume.
        HomeModuleSlots.refresh(this,
                findViewById(R.id.btnHomeModuleAction));
        BottomNav.attach(this, BottomNav.HOME);
        loadFavorites();
        scanVideos(false);
    }

    @Override protected void onResume() {
        super.onResume();
        // 4.1.1: re-attach so returning here jelly-slides too
        // (attach is idempotent).
        BottomNav.attach(this, BottomNav.HOME);
        // 4.1.4: the Videos-tab toggle may have changed in Settings:
        // Search fades/scales out (or in) while Refresh glides into
        // (or out of) its place. No-op when nothing changed.
        applyVideosTabUi(true);
        HomeModuleSlots.refresh(this,
                findViewById(R.id.btnHomeModuleAction));
        loadFavorites();
        loadContinue();
        // 4.1: the "Recently added on Home" toggle may have changed in Settings.
        if (lastRecent != null) showRecent(lastRecent);
        // v3.4: the hidden-folders setting changed in Settings: rescan.
        if (countedWithNomedia != null && countedWithNomedia != prefs.showNomediaVideos()) {
            scanVideos(false);
        }
        // 4.5.2: privacy toggle changed in Settings: rescan so
        // Recently added / counts match it immediately.
        if (countedWithPrivacy != null && countedWithPrivacy != prefs.hiddenFoldersPrivate()) {
            scanVideos(false);
        }
        refreshUsbCard(UsbStorageMonitor.listVolumes(this));
        usbReceiver = UsbStorageMonitor.register(this, new UsbStorageMonitor.Listener() {
            @Override public void onVolumesChanged(List<UsbStorageMonitor.UsbVolume> volumes) {
                refreshUsbCard(volumes);
            }
        });
    }

    @Override protected void onPause() {
        super.onPause();
        UsbStorageMonitor.unregister(this, usbReceiver);
        usbReceiver = null;
    }

    @Override protected void onDestroy() {
        if (searchAnimator != null) {
            searchAnimator.cancel();
            searchAnimator = null;
        }
        super.onDestroy();
    }

    // ---- Refresh ------------------------------------------------------------

    /** Spin the refresh icon (and block double taps) while rescanning. */
    protected void startRefreshFeedback() {
        if (btnRefresh == null) return;
        btnRefresh.setEnabled(false);
        RotateAnimation spin = new RotateAnimation(0f, 360f,
                Animation.RELATIVE_TO_SELF, 0.5f, Animation.RELATIVE_TO_SELF, 0.5f);
        spin.setDuration(1000);
        spin.setRepeatCount(Animation.INFINITE);
        spin.setInterpolator(new LinearInterpolator());
        btnRefresh.startAnimation(spin);
    }

    protected void finishRefreshFeedback(int count) {
        if (btnRefresh != null) {
            btnRefresh.clearAnimation();
            btnRefresh.setEnabled(true);
        }
        if (tvRefreshStatus != null) {
            tvRefreshStatus.setText(getString(R.string.home_updated, count));
            tvRefreshStatus.setVisibility(View.VISIBLE);
        }
    }

    /** Scan every video on the phone (background thread) and fill
     *  Recently added with the three newest. */
}
