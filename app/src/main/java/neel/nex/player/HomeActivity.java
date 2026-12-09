package neel.nex.player;

import android.content.BroadcastReceiver;
import android.content.Intent;
import android.os.Bundle;
import android.os.Environment;
import android.view.View;
import android.view.animation.Animation;
import android.view.animation.LinearInterpolator;
import android.view.animation.RotateAnimation;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Home — white/blue Messenger-style cards.
 * Pinned favourites, All videos, Browsing (Internal / Local Network /
 * Streams / Add server), Settings + About. In SMB mode the irrelevant
 * categories are hidden (spec point 4).
 */
public class HomeActivity extends AppCompatActivity {
    private Prefs prefs;
    private TextView allVideosCount;
    private TextView tvRefreshStatus;
    private ImageButton btnRefresh;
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

        findViewById(R.id.cardAllVideos).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openInternal(); }
        });
        // v15: the Favorite card (first of the two side-by-side Video
        // cards) — opens the pinned favourites list.
        findViewById(R.id.cardFavorite).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openFavoriteCard(); }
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

    /** v15: the Favorite card shows the pinned count + the first
     *  pinned item's name, or "No favourites yet". The old "Pinned
     *  favourites" text section + horizontal list are GONE — this
     *  card replaces them. v16: the name is SHORTENED (MediaItem.
     *  shortName — "Example Show S01", not the full raw release name)
     *  and the subtitle is ONE line, so the card can never grow
     *  taller than its twin (see activity_home.xml — both Video
     *  cards are the same fixed height). */
    private void loadFavorites() {
        Set<String> favs = prefs.favorites();
        TextView sub = findViewById(R.id.favCardSub);
        if (sub == null) return;
        if (favs.isEmpty()) {
            sub.setText("No favourites yet");
            return;
        }
        String first = null;
        for (String f : favs) {
            String[] parts = f.split("\\|", 2);
            first = parts.length > 0 ? parts[0] : f;
            break;
        }
        String shortFirst = MediaItem.shortName(first);
        if (favs.size() == 1) {
            sub.setText(shortFirst);
        } else {
            sub.setText(favs.size() + " favourites • " + shortFirst);
        }
    }

    /** Tap the Favorite card: no favourites -> a hint toast; one
     *  favourite -> open it straight away; several -> pick from a
     *  list. (Toast here is the "nothing pinned" hint, not a
     *  favourite add/remove toast — those live on the star button.) */
    private void openFavoriteCard() {
        Set<String> favs = prefs.favorites();
        if (favs.isEmpty()) {
            android.widget.Toast.makeText(this,
                    "No favourites yet — tap the star on a folder to pin it",
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        final List<String> entries = new ArrayList<>(favs);
        if (entries.size() == 1) {
            openFavorite(entries.get(0));
            return;
        }
        String[] names = new String[entries.size()];
        for (int i = 0; i < entries.size(); i++) {
            // v16: shortened names in the picker list too.
            names[i] = MediaItem.shortName(entries.get(i).split("\\|", 2)[0]);
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle("Favorites")
                .setItems(names, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) {
                        openFavorite(entries.get(which));
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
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
