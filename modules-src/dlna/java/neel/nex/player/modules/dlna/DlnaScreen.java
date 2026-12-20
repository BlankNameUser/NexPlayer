package neel.nex.player.modules.dlna;

import android.app.Activity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NexModuleNetworkSource.NetworkRow;

/** The module screen: what DLNA does, where to find it, whether its
 *  switch is on, and the remembered servers with Forget. Rebuilt on
 *  resume, on a switch change and when a server is found or forgotten. */
final class DlnaScreen {
    private DlnaScreen() {}

    /** Clears a bottom nav (~64dp) plus breathing room. */
    private static final int BOTTOM_CLEARANCE_DP = 136;

    static FrameLayout create(Activity a, ModuleHost host, DlnaModule mod) {
        FrameLayout holder = new FrameLayout(a);
        fill(a, host, mod, holder);
        return holder;
    }

    static void fill(Activity a, ModuleHost host, DlnaModule mod, FrameLayout holder) {
        holder.removeAllViews();
        ModuleHost.Palette p = DlnaUi.orDefault(host == null ? null : host.palette(a));
        holder.setBackgroundColor(p.background);

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        int side = DlnaUi.dp(a, 20);
        col.setPadding(side, DlnaUi.dp(a, 24), side, DlnaUi.dp(a, BOTTOM_CLEARANCE_DP));

        col.addView(DlnaUi.text(a, "DLNA", 26, p.text, true));
        TextView sub = DlnaUi.text(a, "Media servers on your Wi-Fi", 14, p.secondary, false);
        sub.setPadding(0, DlnaUi.dp(a, 3), 0, 0);
        col.addView(sub);

        LinearLayout where = DlnaUi.card(a, p, col, "Find it in Network");
        DlnaUi.step(a, p, where, 1, "Open Network: servers on this Wi-Fi appear by "
                + "themselves, under your saved servers");
        DlnaUi.step(a, p, where, 2, "Tap one to browse it like a folder; tap a video or song to play");
        DlnaUi.step(a, p, where, 3, "Long-press a server \u2192 Forget to remove it");

        LinearLayout sw = DlnaUi.card(a, p, col, "Switch");
        boolean on = host != null && host.featureEnabled(a, DlnaModule.F_SERVERS);
        DlnaUi.row(a, p, sw, "DLNA servers in Network", DlnaUi.badge(a, p, on ? "On" : "Off", on));
        TextView hint = DlnaUi.text(a, "Switch it in this module's Features. While it is on, "
                + "the search runs only when Network is open.", 13, p.secondary, false);
        hint.setPadding(0, DlnaUi.dp(a, 8), 0, 0);
        sw.addView(hint);

        LinearLayout known = DlnaUi.card(a, p, col, "Remembered servers");
        List<NetworkRow> rows = mod == null ? java.util.Collections.<NetworkRow>emptyList() : mod.remembered();
        if (rows.isEmpty()) {
            known.addView(DlnaUi.text(a, "None yet. Open Network to look for servers.", 14,
                    p.secondary, false));
        }
        for (final NetworkRow r : rows) {
            TextView forget = DlnaUi.soft(a, p, "Forget");
            forget.setOnClickListener(v -> mod.onForgetRow(a, r.id));
            LinearLayout line = new LinearLayout(a);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setGravity(android.view.Gravity.CENTER_VERTICAL);
            line.setPadding(0, DlnaUi.dp(a, 6), 0, DlnaUi.dp(a, 6));
            TextView name = DlnaUi.text(a, r.title, 15, p.text, false);
            line.addView(name, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            line.addView(forget);
            known.addView(line);
        }

        TextView foot = DlnaUi.text(a, "On a Windows PC, turn on media streaming in the "
                + "Control Panel. Servers that need a login aren't supported yet.", 12,
                p.secondary, false);
        foot.setPadding(DlnaUi.dp(a, 2), DlnaUi.dp(a, 16), 0, 0);
        col.addView(foot);

        ScrollView scroll = new ScrollView(a);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.addView(col);
        holder.addView(scroll);
    }
}
