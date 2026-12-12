package neel.nex.player;

import android.content.BroadcastReceiver;
import android.content.Intent;
import android.os.Bundle;
import android.os.Environment;
import android.view.LayoutInflater;
import android.view.View;
import android.view.animation.Animation;
import android.view.animation.LinearInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.RotateAnimation;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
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
public class HomeActivity extends ThemedActivity {
    private Prefs prefs;
    private HistoryStore history;
    private ThumbnailLoader thumbs;
    private TextView tvRefreshStatus;
    private ImageButton btnRefresh;
    private ImageButton btnSearch;
    /** 4.1.4: Videos-tab state currently applied to the header
     *  (null = not applied yet, first apply is instant pre-draw). */
    private Boolean appliedVideosShown = null;
    /** Search presence 0..1 while it fades/scales in or out and
     *  Refresh glides between its two resting places. */
    private float searchFraction = 1f;
    private android.animation.ValueAnimator searchAnimator;
    /** Pinned folders as "label|uri" entries, in Prefs order. */
    private final List<String> favEntries = new ArrayList<>();
    /** v2.1-phone: live USB volumes for the USB storage tile. */
    private BroadcastReceiver usbReceiver;
    private List<UsbStorageMonitor.UsbVolume> usbVolumes = new ArrayList<>();
    /** v3.4: the .nomedia setting the last scan used (null = none yet). */
    private Boolean countedWithNomedia = null;
    /** 4.1 perf/R12k: signatures of what is already on screen, so
     *  onResume does not rebuild rows / reload thumbnails / respawn
     *  count threads when nothing changed. Refresh forces a rebuild. */
    private List<String> shownFavEntries = null;
    private String shownContinueKey = null;
    private List<String> shownRecentUris = null;
    private boolean shownRecentEnabled = false;
    /** SMB continue-watching existence cache: uri -> {exists?1:0, atMs}.
     *  -1 = check failed (unknown; keep showing, retry later). */
    /** 4.5.0: static so forgetting a server / clearing cache can
     *  really drop these (they were per-instance and unreachable
     *  from the forget path). Entries still carry their timestamp
     *  and expire exactly as before. */
    private static final java.util.Map<String, long[]> smbExistsCache =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Set<String> smbChecking = java.util.Collections.newSetFromMap(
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

    /** 4.5.0: Settings > Clear cache — existence-check memory. */
    static void clearMemoryCaches() {
        smbExistsCache.clear();
        smbChecking.clear();
    }
    /** Parsed continue candidates, keyed by the raw history string
     *  they came from (re-parsing up to 1,000 entries on every
     *  resume would be its own jank). */
    private String candidatesRaw = null;
    private List<Object[]> candidatesCache = null;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_home);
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
        loadFavorites();
        loadContinue();
        // 4.1: the "Recently added on Home" toggle may have changed in Settings.
        if (lastRecent != null) showRecent(lastRecent);
        // v3.4: the hidden-folders setting changed in Settings: rescan.
        if (countedWithNomedia != null && countedWithNomedia != prefs.showNomediaVideos()) {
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

    // ---- Refresh ------------------------------------------------------------

    /** Spin the refresh icon (and block double taps) while rescanning. */
    private void startRefreshFeedback() {
        if (btnRefresh == null) return;
        btnRefresh.setEnabled(false);
        RotateAnimation spin = new RotateAnimation(0f, 360f,
                Animation.RELATIVE_TO_SELF, 0.5f, Animation.RELATIVE_TO_SELF, 0.5f);
        spin.setDuration(1000);
        spin.setRepeatCount(Animation.INFINITE);
        spin.setInterpolator(new LinearInterpolator());
        btnRefresh.startAnimation(spin);
    }

    private void finishRefreshFeedback(int count) {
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
    private void scanVideos(final boolean fromRefresh) {
        countedWithNomedia = prefs.showNomediaVideos();
        new Thread(new Runnable() {
            @Override public void run() {
                List<MediaItem> all;
                try {
                    all = VideoIndex.allVideos(HomeActivity.this);
                } catch (Exception e) {
                    NexLog.survived("home video scan", e);
                    all = new ArrayList<>();
                }
                final int count = all.size();
                final List<MediaItem> recent = new ArrayList<>(all.subList(0, Math.min(3, count)));
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        showRecent(recent);
                        if (fromRefresh) finishRefreshFeedback(count);
                    }
                });
            }
        }).start();
    }

    // ---- Browsing tiles -------------------------------------------------------

    private void setTile(int id, int icon, int name, String sub) {
        View t = findViewById(id);
        ((ImageView) t.findViewById(R.id.tileIcon)).setImageResource(icon);
        ((TextView) t.findViewById(R.id.tileName)).setText(name);
        ((TextView) t.findViewById(R.id.tileSub)).setText(sub);
        t.setContentDescription(getString(name) + ", " + sub);
    }

    /** The USB tile keeps its place; with no drive it is dimmed and
     *  reads "Not connected". One drive: its label. Several: a count. */
    private void refreshUsbCard(List<UsbStorageMonitor.UsbVolume> volumes) {
        usbVolumes = volumes == null ? new ArrayList<UsbStorageMonitor.UsbVolume>() : volumes;
        View card = findViewById(R.id.btnUsb);
        if (card == null) return;
        boolean any = !usbVolumes.isEmpty();
        card.setAlpha(any ? 1f : 0.5f);
        card.setEnabled(any);
        TextView sub = card.findViewById(R.id.tileSub);
        if (!any) sub.setText(R.string.home_usb_none);
        else if (usbVolumes.size() == 1) sub.setText(usbVolumes.get(0).label);
        else sub.setText(getString(R.string.home_drives_connected, usbVolumes.size()));
        card.setContentDescription(getString(R.string.browse_usb) + ", " + sub.getText());
    }

    private void openUsb() {
        if (usbVolumes.isEmpty()) return;
        if (usbVolumes.size() == 1) {
            openUsbVolume(usbVolumes.get(0));
            return;
        }
        final List<UsbStorageMonitor.UsbVolume> vols = new ArrayList<>(usbVolumes);
        String[] labels = new String[vols.size()];
        for (int i = 0; i < vols.size(); i++) labels[i] = vols.get(i).label;
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.home_usb_title)
                .setItems(labels, (d, which) -> openUsbVolume(vols.get(which)))
                .setNegativeButton(R.string.browser_cancel, null)
                .show();
    }

    private void openUsbVolume(UsbStorageMonitor.UsbVolume vol) {
        Intent i = new Intent(this, BrowserActivity.class);
        i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_INTERNAL);
        i.putExtra(BrowserActivity.EXTRA_URI, vol.path);
        i.putExtra(BrowserActivity.EXTRA_TITLE, vol.label);
        startActivity(i);
    }

    private void openAllVideos() {
        // 4.1.4: Search / "All videos" are hidden with the Videos
        // tab; never open a tab the user switched off.
        if (!prefs.videosTabShown()) return;
        BottomNav.go(this, BottomNav.HOME, BottomNav.VIDEOS);
    }

    // ---- 4.1.4: Videos tab on/off in the header --------------------------

    /** Apply the Videos-tab choice to Search, Refresh and the
     *  "All videos" link. First apply (onCreate) is instant and
     *  pre-draw; a change seen on return from Settings animates:
     *  Search fades/scales in place while Refresh glides the 48dp
     *  (40dp button + 8dp gap) into or out of Search's spot — a
     *  FLIP, so neither button is squashed by a width animation
     *  and the layout change at the end is exactly compensated by
     *  Refresh's translation resetting. Reversing mid-animation
     *  retraces from the current fraction. */
    private void applyVideosTabUi(boolean animate) {
        boolean shown = prefs.videosTabShown();
        if (appliedVideosShown != null && appliedVideosShown == shown) return;
        boolean first = appliedVideosShown == null;
        appliedVideosShown = shown;
        // Recently added "All videos" link: same destination as
        // Search, so it follows the same choice (fade only; the
        // heading beside it is left-aligned and does not move).
        final View recentAll = findViewById(R.id.recentAll);
        if (recentAll != null) {
            recentAll.animate().cancel();
            if (first || !animate) {
                recentAll.setAlpha(1f);
                recentAll.setVisibility(shown ? View.VISIBLE : View.GONE);
            } else if (shown) {
                recentAll.setVisibility(View.VISIBLE);
                recentAll.setAlpha(0f);
                recentAll.animate().alpha(1f).setDuration(240L).start();
            } else {
                recentAll.animate().alpha(0f).setDuration(180L)
                        .withEndAction(new Runnable() {
                            @Override public void run() {
                                if (appliedVideosShown != null && !appliedVideosShown) {
                                    recentAll.setVisibility(View.GONE);
                                    recentAll.setAlpha(1f);
                                }
                            }
                        }).start();
            }
        }
        if (btnSearch == null || btnRefresh == null) return;
        btnSearch.setClickable(shown);
        btnSearch.setFocusable(shown);
        btnSearch.setImportantForAccessibility(shown
                ? View.IMPORTANT_FOR_ACCESSIBILITY_YES
                : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        if (!shown && btnSearch.hasFocus()) btnSearch.clearFocus();
        if (searchAnimator != null) {
            searchAnimator.cancel();
            searchAnimator = null;
        }
        float target = shown ? 1f : 0f;
        if (first || !animate) {
            searchFraction = target;
            applySearchFraction(true);
            return;
        }
        // Showing: Search takes its layout space back now (invisible,
        // Refresh translation-compensated in applySearchFraction),
        // then everything glides/fades to rest. Hiding keeps the
        // space until the end for the mirror-image reason.
        if (shown) btnSearch.setVisibility(View.VISIBLE);
        // Paint the current fraction now (Search still faded,
        // Refresh translation-compensated) so taking the layout
        // space back does not flash Search or jump Refresh.
        applySearchFraction(false);
        final float from = searchFraction;
        final boolean targetShown = shown;
        android.animation.ValueAnimator a =
                android.animation.ValueAnimator.ofFloat(from, target);
        a.setDuration(340L);
        a.setInterpolator(new DecelerateInterpolator(1.4f));
        a.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(android.animation.ValueAnimator anim) {
                searchFraction = (Float) anim.getAnimatedValue();
                applySearchFraction(false);
            }
        });
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                // A cancelled animator also gets onAnimationEnd;
                // only the live one may settle the state (the cancel
                // listener below clears searchAnimator first).
                if (searchAnimator != a) return;
                searchAnimator = null;
                searchFraction = targetShown ? 1f : 0f;
                applySearchFraction(true);
            }
            @Override public void onAnimationCancel(android.animation.Animator animation) {
                if (searchAnimator == a) searchAnimator = null;
            }
        });
        searchAnimator = a;
        // Start after this resume's first frame is on its way, so
        // the glide is seen on Home, not spent behind Settings.
        btnSearch.post(new Runnable() {
            @Override public void run() {
                if (!isFinishing() && !isDestroyed()
                        && appliedVideosShown != null
                        && appliedVideosShown == targetShown) {
                    a.start();
                }
            }
        });
    }

    /** One step of the Search/Refresh swap at {@link #searchFraction}.
     *  {@code settled} applies the exact resting state (Search gone
     *  or fully present, Refresh translation zero). */
    private void applySearchFraction(boolean settled) {
        float f = Math.max(0f, Math.min(1f, searchFraction));
        float density = getResources().getDisplayMetrics().density;
        // Refresh glides 48dp toward Search's place as Search leaves
        // (mirrored in RTL, where Search sits at the other end).
        float dir = btnSearch.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL
                ? -1f : 1f;
        if (settled) {
            btnSearch.setVisibility(f > 0.5f ? View.VISIBLE : View.GONE);
            btnSearch.setAlpha(1f);
            btnSearch.setScaleX(1f);
            btnSearch.setScaleY(1f);
            btnRefresh.setTranslationX(0f);
            return;
        }
        btnSearch.setVisibility(View.VISIBLE);
        btnSearch.setAlpha(Math.max(0f, Math.min(1f, (f - 0.12f) / 0.58f)));
        float scale = 0.85f + 0.15f * f;
        btnSearch.setScaleX(scale);
        btnSearch.setScaleY(scale);
        btnRefresh.setTranslationX(dir * (1f - f) * 48f * density);
    }

    private void openInternal() {
        Intent i = new Intent(this, BrowserActivity.class);
        i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_INTERNAL);
        i.putExtra(BrowserActivity.EXTRA_URI, BottomNav.primaryStorageRoot(this));
        i.putExtra(BrowserActivity.EXTRA_TITLE, getString(R.string.home_internal_title));
        startActivity(i);
    }

    private void openLocal() {
        Intent i = new Intent(this, BrowserActivity.class);
        i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_LOCAL);
        i.putExtra(BrowserActivity.EXTRA_TITLE, getString(R.string.home_local_title));
        startActivity(i);
    }

    // ---- Favorite -------------------------------------------------------------

    /** The first two pinned folders as equal cards; "See all" shows
     *  when there are more. A lone favourite keeps half the width. */
    private void loadFavorites() {
        List<String> entries = prefs.favorites();
        if (entries.equals(shownFavEntries)) return; // already on screen
        shownFavEntries = new ArrayList<>(entries);
        favEntries.clear();
        favEntries.addAll(entries);
        findViewById(R.id.sectionFav).setVisibility(favEntries.isEmpty() ? View.GONE : View.VISIBLE);
        findViewById(R.id.favSeeAll).setVisibility(favEntries.size() > 2 ? View.VISIBLE : View.GONE);
        LinearLayout cards = findViewById(R.id.favCards);
        cards.removeAllViews();
        if (favEntries.isEmpty()) return;
        LayoutInflater inflater = LayoutInflater.from(this);
        int gap = Math.round(12 * getResources().getDisplayMetrics().density);
        for (int i = 0; i < 2; i++) {
            if (i == 1) {
                View sp = new View(this);
                sp.setLayoutParams(new LinearLayout.LayoutParams(gap, 1));
                cards.addView(sp);
            }
            View card = inflater.inflate(R.layout.item_home_fav, cards, false);
            cards.addView(card);
            if (i >= favEntries.size()) {
                card.setVisibility(View.INVISIBLE);
                continue;
            }
            final String entry = favEntries.get(i);
            final String label = Prefs.favoriteLabel(entry);
            final String uri = entry.equals(label) ? "" : Prefs.favoriteUri(entry);
            final String name = MediaItem.shortName(label);
            final boolean smb = uri.startsWith("smb://");
            final String where = smb ? SmbClient.hostOf(uri) : getString(R.string.home_internal_short);
            ((TextView) card.findViewById(R.id.favName)).setText(name);
            final TextView sub = card.findViewById(R.id.favSub);
            final View cardView = card;
            sub.setText(where);
            card.setContentDescription(label + ", " + where);
            card.setOnClickListener(v -> openFavorite(entry));
            if (!smb && !uri.isEmpty()) {
                // A local folder: count its videos off the UI thread.
                // (Network folders are not listed from Home — that
                // would mean a connection on every visit.)
                new Thread(new Runnable() {
                    @Override public void run() {
                        final int n = countLocalVideos(uri);
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (isFinishing() || isDestroyed()) return;
                                String s = where + " · "
                                        + getResources().getQuantityString(R.plurals.n_videos, n, n);
                                sub.setText(s);
                                cardView.setContentDescription(label + ", " + s);
                            }
                        });
                    }
                }).start();
            }
        }
    }

    private int countLocalVideos(String dir) {
        File[] files = new File(dir).listFiles();
        if (files == null) return 0;
        boolean showHidden = prefs.showNomediaVideos();
        int n = 0;
        for (File f : files) {
            if (!showHidden && f.getName().startsWith(".")) continue;
            if (f.isFile() && new MediaItem(f.getName(), f.getAbsolutePath(), false, false, 0).isVideo()) n++;
        }
        return n;
    }

    /** Favourites picker: toast when empty, straight open when one,
     *  a list when several. */
    private void openFavoriteCard() {
        final List<String> entries = prefs.favorites();
        if (entries.isEmpty()) {
            android.widget.Toast.makeText(this,
                    R.string.home_no_favourites,
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        if (entries.size() == 1) {
            openFavorite(entries.get(0));
            return;
        }
        final android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.setContentView(R.layout.dialog_favorites);
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable
                    .ColorDrawable(android.graphics.Color.TRANSPARENT));
        }
        dialog.setCanceledOnTouchOutside(true);
        LinearLayout favList = dialog.findViewById(R.id.favList);
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < entries.size(); i++) {
            final int which = i;
            String name = Prefs.favoriteLabel(entries.get(i));
            TextView row = (TextView) inflater.inflate(R.layout.dialog_favorite_row, favList, false);
            row.setText(name);
            row.setOnClickListener(v -> {
                dialog.dismiss();
                openFavorite(entries.get(which));
            });
            favList.addView(row);
        }
        dialog.findViewById(R.id.favCancel).setOnClickListener(v -> dialog.dismiss());
        dialog.show();
        if (window != null) {
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.92f);
            window.setLayout(width, android.view.WindowManager.LayoutParams.WRAP_CONTENT);
        }
        // Cap the dialog at 80% of the screen; the list scrolls inside.
        final android.widget.ScrollView favScroll = dialog.findViewById(R.id.favScroll);
        favScroll.post(new Runnable() {
            @Override public void run() {
                if (!dialog.isShowing()) return;
                android.view.Window w = dialog.getWindow();
                if (w == null) return;
                int maxDialogH = (int) (getResources().getDisplayMetrics().heightPixels * 0.80f);
                int dialogH = w.getDecorView().getHeight();
                if (dialogH > maxDialogH) {
                    int chrome = dialogH - favScroll.getHeight();
                    android.view.ViewGroup.LayoutParams lp = favScroll.getLayoutParams();
                    lp.height = Math.max(0, maxDialogH - chrome);
                    favScroll.setLayoutParams(lp);
                }
            }
        });
    }

    private void openFavorite(String entry) {
        String label = Prefs.favoriteLabel(entry);
        String uri = entry.equals(label) ? "" : Prefs.favoriteUri(entry);
        Intent i = new Intent(this, BrowserActivity.class);
        if (uri.startsWith("smb://")) {
            i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_SMB);
            String[] creds = prefs.credsFor(SmbClient.hostOf(uri));
            if (creds != null) {
                i.putExtra(BrowserActivity.EXTRA_SMB_USER, creds[0]);
                i.putExtra(BrowserActivity.EXTRA_SMB_PASS, creds[1]);
            }
        } else {
            i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_INTERNAL);
        }
        i.putExtra(BrowserActivity.EXTRA_URI, uri);
        i.putExtra(BrowserActivity.EXTRA_TITLE, label);
        startActivity(i);
    }

    // ---- Continue watching ------------------------------------------------------

    /** 4.1 bug 16 + R12k: Continue watching candidates, newest
     *  first — VIDEOS only (an in-progress FLAC used to appear here
     *  with a Resume badge), part-way only. HistoryStore only
     *  exposes the single latest entry, which hid the whole section
     *  when that one file was deleted and let audio through; until
     *  it grows a list API, candidates are read from the same
     *  history JSON Prefs already exposes, with the same
     *  in-progress rule HistoryStore.latestInProgress uses
     *  (pos > 0, before the finish tail of min(3 min, dur/10),
     *  not watched). Returns {uri, pos, dur} rows. */
    private List<Object[]> continueCandidates() {
        if (!prefs.historyEnabled()) return new ArrayList<>();
        String raw = prefs.historyJson();
        if (raw != null && raw.equals(candidatesRaw) && candidatesCache != null) {
            return candidatesCache;
        }
        // 4.1.1: the in-progress rule lives in HistoryStore alone
        // (video-only, finish tail, newest first) — no second copy
        // of it here to drift out of sync.
        List<Object[]> out = history.inProgressVideos();
        candidatesRaw = raw;
        candidatesCache = out;
        return out;
    }

    private void loadContinue() {
        View section = findViewById(R.id.sectionContinue);
        Object[] chosen = null;
        for (Object[] e : continueCandidates()) {
            String uri = (String) e[0];
            if (uri.startsWith("smb://")) {
                long[] cached = smbExistsCache.get(uri);
                // Known-dead (checked, not there): fall through to
                // the next in-progress video instead of hiding all.
                if (cached != null && cached[0] == 0) continue;
                chosen = e;
                break;
            }
            // A local file that was deleted or moved away: skip it
            // and offer the next in-progress video, if any.
            if (new File(uri).isFile()) { chosen = e; break; }
        }
        if (chosen == null) {
            shownContinueKey = null;
            section.setVisibility(View.GONE);
            return;
        }
        final String uri = (String) chosen[0];
        long pos = (Long) chosen[1], dur = (Long) chosen[2];
        boolean smb = uri.startsWith("smb://");
        String key = uri + "|" + pos + "|" + dur;
        if (key.equals(shownContinueKey) && section.getVisibility() == View.VISIBLE) {
            if (smb) checkSmbContinueExists(uri);
            return; // already showing exactly this — no thumb reload
        }
        shownContinueKey = key;
        section.setVisibility(View.VISIBLE);
        MediaItem item = new MediaItem(lastSegment(uri), uri, false, smb, 0);
        String name = item.displayName();
        long leftMin = Math.max(1, (dur - pos) / 60000);
        String left = getString(R.string.home_min_left, (int) leftMin);
        ((TextView) findViewById(R.id.continueName)).setText(name);
        ((TextView) findViewById(R.id.continueSub)).setText(
                lastSegment(parentOf(uri)) + " \u00B7 " + left);
        ((ProgressBar) findViewById(R.id.continueProgress))
                .setProgress((int) Math.max(1, Math.min(100, pos * 100 / dur)));
        findViewById(R.id.continueFrame).setClipToOutline(true);
        String[] creds = smb ? prefs.credsFor(SmbClient.hostOf(uri)) : null;
        thumbs.load(item, (ImageView) findViewById(R.id.continueThumb),
                creds == null ? "" : creds[0], creds == null ? "" : creds[1]);
        View card = findViewById(R.id.cardContinue);
        card.setContentDescription(getString(R.string.home_continue_desc,
                getString(R.string.home_continue), name, left));
        card.setOnClickListener(v -> openAndPlay(uri));
        if (smb) checkSmbContinueExists(uri);
    }

    /** SMB sanity check for Continue watching: off the UI thread,
     *  cached (5 min for a definite answer, 1 min for a failure),
     *  one check in flight per URI. The card shows optimistically;
     *  only a definite "not there" removes it (and falls back to
     *  the next candidate) — a server that is merely off or slow
     *  must not make the section vanish. */
    private void checkSmbContinueExists(final String uri) {
        long[] cached = smbExistsCache.get(uri);
        if (cached != null) {
            long ttl = cached[0] < 0 ? 60 * 1000L : 5 * 60 * 1000L;
            if (System.currentTimeMillis() - cached[1] < ttl) return;
        }
        if (!smbChecking.add(uri)) return;
        String[] creds = prefs.credsFor(SmbClient.hostOf(uri));
        final String user = creds == null ? "" : creds[0];
        final String pass = creds == null ? "" : creds[1];
        new Thread(new Runnable() {
            @Override public void run() {
                long result = -1;
                try {
                    result = new SmbClient().openFile(uri, user, pass).exists() ? 1 : 0;
                } catch (Exception ignored) {
                    result = -1;
                } finally {
                    smbExistsCache.put(uri, new long[]{result, System.currentTimeMillis()});
                    smbChecking.remove(uri);
                }
                if (result == 0) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            shownContinueKey = null;
                            loadContinue(); // falls back to the next video
                        }
                    });
                }
            }
        }, "nex-continue-check").start();
    }

    // ---- Recently added ---------------------------------------------------------

    /** Last Recently added list, so onResume can re-apply the Settings toggle. */
    private List<MediaItem> lastRecent;

    private void showRecent(List<MediaItem> recent) {
        lastRecent = recent;
        boolean enabled = prefs.homeRecentEnabled();
        findViewById(R.id.sectionRecent).setVisibility(
                recent.isEmpty() || !enabled ? View.GONE : View.VISIBLE);
        // 4.1 perf: onResume re-applies the toggle through here —
        // if the same three videos are already built, keep the rows
        // (and their thumbnails) instead of rebuilding every time.
        List<String> uris = new ArrayList<>();
        for (MediaItem it : recent) uris.add(it.uri);
        if (uris.equals(shownRecentUris) && enabled == shownRecentEnabled) return;
        shownRecentUris = uris;
        shownRecentEnabled = enabled;
        LinearLayout list = findViewById(R.id.recentList);
        list.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);
        for (final MediaItem it : recent) {
            View row = inflater.inflate(R.layout.item_home_recent, list, false);
            String name = it.displayName();
            ((TextView) row.findViewById(R.id.recentName)).setText(name);
            StringBuilder sub = new StringBuilder(lastSegment(parentOf(it.uri)));
            long dur = history.durationMs(it.uri);
            if (dur > 0) sub.append(" \u00B7 ").append(durationLabel(dur));
            ((TextView) row.findViewById(R.id.recentSub)).setText(sub);
            final TextView res = row.findViewById(R.id.recentRes);
            ImageView thumb = row.findViewById(R.id.recentThumb);
            row.findViewById(R.id.recentFrame).setClipToOutline(true);
            thumbs.load(it, thumb, "", "");
            showRes(res, it.uri);
            // The resolution is cached once the thumbnail has been read.
            thumb.postDelayed(() -> showRes(res, it.uri), 1500);
            row.setContentDescription(name + ", " + sub);
            row.setOnClickListener(v -> openAndPlay(it.uri));
            list.addView(row);
        }
    }

    private void showRes(TextView res, String uri) {
        String r = thumbs.resolutionFor(uri);
        if (r != null && !r.isEmpty()) {
            res.setText(r);
            res.setVisibility(View.VISIBLE);
        }
    }

    /** "52 min" / "2 h 46 min". */
    private String durationLabel(long ms) {
        long min = Math.max(1, ms / 60000);
        if (min < 60) return getString(R.string.row_minutes, (int) min);
        return getString(R.string.row_hours_minutes, (int) (min / 60), (int) (min % 60));
    }

    // ---- Opening a video from Home ----------------------------------------------

    /** Parent folder: a path locally; for SMB, the URI with its trailing "/". */
    private static String parentOf(String uri) {
        boolean smb = uri.startsWith("smb://");
        String u = uri.endsWith("/") ? uri.substring(0, uri.length() - 1) : uri;
        int i = u.lastIndexOf('/');
        if (i <= 0) return u;
        return smb ? u.substring(0, i + 1) : u.substring(0, i);
    }

    /** Last path segment, percent-decoded for SMB URIs. */
    private static String lastSegment(String uri) {
        String u = uri.endsWith("/") ? uri.substring(0, uri.length() - 1) : uri;
        String seg = u.substring(u.lastIndexOf('/') + 1);
        if (uri.startsWith("smb://")) {
            try {
                seg = java.net.URLDecoder.decode(seg.replace("+", "%2B"), "UTF-8");
            } catch (Exception ignored) {}
        }
        return seg;
    }

    /** Open the video's folder and play it there, so its subtitles,
     *  track memory, resume prompt and Up next work as usual. */
    private void openAndPlay(String uri) {
        String folder = parentOf(uri);
        Intent i = new Intent(this, BrowserActivity.class);
        if (uri.startsWith("smb://")) {
            i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_SMB);
            String[] creds = prefs.credsFor(SmbClient.hostOf(uri));
            if (creds != null) {
                i.putExtra(BrowserActivity.EXTRA_SMB_USER, creds[0]);
                i.putExtra(BrowserActivity.EXTRA_SMB_PASS, creds[1]);
            }
        } else {
            i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_INTERNAL);
        }
        i.putExtra(BrowserActivity.EXTRA_URI, folder);
        i.putExtra(BrowserActivity.EXTRA_TITLE, lastSegment(folder));
        i.putExtra(BrowserActivity.EXTRA_PLAY_URI, uri);
        startActivity(i);
    }
}
