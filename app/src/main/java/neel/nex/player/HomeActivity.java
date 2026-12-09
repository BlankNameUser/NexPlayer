package neel.nex.player;

import android.content.BroadcastReceiver;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Environment;
import android.view.LayoutInflater;
import android.view.View;
import android.view.animation.Animation;
import android.view.animation.LinearInterpolator;
import android.view.animation.RotateAnimation;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Home — white/blue Messenger-style cards.
 * Favorite heading + horizontal row of pinned folders, Browsing
 * (Internal / Local Network / Add server / All videos, + USB
 * while a drive is attached), Settings + About. In SMB mode the
 * irrelevant categories are hidden (spec point 4).
 * v2.5.8: the Favorite CARD is gone — "Favorite" is a tappable
 * section heading now (same picker as before), with the pinned
 * folders as a sideways row under it; the "Video" section is gone
 * with it, and the All videos card moved into Browsing.
 */
public class HomeActivity extends AppCompatActivity {
    private Prefs prefs;
    private TextView allVideosCount;
    private TextView tvRefreshStatus;
    private ImageButton btnRefresh;
    // v2.5.8: the horizontal Favorite row — one card per pinned
    // folder (MediaAdapter MODE_FAV), plus the "label|uri" entries
    // in the same order so a tap opens the right folder.
    private MediaAdapter favAdapter;
    private final List<String> favEntries = new ArrayList<>();
    // v2.1-phone: live USB volumes for the USB storage card.
    private BroadcastReceiver usbReceiver;
    private List<UsbStorageMonitor.UsbVolume> usbVolumes = new ArrayList<>();

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // v17: Home's surface is nex_card, not the theme default nex_bg —
        // match the system bars to THIS screen's surface exactly, in
        // both themes (ContextCompat resolves the night variant), so no
        // strip shows at the top or bottom. Light/dark bar icons still
        // come from the theme (@bool/light_system_bars).
        int card = ContextCompat.getColor(this, R.color.nex_card);
        getWindow().setStatusBarColor(card);
        getWindow().setNavigationBarColor(card);
        setContentView(R.layout.activity_home);
        prefs = new Prefs(this);
        allVideosCount = findViewById(R.id.allVideosCount);
        tvRefreshStatus = findViewById(R.id.tvRefreshStatus);
        btnRefresh = findViewById(R.id.btnRefresh);
        // v11 fix 6: the About row subtitle shows the real version
        // dynamically (BuildConfig), never a hardcoded string.
        TextView tvAboutSub = findViewById(R.id.tvAboutSub);
        if (tvAboutSub != null) {
            // v12: short — the old "NexPlayer 1.0-v11 — powered by VLC"
            // wrapped and clipped inside the fixed-height card.
            tvAboutSub.setText("v" + BuildConfig.VERSION_NAME);
        }

        // v2.5.8: the All videos card moved into Browsing — it
        // opens the real flat All Videos list now, not Internal
        // storage (see openAllVideos).
        findViewById(R.id.cardAllVideos).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openAllVideos(); }
        });
        // v2.5.8: the "Favorite" heading is tappable — it opens the
        // EXACT same favorites picker the old Favorite card opened
        // (openFavoriteCard: toast when empty, straight open when
        // one, list when several). Same 17sp bold style as the
        // other section headings, just clickable.
        findViewById(R.id.tvFavHeading).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openFavoriteCard(); }
        });
        // v2.5.8: the horizontal Favorite row — the pinned folders
        // as sideways cards, bound by the same MediaAdapter that
        // renders browser rows (MODE_FAV), so a favourite looks
        // identical everywhere. Tap opens the folder (same as the
        // picker); long-press does nothing — the star is still the
        // only way to favourite anything.
        RecyclerView favRow = findViewById(R.id.favRow);
        favRow.setLayoutManager(new LinearLayoutManager(this,
                LinearLayoutManager.HORIZONTAL, false));
        favAdapter = new MediaAdapter(new HistoryStore(this), new ThumbnailLoader(this),
                new MediaAdapter.Listener() {
            @Override public void onClick(MediaItem item) {
                int idx = favAdapter.getItems().indexOf(item);
                if (idx >= 0 && idx < favEntries.size()) openFavorite(favEntries.get(idx));
            }
            @Override public void onLongClick(MediaItem item) { }
        });
        favAdapter.setMode(MediaAdapter.MODE_FAV);
        favRow.setAdapter(favAdapter);
        // v2.5.9-phone: 12dp gaps BETWEEN the favorite cards (the
        // same 12dp gutter as the Browsing grid — before this the
        // cards sat 0dp apart and the row looked congested). The
        // row's leading edge is the page's 16dp padding and its
        // trailing 16dp comes from the layout's paddingEnd, so the
        // decoration only adds the between-card gap, never an
        // extra edge gap.
        final float density = getResources().getDisplayMetrics().density;
        final int favGap = (int) (12 * density + 0.5f);
        favRow.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override public void getItemOffsets(Rect outRect,
                    View view, RecyclerView parent,
                    RecyclerView.State state) {
                int pos = parent.getChildAdapterPosition(view);
                int count = parent.getAdapter() == null
                        ? 0 : parent.getAdapter().getItemCount();
                outRect.right = (pos >= 0 && pos < count - 1) ? favGap : 0;
            }
        });
        findViewById(R.id.btnInternal).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openInternal(); }
        });
        findViewById(R.id.btnLocal).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openLocal(); }
        });
        // v2.1-phone: USB storage card (OTG drive via adapter) — only
        // visible while a USB volume is mounted; see refreshUsbCard().
        findViewById(R.id.btnUsb).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openUsb(); }
        });
        // v1.0-tv5: Streams is DELETED (the author, 7 Dec 2026 — "delete that
        // totally, it doesn't work, nor i need either"). The Streams
        // card, StreamsActivity, its layout, manifest entry, strings
        // and icon are all gone, so there is no route to it from here
        // or from the TV home.
        findViewById(R.id.btnAddServer).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(HomeActivity.this, SmbSetupActivity.class));
            }
        });
        findViewById(R.id.btnSettings).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(HomeActivity.this, SettingsActivity.class));
            }
        });
        findViewById(R.id.btnAbout).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(HomeActivity.this, AboutActivity.class));
            }
        });
        findViewById(R.id.btnRefresh).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                // v7: the refresh button used to give no feedback at
                // all — it did not even animate. Spin the icon and
                // disable the button while the refresh runs (countVideos
                // runs on a background thread); when it lands, stop the
                // spin, re-enable, and show "Updated just now • N videos".
                loadFavorites();
                startRefreshFeedback();
                countVideos(true);
            }
        });
        loadFavorites();
        countVideos(false);
    }

    /** Spin the refresh icon (1 rev/s, infinite) and disable the
     *  button while a refresh runs. */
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

    /** Stop the refresh spin, re-enable the button, and show the
     *  "Updated just now • N videos" status line. */
    private void finishRefreshFeedback(final int count) {
        if (btnRefresh != null) {
            btnRefresh.clearAnimation();
            btnRefresh.setEnabled(true);
        }
        if (tvRefreshStatus != null) {
            tvRefreshStatus.setText("Updated just now • " + count + " videos");
            tvRefreshStatus.setVisibility(View.VISIBLE);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        loadFavorites();
        // v2.1-phone: watch for USB drives being plugged in / unplugged
        // while Home is open (VLC ExternalMonitor pattern, same as
        // BrowserActivity) and refresh the card from the live state.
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

    /** v2.1-phone: show the USB storage card only while at least one
     *  USB volume is mounted; hide it otherwise, so Home looks exactly
     *  as before with no drive attached. One drive: the subtitle is
     *  its label. Several: "N drives connected", tap picks one. */
    private void refreshUsbCard(List<UsbStorageMonitor.UsbVolume> volumes) {
        usbVolumes = volumes == null ? new ArrayList<UsbStorageMonitor.UsbVolume>() : volumes;
        View card = findViewById(R.id.btnUsb);
        if (card == null) return;
        if (usbVolumes.isEmpty()) {
            card.setVisibility(View.GONE);
            return;
        }
        card.setVisibility(View.VISIBLE);
        TextView sub = findViewById(R.id.usbCardSub);
        if (sub != null) {
            if (usbVolumes.size() == 1) sub.setText(usbVolumes.get(0).label);
            else sub.setText(usbVolumes.size() + " drives connected");
        }
    }

    /** v2.1-phone: open the USB volume — one drive opens straight
     *  away, several offer a picker. Opens the same folder browser
     *  as Internal memory, rooted at the mount path. */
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
                .setItems(labels, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) {
                        openUsbVolume(vols.get(which));
                    }
                })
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

    /** v2.5.8: All videos — a real flat list of every video on
     *  internal storage, most recent first, with search. NOT the
     *  Internal storage folder browser any more (that was the bug:
     *  the old card just opened Internal memory). */
    private void openAllVideos() {
        Intent i = new Intent(this, BrowserActivity.class);
        i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_ALL_VIDEOS);
        i.putExtra(BrowserActivity.EXTRA_URI,
                Environment.getExternalStorageDirectory().getAbsolutePath());
        i.putExtra(BrowserActivity.EXTRA_TITLE, "All videos");
        startActivity(i);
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

    /** v2.5.8: rebuild the horizontal Favorite row from the
     *  pinned folders ("label|uri" entries). The row shows one
     *  card per favourite; when nothing is pinned the row takes
     *  NO space — no placeholder card, no "No favourites yet"
     *  text, just the heading. The old v15/v16 card subtitle
     *  (count + first name) is gone with the card. */
    private void loadFavorites() {
        // v3.2-phone: prefs.favorites() is an ordered list now —
        // first pinned = first shown. No sorting: the 3.1
        // alphabetical sort was the wrong order (Neel wants
        // first-added-first). Same order as the picker, because
        // both read this same list.
        favEntries.clear();
        favEntries.addAll(prefs.favorites());
        List<MediaItem> items = new ArrayList<>();
        for (String e : favEntries) {
            String[] parts = e.split("\\|", 2);
            String label = parts.length > 0 ? parts[0] : e;
            String uri = parts.length > 1 ? parts[1] : "";
            items.add(new MediaItem(label, uri, true, uri.startsWith("smb://"), 0));
        }
        if (favAdapter != null) favAdapter.setItems(items);
        View row = findViewById(R.id.favRow);
        if (row != null) row.setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /** Tap the Favorite heading (v2.5.8 — was the Favorite card):
     *  no favourites -> a hint toast; one favourite -> open it
     *  straight away; several -> pick from a list. (Toast here is
     *  the "nothing pinned" hint, not a favourite add/remove toast
     *  — those live on the star button.)
     *  v2.5.9: the several-favourites picker is the custom
     *  dialog_favorites layout (TV v1.9 look — white roundish
     *  card, rounded rows, big blue CANCEL) instead of the plain
     *  system AlertDialog. Behaviour identical. */
    private void openFavoriteCard() {
        // v3.2-phone: entries come back in pin order already —
        // first pinned = first shown. No sorting here either.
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
        // v3.0-phone: the picker is the custom dialog_favorites
        // layout (TV v1.9 look) instead of the plain system
        // AlertDialog — card_bg card, blue star + title, one
        // rounded row per favourite, big blue CANCEL button.
        // v2.5.9's nine-patch backgrounds are gone (they rendered
        // 3x too round and hid the row names — see the layout
        // comments). VISUAL ONLY: same list, tap opens the
        // favourite, CANCEL / Back / tap-outside dismisses.
        final android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.setContentView(R.layout.dialog_favorites);
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            // Transparent window so the card's rounded corners
            // show instead of the system's square dialog
            // background.
            window.setBackgroundDrawable(new android.graphics.drawable
                    .ColorDrawable(android.graphics.Color.TRANSPARENT));
        }
        dialog.setCanceledOnTouchOutside(true);
        LinearLayout favList = dialog.findViewById(R.id.favList);
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < entries.size(); i++) {
            final int which = i;
            // v16: shortened names in the picker list too.
            String name = MediaItem.shortName(
                    entries.get(i).split("\\|", 2)[0]);
            TextView row = (TextView) inflater.inflate(
                    R.layout.dialog_favorite_row, favList, false);
            row.setText(name);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dialog.dismiss();
                    openFavorite(entries.get(which));
                }
            });
            favList.addView(row);
        }
        dialog.findViewById(R.id.favCancel).setOnClickListener(
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        dialog.dismiss();
                    }
                });
        dialog.show();
        // 92% of the screen width — the TV dialog is a fixed
        // 560dp card; on a phone the same look is a near-full
        // width card with a small margin each side.
        if (window != null) {
            int width = (int) (getResources().getDisplayMetrics()
                    .widthPixels * 0.92f);
            window.setLayout(width,
                    android.view.WindowManager.LayoutParams.WRAP_CONTENT);
        }
        // v3.1-phone: cap the dialog at 80% of the screen
        // height so CANCEL can never be pushed off the bottom
        // edge again. v3.0 had no scroll container: the list
        // grew the dialog without bound, and with 12+ rows
        // CANCEL vanished below the screen (12 was never a cap
        // in code — just how many rows fit). After the first
        // layout, if the dialog is taller than 80% of the
        // screen, shrink ONLY the ScrollView to (80% minus the
        // fixed chrome: header + padding + CANCEL); the list
        // then scrolls inside it and CANCEL stays pinned at
        // the bottom. Short lists are untouched — the dialog
        // stays wrap_content and no empty space appears.
        final android.widget.ScrollView favScroll =
                dialog.findViewById(R.id.favScroll);
        favScroll.post(new Runnable() {
            @Override public void run() {
                if (!dialog.isShowing()) return;
                android.view.Window w = dialog.getWindow();
                if (w == null) return;
                int maxDialogH = (int) (getResources()
                        .getDisplayMetrics().heightPixels * 0.80f);
                int dialogH = w.getDecorView().getHeight();
                if (dialogH > maxDialogH) {
                    int chrome = dialogH - favScroll.getHeight();
                    android.view.ViewGroup.LayoutParams lp =
                            favScroll.getLayoutParams();
                    lp.height = Math.max(0, maxDialogH - chrome);
                    favScroll.setLayoutParams(lp);
                }
            }
        });
    }

    /** Open one pinned favourite ("label|uri") in the browser,
     *  reusing the saved server login for SMB folders. */
    private void openFavorite(String entry) {
        String[] parts = entry.split("\\|", 2);
        String label = parts.length > 0 ? parts[0] : entry;
        String uri = parts.length > 1 ? parts[1] : "";
        Intent i = new Intent(this, BrowserActivity.class);
        if (uri.startsWith("smb://")) {
            i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_SMB);
            String host = SmbClient.hostOf(uri);
            for (String s : prefs.servers()) {
                String[] p = s.split("\\|", -1);
                if (p.length >= 4 && p[0].equals(host)) {
                    i.putExtra(BrowserActivity.EXTRA_SMB_USER, p[2]);
                    i.putExtra(BrowserActivity.EXTRA_SMB_PASS, p[3]);
                }
            }
        } else {
            i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_INTERNAL);
        }
        i.putExtra(BrowserActivity.EXTRA_URI, uri);
        i.putExtra(BrowserActivity.EXTRA_TITLE, label);
        startActivity(i);
    }

    /** Count videos under internal storage, capped so low-end devices stay smooth.
     *  @param fromRefresh true when the user tapped refresh — on completion
     *  the spin stops and the status line is updated (v7). */
    private void countVideos(final boolean fromRefresh) {
        new Thread(new Runnable() {
            @Override public void run() {
                final int[] count = {0};
                countRecursive(Environment.getExternalStorageDirectory(), count, 0);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        allVideosCount.setText(count[0] + " videos");
                        if (fromRefresh) finishRefreshFeedback(count[0]);
                    }
                });
            }
        }).start();
    }

    private void countRecursive(File dir, int[] count, int depth) {
        if (dir == null || depth > 4 || count[0] > 2000) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (count[0] > 2000) return;
            if (f.isDirectory()) {
                if (!f.getName().startsWith(".")) countRecursive(f, count, depth + 1);
            } else {
                MediaItem m = new MediaItem(f.getName(), f.getAbsolutePath(), false, false, 0);
                if (m.isVideo()) count[0]++;
            }
        }
    }
}
