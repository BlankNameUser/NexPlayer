package neel.nex.player.modules.abrepeat;

import android.app.Activity;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import neel.nex.player.modules.host.ModuleHost;

/** The module screen: what A-B Repeat does, how to use it, what seeks
 *  do while looping, and whether its two buttons are on. Rebuilt on
 *  resume and when a feature switch changes, so the badges stay true. */
final class AbScreen {
    private AbScreen() {}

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
        ModuleHost.Palette p = AbUi.orDefault(host == null ? null : host.palette(a));
        holder.setBackgroundColor(p.background);

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        int side = AbUi.dp(a, 20);
        col.setPadding(side, AbUi.dp(a, 24), side, AbUi.dp(a, BOTTOM_CLEARANCE_DP));

        col.addView(AbUi.text(a, "A-B Repeat", 26, p.text, true));
        TextView sub = AbUi.text(a, "Loop any part of a video exactly", 14, p.secondary, false);
        sub.setPadding(0, AbUi.dp(a, 3), 0, 0);
        col.addView(sub);

        LinearLayout hero = AbUi.card(a, p, col, null);
        hero.addView(new AbUi.LoopBar(a, p), AbUi.full());
        TextView cap = AbUi.text(a, "Plays from A to B, then jumps back to A", 13,
                p.secondary, false);
        cap.setGravity(Gravity.CENTER_HORIZONTAL);
        hero.addView(cap, AbUi.full());

        LinearLayout how = AbUi.card(a, p, col, "How to loop");
        AbUi.step(a, p, how, 1, "Tap the A-B button on the player to set A");
        AbUi.step(a, p, how, 2, "Tap it again to set B: the loop starts");
        AbUi.step(a, p, how, 3, "Tap a third time to stop");

        LinearLayout during = AbUi.card(a, p, col, "While looping");
        AbUi.row(a, p, during, "Seek, -10 or +10 inside A\u2013B",
                AbUi.result(a, p, "Keeps looping"));
        AbUi.row(a, p, during, "Jump past B", AbUi.result(a, p, "Back to A"));
        AbUi.row(a, p, during, "Open another video", AbUi.result(a, p, "Loop clears"));

        LinearLayout buttons = AbUi.card(a, p, col, "Player buttons");
        boolean loopOn = host != null && host.featureEnabled(a, AbRepeatModule.F_LOOP);
        boolean frameOn = host != null && host.featureEnabled(a, AbRepeatModule.F_FRAME);
        AbUi.row(a, p, buttons, "A-B loop", AbUi.badge(a, p, status(loopOn), loopOn));
        AbUi.row(a, p, buttons, "Frame step", AbUi.badge(a, p, status(frameOn), frameOn));
        TextView hint = AbUi.text(a, "Switch these in this module's Features. Frame step "
                + "pauses and moves one frame per tap.", 13, p.secondary, false);
        hint.setPadding(0, AbUi.dp(a, 8), 0, 0);
        buttons.addView(hint);

        TextView foot = AbUi.text(a, "Shortest loop is half a second. Nothing is saved.",
                12, p.secondary, false);
        foot.setPadding(AbUi.dp(a, 2), AbUi.dp(a, 16), 0, 0);
        col.addView(foot);

        ScrollView scroll = new ScrollView(a);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.addView(col);
        holder.addView(scroll);
    }
}
