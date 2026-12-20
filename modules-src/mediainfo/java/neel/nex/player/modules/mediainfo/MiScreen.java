package neel.nex.player.modules.mediainfo;

import android.app.Activity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import neel.nex.player.modules.host.ModuleHost;

/** The module screen: where Media info is, how to read the sheet, the
 *  HDR limit, and whether its two switches are on. Rebuilt on resume
 *  and when a switch changes, so the badges stay true. */
final class MiScreen {
    private MiScreen() {}

    /** Clears a bottom nav (~64dp) plus breathing room. */
    private static final int BOTTOM_CLEARANCE_DP = 136;

    static String status(boolean on) {
        return on ? "On" : "Off";
    }

    static FrameLayout create(Activity a, ModuleHost host) {
        FrameLayout holder = new FrameLayout(a);
        fill(a, host, holder);
        return holder;
    }

    static void fill(Activity a, ModuleHost host, FrameLayout holder) {
        holder.removeAllViews();
        ModuleHost.Palette p = MiUi.orDefault(host == null ? null : host.palette(a));
        holder.setBackgroundColor(p.background);

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        int side = MiUi.dp(a, 20);
        col.setPadding(side, MiUi.dp(a, 24), side, MiUi.dp(a, BOTTOM_CLEARANCE_DP));

        col.addView(MiUi.text(a, "Media Info", 26, p.text, true));
        TextView sub = MiUi.text(a, "Quality and codecs at a glance", 14, p.secondary, false);
        sub.setPadding(0, MiUi.dp(a, 3), 0, 0);
        col.addView(sub);

        LinearLayout sample = MiUi.card(a, p, col, null);
        sample.addView(MiUi.text(a, "Movie.mkv", 16, p.text, true));
        TextView sum = MiUi.text(a, "1080p \u00b7 HEVC 10-bit \u00b7 5.1 E-AC-3", 15, p.focus, true);
        sum.setPadding(0, MiUi.dp(a, 4), 0, 0);
        sample.addView(sum);
        TextView hw = MiUi.text(a, HwCheck.HW_LINE, 13, p.focus, false);
        hw.setPadding(0, MiUi.dp(a, 4), 0, 0);
        sample.addView(hw);

        LinearLayout where = MiUi.card(a, p, col, "Where to find it");
        MiUi.step(a, p, where, 1, "\u22ee on a video or audio file \u2192 Details: "
                + "Media info is under the file's rows");
        MiUi.step(a, p, where, 2, "In the player: \u22ef \u2192 Video information");

        LinearLayout reading = MiUi.card(a, p, col, "Reading the sheet");
        MiUi.row(a, p, reading, "Top line", MiUi.result(a, p, "Sharpness \u00b7 codec \u00b7 sound"));
        MiUi.row(a, p, reading, "\u2713 Hardware", MiUi.result(a, p, "Plays smoothly"));
        MiUi.row(a, p, reading, "Software", MiUi.result(a, p, "4K may stutter"));
        TextView copy = MiUi.text(a, "Copy puts every detail on the clipboard as text.", 13,
                p.secondary, false);
        copy.setPadding(0, MiUi.dp(a, 8), 0, 0);
        reading.addView(copy);

        LinearLayout sw = MiUi.card(a, p, col, "Switches");
        boolean detailsOn = host != null && host.featureEnabled(a, MediaInfoModule.F_DETAILS);
        boolean videoOn = host != null && host.featureEnabled(a, MediaInfoModule.F_VIDEO);
        MiUi.row(a, p, sw, "Media info in Details", MiUi.badge(a, p, status(detailsOn), detailsOn));
        MiUi.row(a, p, sw, "Player Video information", MiUi.badge(a, p, status(videoOn), videoOn));
        TextView hint = MiUi.text(a, "Switch these in this module's Features.", 13,
                p.secondary, false);
        hint.setPadding(0, MiUi.dp(a, 8), 0, 0);
        sw.addView(hint);

        TextView foot = MiUi.text(a, "HDR and Dolby Vision can't be detected.", 12,
                p.secondary, false);
        foot.setPadding(MiUi.dp(a, 2), MiUi.dp(a, 16), 0, 0);
        col.addView(foot);

        ScrollView scroll = new ScrollView(a);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.addView(col);
        holder.addView(scroll);
    }
}
