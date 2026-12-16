package neel.nex.player.modules.hookprobe;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NexModuleBrowser;
import neel.nex.player.modules.host.NexModulePlayerControls;
import neel.nex.player.modules.host.NexModuleSettings;

/** TEST ONLY, never published. Uses every NexPlayer 5.1 module hook in
 *  the simplest visible way so the hooks can be checked on a device:
 *  feature switches, player swipes, tool buttons (seek, subtitle,
 *  lock), player events, folder-listing hide/badge and the settings
 *  slot. Everything it sees goes into an in-memory log shown on its
 *  screen and settings page. */
public final class HookProbeModule implements NexModulePlayerControls,
        NexModuleBrowser, NexModuleSettings {

    static final String F_SWIPE = "swipe", F_BUTTONS = "buttons", F_LISTING = "listing";

    private ModuleHost host;
    private boolean eventsRegistered;

    // ---- log (player events arrive on the main thread, listing calls
    // on a background thread, so everything is synchronized) ----
    private final ArrayDeque<String> log = new ArrayDeque<>();
    private int starts, positions, stops, listings, drags, buttons;
    private long lastPos = -1;
    private String lastUri = "", lastTitle = "";
    private TextView logView;

    private synchronized void note(String line) {
        String t = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        log.addFirst(t + "  " + line);
        while (log.size() > 40) log.removeLast();
    }

    private synchronized String report() {
        StringBuilder sb = new StringBuilder();
        sb.append("player events registered: ").append(eventsRegistered).append('\n');
        sb.append("onStart ").append(starts).append("   onPosition ").append(positions)
          .append("   onStop ").append(stops).append('\n');
        sb.append("last position: ").append(lastPos < 0 ? "-" : (lastPos / 1000) + " s").append('\n');
        sb.append("last uri: ").append(lastUri).append('\n');
        sb.append("last title: ").append(lastTitle).append('\n');
        sb.append("listing calls ").append(listings).append("   swipes ").append(drags)
          .append("   button taps ").append(buttons).append("\n\n");
        for (String l : log) sb.append(l).append('\n');
        return sb.toString();
    }

    // ---- NexModule ----
    @Override public void onLoad(ModuleHost h) {
        host = h;
        eventsRegistered = h.registerPlayerEvents(new ModuleHost.PlayerEvents() {
            @Override public void onStart(String uri, String title, long durationMs) {
                synchronized (HookProbeModule.this) {
                    starts++; lastUri = String.valueOf(uri); lastTitle = String.valueOf(title);
                }
                note("onStart " + uri + " (" + (durationMs / 1000) + " s)");
            }
            @Override public void onPosition(long posMs) {
                synchronized (HookProbeModule.this) { positions++; lastPos = posMs; }
            }
            @Override public void onStop(long posMs, boolean completed) {
                synchronized (HookProbeModule.this) { stops++; lastPos = posMs; }
                note("onStop at " + (posMs / 1000) + " s, completed=" + completed);
            }
        });
        h.registerFeatureEvents((id, on) -> note("feature " + id + " -> " + (on ? "on" : "off")));
        note("loaded; registerPlayerEvents=" + eventsRegistered);
    }

    @Override public View createScreen(Activity a) { return buildLogView(a, "Hook Probe"); }
    @Override public void onScreenResume() { refresh(); }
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

    // ---- NexModulePlayerControls ----
    private float dragStartBrightness = 0.5f;

    @Override public String playerDragFeature(int side) { return F_SWIPE; }

    private int dragStartVolume;

    @Override public void onPlayerDrag(Activity player, int side, int phase, float fraction) {
        float shown;
        if (side == SIDE_LEFT) {
            if (phase == PHASE_START) {
                float b = host.playerBrightness(player);
                dragStartBrightness = b < 0 ? 0.5f : b;
            }
            shown = Math.max(0.01f, Math.min(1f, dragStartBrightness + fraction));
            host.playerSetBrightness(player, shown);
            host.playerShowLevel(player, ModuleHost.LEVEL_BRIGHTNESS, shown);
        } else {
            android.media.AudioManager am = (android.media.AudioManager)
                    player.getSystemService(android.content.Context.AUDIO_SERVICE);
            int max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
            if (phase == PHASE_START)
                dragStartVolume = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
            int vol = Math.max(0, Math.min(max, Math.round(dragStartVolume + fraction * max)));
            am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, vol, 0);
            shown = max == 0 ? 0f : vol / (float) max;
            host.playerShowLevel(player, ModuleHost.LEVEL_VOLUME, shown);
        }
        if (phase == PHASE_END) {
            synchronized (this) { drags++; }
            note("swipe " + (side == SIDE_LEFT ? "left (brightness)" : "right (volume)")
                    + " ended at " + Math.round(shown * 100) + " %");
        }
    }

    @Override public List<ToolButton> playerToolButtons() {
        return Arrays.asList(
                new ToolButton("seek10", "Probe: forward 10 s", "probe_seek.png", F_BUTTONS),
                new ToolButton("sub", "Probe: add test subtitle", "probe_sub.png", F_BUTTONS),
                // Takes the player's own lock button's place and icon.
                new ToolButton("lock", "Lock controls", null, F_BUTTONS, TOOL_LOCK));
    }

    @Override public void onToolButton(Activity player, String id) {
        synchronized (this) { buttons++; }
        switch (id) {
            case "seek10": {
                long pos = host.playerPosition(player);
                boolean ok = pos >= 0 && host.playerSeek(player, pos + 10_000);
                host.playerShowChip(player, ok ? "Probe: +10 s" : "Probe: seek failed");
                note("seek from " + (pos / 1000) + " s +10 s -> " + ok);
                break;
            }
            case "sub": {
                boolean ok = addTestSubtitle(player);
                host.playerShowChip(player, ok ? "Probe: subtitle added" : "Probe: subtitle failed");
                note("playerAddSubtitle -> " + ok);
                break;
            }
            case "lock": {
                boolean ok = host.playerSetInputLocked(player, true);
                note("lock -> " + ok + ", locked=" + host.playerInputLocked(player));
                break;
            }
            default:
                note("unknown button " + id);
        }
    }

    /** Writes a subtitle covering the next 20 seconds to the module's
     *  own private storage and hands it to the player. */
    private boolean addTestSubtitle(Activity player) {
        try {
            long pos = Math.max(0, host.playerPosition(player));
            File dir = new File(player.getFilesDir(), "hookprobe");
            if (!dir.isDirectory() && !dir.mkdirs()) return false;
            File srt = new File(dir, "probe-" + (pos / 1000) + ".srt");
            String body = "1\n" + srtTime(pos) + " --> " + srtTime(pos + 10_000) + "\n"
                    + "Hook Probe subtitle 1 of 2\n\n"
                    + "2\n" + srtTime(pos + 10_000) + " --> " + srtTime(pos + 20_000) + "\n"
                    + "Hook Probe subtitle 2 of 2\n";
            try (FileOutputStream out = new FileOutputStream(srt)) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
            return host.playerAddSubtitle(player, srt, true);
        } catch (Exception e) {
            note("subtitle error: " + e);
            return false;
        }
    }

    private static String srtTime(long ms) {
        return String.format(Locale.US, "%02d:%02d:%02d,%03d",
                ms / 3_600_000, (ms / 60_000) % 60, (ms / 1000) % 60, ms % 1000);
    }

    // ---- NexModuleBrowser (background thread) ----
    @Override public String browserFeature() { return F_LISTING; }

    @Override public Set<String> hideFromListing(List<String> uris) {
        Set<String> hide = new HashSet<>();
        for (String u : uris)
            if (name(u).toLowerCase(Locale.ROOT).contains("hideme")) hide.add(u);
        synchronized (this) { listings++; }
        String first = uris.isEmpty() ? "(empty)" : uris.get(0);
        note("listing " + uris.size() + " entries, hid " + hide.size() + "; first: " + first);
        return hide;
    }

    @Override public Map<String, String> listingBadges(List<String> uris) {
        Map<String, String> badges = new HashMap<>();
        for (String u : uris)
            if (name(u).toLowerCase(Locale.ROOT).endsWith(".mkv")) badges.put(u, "PROBE");
        return badges;
    }

    private static String name(String uri) {
        String s = uri.endsWith("/") ? uri.substring(0, uri.length() - 1) : uri;
        return s.substring(s.lastIndexOf('/') + 1);
    }

    // ---- NexModuleSettings ----
    @Override public View createSettings(Activity a) { return buildLogView(a, "Hook Probe log"); }

    // ---- UI ----
    private View buildLogView(Activity a, String title) {
        ModuleHost.Palette p = host.palette(a);
        float d = a.getResources().getDisplayMetrics().density;
        int pad = (int) (16 * d);

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(pad, pad, pad, pad);
        col.setBackgroundColor(p.background);

        TextView head = new TextView(a);
        head.setText(title);
        head.setTextSize(20);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setTextColor(p.text);
        col.addView(head);

        TextView hint = new TextView(a);
        hint.setText("Test module, not for release. Features on: swipe="
                + host.featureEnabled(a, F_SWIPE) + ", buttons=" + host.featureEnabled(a, F_BUTTONS)
                + ", listing=" + host.featureEnabled(a, F_LISTING));
        hint.setTextColor(p.secondary);
        hint.setPadding(0, pad / 2, 0, pad / 2);
        col.addView(hint);

        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button refresh = new Button(a);
        refresh.setText("Refresh");
        refresh.setOnClickListener(v -> refresh());
        Button clear = new Button(a);
        clear.setText("Clear log");
        clear.setOnClickListener(v -> {
            synchronized (HookProbeModule.this) {
                log.clear(); starts = positions = stops = listings = drags = buttons = 0;
            }
            refresh();
        });
        row.addView(refresh);
        row.addView(clear);
        col.addView(row);

        logView = new TextView(a);
        logView.setTextColor(p.text);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(12);
        logView.setTextIsSelectable(true);
        logView.setPadding(0, pad / 2, 0, 0);
        col.addView(logView);
        refresh();

        ScrollView scroll = new ScrollView(a);
        scroll.setBackgroundColor(p.background);
        scroll.addView(col, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    private void refresh() {
        TextView v = logView;
        if (v != null) v.setText(report());
    }
}
