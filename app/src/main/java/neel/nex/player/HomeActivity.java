package neel.nex.player;

import android.content.BroadcastReceiver;
import android.content.Intent;
import android.os.Bundle;
import android.os.Environment;
import android.view.LayoutInflater;
import android.view.View;
import android.view.animation.Animation;
import android.view.animation.LinearInterpolator;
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
    /** Pinned folders as "label|uri" entries, in Prefs order. */
    private final List<String> favEntries = new ArrayList<>();
    /** v2.1-phone: live USB volumes for the USB storage tile. */
    private BroadcastReceiver usbReceiver;
    private List<UsbStorageMonitor.UsbVolume> usbVolumes = new ArrayList<>();
    /** v3.4: the .nomedia setting the last scan used (null = none yet). */
    private Boolean countedWithNomedia = null;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_home);
        prefs = new Prefs(this);
        history = new HistoryStore(this);
        thumbs = new ThumbnailLoader(this);
        tvRefreshStatus = findViewById(R.id.tvRefreshStatus);
        btnRefresh = findViewById(R.id.btnRefresh);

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
        findViewById(R.id.btnHomeSearch).setOnClickListener(v -> openAllVideos());
        btnRefresh.setOnClickListener(v -> {
            loadFavorites();
            loadContinue();
            startRefreshFeedback();
            scanVideos(true);
        });
        BottomNav.attach(this, BottomNav.HOME);
        loadFavorites();
        scanVideos(false);
    }

    @Override protected void onResume() {
        super.onResume();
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
            tvRefreshStatus.setText("Updated just now • " + count + " videos");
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
        else sub.setText(usbVolumes.size() + " drives connected");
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
                .setTitle("USB storage")
                .setItems(labels, (d, which) -> openUsbVolume(vols.get(which)))
                .setNegativeButton("Cancel", null)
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
        BottomNav.go(this, BottomNav.HOME, BottomNav.VIDEOS);
    }

    private void openInternal() {
        Intent i = new Intent(this, BrowserActivity.class);
        i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_INTERNAL);
        i.putExtra(BrowserActivity.EXTRA_URI, Environment.getExternalStorageDirectory().getAbsolutePath());
        i.putExtra(BrowserActivity.EXTRA_TITLE, "Internal memory");
        startActivity(i);
    }

    private void openLocal() {
        Intent i = new Intent(this, BrowserActivity.class);
        i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_LOCAL);
        i.putExtra(BrowserActivity.EXTRA_TITLE, "Local Network");
        startActivity(i);
    }

    // ---- Favorite -------------------------------------------------------------

    /** The first two pinned folders as equal cards; "See all" shows
     *  when there are more. A lone favourite keeps half the width. */
    private void loadFavorites() {
        favEntries.clear();
        favEntries.addAll(prefs.favorites());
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
            String label = Prefs.favoriteLabel(entry);
            final String uri = entry.equals(label) ? "" : Prefs.favoriteUri(entry);
            final String name = MediaItem.shortName(label);
            final boolean smb = uri.startsWith("smb://");
            final String where = smb ? SmbClient.hostOf(uri) : getString(R.string.home_internal_short);
            ((TextView) card.findViewById(R.id.favName)).setText(name);
            final TextView sub = card.findViewById(R.id.favSub);
            final View cardView = card;
            sub.setText(where);
            card.setContentDescription(name + ", " + where);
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
                                cardView.setContentDescription(name + ", " + s);
                            }
                        });
                    }
                }).start();
            }
        }
    }

    private static int countLocalVideos(String dir) {
        File[] files = new File(dir).listFiles();
        if (files == null) return 0;
        int n = 0;
        for (File f : files) {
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
                    "No favourites yet — tap the star on a folder to pin it",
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
            String name = MediaItem.shortName(Prefs.favoriteLabel(entries.get(i)));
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

    private void loadContinue() {
        View section = findViewById(R.id.sectionContinue);
        Object[] e = prefs.historyEnabled() ? history.latestInProgress() : null;
        if (e == null) { section.setVisibility(View.GONE); return; }
        final String uri = (String) e[0];
        long pos = (Long) e[1], dur = (Long) e[2];
        boolean smb = uri.startsWith("smb://");
        // A local file that was deleted or moved away: nothing to resume.
        if (!smb && !new File(uri).isFile()) { section.setVisibility(View.GONE); return; }
        section.setVisibility(View.VISIBLE);
        MediaItem item = new MediaItem(lastSegment(uri), uri, false, smb, 0);
        String name = item.displayName();
        long leftMin = Math.max(1, (dur - pos) / 60000);
        String left = getString(R.string.home_min_left, (int) leftMin);
        ((TextView) findViewById(R.id.continueName)).setText(name);
        ((TextView) findViewById(R.id.continueSub)).setText(
                lastSegment(parentOf(uri)) + " · " + left);
        ((ProgressBar) findViewById(R.id.continueProgress))
                .setProgress((int) Math.max(1, Math.min(100, pos * 100 / dur)));
        findViewById(R.id.continueFrame).setClipToOutline(true);
        String[] creds = smb ? prefs.credsFor(SmbClient.hostOf(uri)) : null;
        thumbs.load(item, (ImageView) findViewById(R.id.continueThumb),
                creds == null ? "" : creds[0], creds == null ? "" : creds[1]);
        View card = findViewById(R.id.cardContinue);
        card.setContentDescription(getString(R.string.home_continue) + ": " + name + ", " + left);
        card.setOnClickListener(v -> openAndPlay(uri));
    }

    // ---- Recently added ---------------------------------------------------------

    /** Last Recently added list, so onResume can re-apply the Settings toggle. */
    private List<MediaItem> lastRecent;

    private void showRecent(List<MediaItem> recent) {
        lastRecent = recent;
        findViewById(R.id.sectionRecent).setVisibility(
                recent.isEmpty() || !prefs.homeRecentEnabled() ? View.GONE : View.VISIBLE);
        LinearLayout list = findViewById(R.id.recentList);
        list.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);
        for (final MediaItem it : recent) {
            View row = inflater.inflate(R.layout.item_home_recent, list, false);
            String name = it.displayName();
            ((TextView) row.findViewById(R.id.recentName)).setText(name);
            StringBuilder sub = new StringBuilder(lastSegment(parentOf(it.uri)));
            long dur = history.durationMs(it.uri);
            if (dur > 0) sub.append(" · ").append(durationLabel(dur));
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
    static String durationLabel(long ms) {
        long min = Math.max(1, ms / 60000);
        if (min < 60) return min + " min";
        return (min / 60) + " h " + (min % 60) + " min";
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
