package neel.nex.player.modules.abrepeat;

import android.app.Activity;
import android.content.Intent;
import android.view.View;
import android.widget.FrameLayout;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.List;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NexModulePlayerControls;

/** A-B Repeat: loop part of a video exactly from the player's tool row.
 *  The loop jumps back at B on the host's position alarm (5.2), so it
 *  survives seeks inside A-B; playback found past B goes back to A.
 *  Optional frame-step buttons. Nothing is stored. */
public final class AbRepeatModule implements NexModulePlayerControls,
        ModuleHost.PlayerEvents, ModuleHost.PlayerScreenEvents {

    static final String F_LOOP = "loop", F_FRAME = "frame-step";
    static final String B_AB = "ab", B_PREV = "prev", B_NEXT = "next";
    /** After our own seek back to A, position events (about one a second)
     *  ignored by the past-B check until one is at or before B: over SMB
     *  the player still reports past B while that seek lands. */
    static final int SETTLE_EVENTS = 3;

    private ModuleHost host;
    private final AbLoop loop = new AbLoop();
    private WeakReference<Activity> player = new WeakReference<>(null);
    private int settling;
    private WeakReference<FrameLayout> screen = new WeakReference<>(null);

    /** At B: back to A and wait for B again (only while looping). */
    private final ModuleHost.PositionAlarm alarm = (p, posMs) -> backToA(p);

    @Override public void onLoad(ModuleHost h) {
        host = h;
        h.registerPlayerEvents(this);
        h.registerFeatureEvents((id, on) -> refreshScreen());
    }

    private void backToA(Activity p) {
        if (host == null || !loop.looping()) return;
        Activity a = p != null ? p : player.get();
        settling = SETTLE_EVENTS;
        host.playerSeek(a, loop.a());
        host.playerNotifyAt(a, loop.b(), alarm);
    }

    // ---- player controls ----
    @Override public String playerDragFeature(int side) { return null; }

    @Override public void onPlayerDrag(Activity p, int side, int phase, float fraction) {}

    @Override public List<ToolButton> playerToolButtons() {
        return Arrays.asList(
                new ToolButton(B_AB, "A-B repeat", "ab.png", F_LOOP),
                new ToolButton(B_PREV, "Previous frame", "prev_frame.png", F_FRAME),
                new ToolButton(B_NEXT, "Next frame", "next_frame.png", F_FRAME));
    }

    @Override public void onToolButton(Activity p, String buttonId) {
        if (host == null) return;
        if (B_PREV.equals(buttonId) || B_NEXT.equals(buttonId)) {
            if (host.playerStepFrame(p, B_NEXT.equals(buttonId) ? 1 : -1) < 0)
                host.playerShowChip(p, "Can't step here");
            return;
        }
        if (!B_AB.equals(buttonId)) return;
        switch (loop.tap(host.playerPosition(p))) {
            case SET_A:
                host.playerShowChip(p, "A " + AbLoop.time(loop.a()));
                break;
            case SET_B:
                host.playerShowChip(p, "Loop " + AbLoop.time(loop.a()) + "\u2013"
                        + AbLoop.time(loop.b()));
                backToA(p);
                break;
            case B_TOO_EARLY:
                host.playerShowChip(p, "B must be after A");
                break;
            case CLEARED:
                settling = 0;
                host.playerNotifyAt(p, 0, null);
                host.playerShowChip(p, "Loop off");
                break;
        }
    }

    // ---- player events ----
    @Override public void onStart(String uri, String title, long durationMs) {
        loop.reset();
        settling = 0;
    }

    @Override public void onPlayerScreenStart(Activity p, String uri, String title) {
        player = new WeakReference<>(p);
    }

    /** Safety net for seeks that land past B (+10 near B, a drag past B):
     *  the alarm never fires for those, so go back to A here. */
    @Override public void onPosition(long posMs) {
        if (settling > 0) {
            if (posMs <= loop.b()) settling = 0;
            else { settling--; return; }
        }
        if (loop.pastB(posMs)) backToA(null);
    }

    @Override public void onStop(long posMs, boolean completed) {
        loop.reset();
        settling = 0;
    }

    // ---- module screen ----
    @Override public View createScreen(Activity a) {
        FrameLayout v = AbScreen.create(a, host);
        screen = new WeakReference<>(v);
        return v;
    }

    /** Rebuild the screen so its On/Off badges match the switches. */
    private void refreshScreen() {
        FrameLayout v = screen.get();
        if (v == null || !(v.getContext() instanceof Activity)) return;
        v.post(() -> AbScreen.fill((Activity) v.getContext(), host, v));
    }

    @Override public void onScreenResume() { refreshScreen(); }
    @Override public void onScreenPause() {}
    @Override public boolean onBackPressed() { return false; }
    @Override public void onActivityResult(int requestCode, int resultCode, Intent data) {}
    @Override public String itemMenuLabel() { return null; }
    @Override public void onItemMenu(Activity a, File root, boolean isDirectory,
                                     String displayName, Runnable onDone) {}
    @Override public String removalPrompt(Activity a) { return null; }
    @Override public int[] onRemove(Activity a, ModuleHost.Progress p, String[] errorOut) {
        return new int[]{0, 0};
    }
    @Override public void lock() {}
}
