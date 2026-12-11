package neel.nex.player;

import android.app.Activity;
import android.content.Intent;
import android.os.Environment;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.core.widget.ImageViewCompat;

/**
 * 4.1: the design's bottom tab bar (docs/DESIGN_SPEC.md §3) — Home,
 * Videos (All videos), Network (Local Network) and Settings. Shared by
 * Home, Settings and the two top-level Browser screens. Tabs are
 * siblings: switching from one non-Home tab to another replaces it, so
 * Back always returns Home instead of walking every tab visited.
 */
public final class BottomNav {
    public static final int HOME = 0, VIDEOS = 1, NETWORK = 2, SETTINGS = 3;
    private static final int[] IDS = {R.id.navHome, R.id.navVideos, R.id.navNetwork, R.id.navSettings};
    private static final int[] ICONS = {R.id.navHomeIcon, R.id.navVideosIcon, R.id.navNetworkIcon, R.id.navSettingsIcon};
    private static final int[] LABELS = {R.id.navHomeLabel, R.id.navVideosLabel, R.id.navNetworkLabel, R.id.navSettingsLabel};

    private BottomNav() {}

    /** Wire the bar inside {@code a}'s layout and highlight {@code active}. */
    public static void attach(final Activity a, final int active) {
        View bar = a.findViewById(R.id.bottomNav);
        if (bar == null) return;
        int on = Themes.color(a, R.attr.nexAccentFg);
        int off = Themes.color(a, R.attr.nexText2);
        for (int t = 0; t < IDS.length; t++) {
            final int tab = t;
            View item = a.findViewById(IDS[t]);
            int c = t == active ? on : off;
            ImageViewCompat.setImageTintList((ImageView) a.findViewById(ICONS[t]),
                    android.content.res.ColorStateList.valueOf(c));
            TextView label = a.findViewById(LABELS[t]);
            label.setTextColor(c);
            item.setSelected(t == active);
            item.setContentDescription(label.getText() + (t == active ? ", selected" : ""));
            item.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { go(a, active, tab); }
            });
        }
    }

    static void go(Activity a, int from, int to) {
        if (from == to) return;
        Intent i;
        switch (to) {
            case HOME:
                i = new Intent(a, HomeActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                break;
            case VIDEOS:
                i = new Intent(a, BrowserActivity.class);
                i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_ALL_VIDEOS);
                i.putExtra(BrowserActivity.EXTRA_URI,
                        Environment.getExternalStorageDirectory().getAbsolutePath());
                i.putExtra(BrowserActivity.EXTRA_TITLE, "All videos");
                i.putExtra(BrowserActivity.EXTRA_TAB, VIDEOS);
                break;
            case NETWORK:
                i = new Intent(a, BrowserActivity.class);
                i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_LOCAL);
                i.putExtra(BrowserActivity.EXTRA_TITLE, "Local Network");
                i.putExtra(BrowserActivity.EXTRA_TAB, NETWORK);
                break;
            default:
                i = new Intent(a, SettingsActivity.class);
                break;
        }
        a.startActivity(i);
        a.overridePendingTransition(0, 0);
        if (from != HOME) a.finish();
    }
}
