package neel.nex.player.modules.playercontrols;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.Collections;
import java.util.List;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NexModulePlayerControls;

/** Player Controls: swipe the left half of the video for brightness,
 *  the right half for volume, and a lock button in the player's own
 *  lock spot. Each is a feature switch in Modules. */
public final class PlayerControlsModule implements NexModulePlayerControls {

    static final String F_BRIGHTNESS = "brightness", F_VOLUME = "volume", F_LOCK = "lock";

    private ModuleHost host;
    private float startBrightness = 0.5f;
    private int startVolume;

    @Override public void onLoad(ModuleHost h) { host = h; }

    // ---- NexModulePlayerControls ----
    @Override public String playerDragFeature(int side) {
        return side == SIDE_LEFT ? F_BRIGHTNESS : F_VOLUME;
    }

    @Override public void onPlayerDrag(Activity player, int side, int phase, float fraction) {
        if (host == null) return;
        if (side == SIDE_LEFT) {
            if (phase == PHASE_START) startBrightness = host.playerBrightness(player);
            float shown = ControlsMath.brightness(startBrightness, fraction);
            host.playerSetBrightness(player, shown);
            host.playerShowLevel(player, ModuleHost.LEVEL_BRIGHTNESS, shown);
        } else {
            AudioManager am = (AudioManager) player.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            if (phase == PHASE_START) startVolume = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            int vol = ControlsMath.volume(startVolume, max, fraction);
            am.setStreamVolume(AudioManager.STREAM_MUSIC, vol, 0);
            // Show what was applied: some devices clamp or ignore the change.
            int applied = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            host.playerShowLevel(player, ModuleHost.LEVEL_VOLUME,
                    ControlsMath.volumeLevel(applied, max));
        }
    }

    @Override public List<ToolButton> playerToolButtons() {
        return Collections.singletonList(
                new ToolButton("lock", "Lock controls", null, F_LOCK, TOOL_LOCK));
    }

    @Override public void onToolButton(Activity player, String buttonId) {
        if (host != null && "lock".equals(buttonId)) host.playerSetInputLocked(player, true);
    }

    // ---- NexModule ----
    @Override public View createScreen(Activity a) {
        ModuleHost.Palette p = host.palette(a);
        float d = a.getResources().getDisplayMetrics().density;
        int pad = (int) (16 * d);

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(pad, pad, pad, pad);
        col.setBackgroundColor(p.background);

        TextView head = new TextView(a);
        head.setText("Player Controls");
        head.setTextSize(20);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setTextColor(p.text);
        col.addView(head);

        String[] lines = {
                "Brightness: swipe up or down on the left half of the video.",
                "Volume: swipe up or down on the right half of the video.",
                "Lock: a lock button in the player's lock spot. Tap it to lock the screen."
        };
        for (String s : lines) {
            TextView t = new TextView(a);
            t.setText(s);
            t.setTextColor(p.secondary);
            t.setPadding(0, pad / 2, 0, 0);
            col.addView(t);
        }

        TextView hint = new TextView(a);
        hint.setText("Turn each one on or off with the switches in Modules.");
        hint.setTextColor(p.secondary);
        hint.setPadding(0, pad, 0, 0);
        col.addView(hint);

        ScrollView scroll = new ScrollView(a);
        scroll.setBackgroundColor(p.background);
        scroll.addView(col, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    @Override public void onScreenResume() {}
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
