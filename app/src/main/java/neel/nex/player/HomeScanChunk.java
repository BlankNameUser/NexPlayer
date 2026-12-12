package neel.nex.player;

import android.content.Intent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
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
abstract class HomeScanChunk extends HomeStateChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void finishRefreshFeedback(int count);
    protected abstract void showRecent(List<MediaItem> recent);
    protected void scanVideos(final boolean fromRefresh) {
        countedWithNomedia = prefs.showNomediaVideos();
        countedWithPrivacy = prefs.hiddenFoldersPrivate();
        new Thread(new Runnable() {
            @Override public void run() {
                List<MediaItem> all;
                try {
                    all = VideoIndex.allVideos(selfHomeActivity());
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

    protected void setTile(int id, int icon, int name, String sub) {
        View t = findViewById(id);
        ((ImageView) t.findViewById(R.id.tileIcon)).setImageResource(icon);
        ((TextView) t.findViewById(R.id.tileName)).setText(name);
        ((TextView) t.findViewById(R.id.tileSub)).setText(sub);
        t.setContentDescription(getString(name) + ", " + sub);
    }

    /** The USB tile keeps its place; with no drive it is dimmed and
     *  reads "Not connected". One drive: its label. Several: a count. */
    protected void refreshUsbCard(List<UsbStorageMonitor.UsbVolume> volumes) {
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

    protected void openUsb() {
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

    protected void openUsbVolume(UsbStorageMonitor.UsbVolume vol) {
        Intent i = new Intent(this, BrowserActivity.class);
        i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_INTERNAL);
        i.putExtra(BrowserActivity.EXTRA_URI, vol.path);
        i.putExtra(BrowserActivity.EXTRA_TITLE, vol.label);
        startActivity(i);
    }

    protected void openAllVideos() {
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
    protected void applyVideosTabUi(boolean animate) {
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
    protected void applySearchFraction(boolean settled) {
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
}
