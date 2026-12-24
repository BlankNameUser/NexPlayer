package neel.nex.player;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.List;

import neel.nex.player.modules.host.ModuleHost;

/** The Cast module screen, Modules mechanism: plain rows and
 *  hairlines on the host background, accent only on the icon tile
 *  and primary buttons, short labels, one Stop button. The view
 *  tree is built once and updated in place (scroll position
 *  survives state ticks); it is rebuilt only when the host
 *  palette changes, preserving scroll. Status/guide/
 *  diagnostics only — casting starts from the Home cast
 *  icon + normal file play (2.3.2). */
final class CastScreen {
    private CastScreen() {}

    private static final int BOTTOM_CLEARANCE_DP = 136;

    /** Live view references for in-place updates. */
    private static final class Refs {
        Activity activity;
        ModuleHost host;
        CastHostState mod;
        ModuleHost.Palette palette;
        String paletteKey = "";
        TextView status;
        LinearLayout devices;
        String devicesKey = "\0";
        TextView searchLabel;
        LinearLayout nowPlaying;
        TextView npTitle, npState, npPos, npDur, playPause;
        TextView diag;
        SeekBar npSeek;
        boolean npDragging;
        ScrollView scroll;
    }

    static FrameLayout create(Activity a, ModuleHost host, CastHostState mod) {
        FrameLayout holder = new FrameLayout(a);
        build(a, host, mod, holder, 0);
        return holder;
    }

    private static String paletteKey(ModuleHost.Palette p) {
        return p.background + "," + p.surface + "," + p.text + ","
                + p.secondary + "," + p.accent + "," + p.focus + ","
                + p.border + "," + p.accentSoft + "," + p.onAccent;
    }

    private static void build(Activity a, ModuleHost host, CastHostState mod,
                              FrameLayout holder, int keepScrollY) {
        Refs r = new Refs();
        r.activity = a;
        r.host = host;
        r.mod = mod;
        ModuleHost.Palette p = CastUi.orDefault(
                host == null ? null : host.palette(a));
        r.palette = p;
        r.paletteKey = paletteKey(p);
        // Stable single tree: kill any running animation and
        // clear children before adding the new tree, so old and
        // new UI never double-draw during a rebuild/transition.
        holder.animate().cancel();
        holder.clearAnimation();
        holder.setAlpha(1f);
        holder.setLayoutAnimation(null);
        holder.removeAllViews();
        holder.setTag(r);
        holder.setBackgroundColor(p.background);

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        int side = CastUi.dp(a, 20);
        col.setPadding(side, CastUi.dp(a, 20), side,
                CastUi.dp(a, BOTTOM_CLEARANCE_DP));

        // Header: tile + title, symmetrical with other modules.
        LinearLayout header = new LinearLayout(a);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(CastUi.tile(a, host, p, 48));
        LinearLayout headerTexts = new LinearLayout(a);
        headerTexts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams htp = CastUi.weight();
        htp.leftMargin = CastUi.dp(a, 14);
        headerTexts.setLayoutParams(htp);
        headerTexts.addView(CastUi.text(a, "Cast", 24, p.text, true));
        TextView sub = CastUi.text(a, "Chromecast / built-in TV cast",
                14, p.secondary, false);
        sub.setPadding(0, CastUi.dp(a, 2), 0, 0);
        headerTexts.addView(sub);
        header.addView(headerTexts);
        col.addView(header, CastUi.full());

        r.status = CastUi.text(a, "", 14, p.secondary, false);
        LinearLayout.LayoutParams slp = CastUi.full();
        slp.topMargin = CastUi.dp(a, 14);
        r.status.setLayoutParams(slp);
        col.addView(r.status);

        // TV list
        col.addView(CastUi.section(a, p, "TV"));
        r.devices = new LinearLayout(a);
        r.devices.setOrientation(LinearLayout.VERTICAL);
        col.addView(r.devices, CastUi.full());
        LinearLayout searchRow = CastUi.row(a, p, col, "Search again",
                null, chevron(a, p));
        r.searchLabel = (TextView) searchRow.findViewWithTag("row-title");
        searchRow.setClickable(true);
        searchRow.setOnClickListener(v -> mod.discover(a));
        col.addView(CastUi.hairline(a, p));

        // Now playing (remote), visible while a session lives.
        r.nowPlaying = new LinearLayout(a);
        r.nowPlaying.setOrientation(LinearLayout.VERTICAL);
        r.nowPlaying.addView(CastUi.section(a, p, "Now playing"));
        r.npTitle = CastUi.text(a, "", 16, p.text, true);
        r.nowPlaying.addView(r.npTitle);
        r.npState = CastUi.text(a, "", 13, p.secondary, false);
        r.npState.setPadding(0, CastUi.dp(a, 3), 0, 0);
        r.nowPlaying.addView(r.npState);
        r.npSeek = CastUi.seek(a, p);
        r.npSeek.setMax(1000);
        LinearLayout.LayoutParams seekLp = CastUi.full();
        seekLp.topMargin = CastUi.dp(a, 10);
        r.npSeek.setLayoutParams(seekLp);
        r.nowPlaying.addView(r.npSeek);
        LinearLayout times = new LinearLayout(a);
        times.setOrientation(LinearLayout.HORIZONTAL);
        r.npPos = CastUi.text(a, "0:00", 13, p.secondary, false);
        r.npDur = CastUi.text(a, "0:00", 13, p.secondary, false);
        r.npDur.setGravity(Gravity.END);
        times.addView(r.npPos, CastUi.weight());
        times.addView(r.npDur, CastUi.weight());
        r.nowPlaying.addView(times, CastUi.full());
        LinearLayout buttons = new LinearLayout(a);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams blp = CastUi.full();
        blp.topMargin = CastUi.dp(a, 14);
        buttons.setLayoutParams(blp);
        r.playPause = CastUi.soft(a, p, "Pause");
        r.playPause.setOnClickListener(v -> {
            if (CastUtil.canPause(mod.playerState()))
                mod.controlPause();
            else
                mod.controlPlay();
        });
        buttons.addView(r.playPause, CastUi.weight());
        TextView stop = CastUi.soft(a, p, "Stop");
        LinearLayout.LayoutParams stopLp = CastUi.weight();
        stopLp.leftMargin = CastUi.dp(a, 12);
        stop.setLayoutParams(stopLp);
        stop.setOnClickListener(v -> mod.stopCast());
        buttons.addView(stop);
        r.nowPlaying.addView(buttons);
        col.addView(r.nowPlaying, CastUi.full());

        TextView guide = CastUi.text(a,
                "Tap the cast icon in any header, pick "
                        + "your TV in Displays, then play any file "
                        + "normally (or use Send to TV in a file's "
                        + "menu) \u2014 it plays on the TV instead "
                        + "of this phone, with portrait cast "
                        + "controls and a media notification. "
                        + "DISCONNECT there (or Stop here) "
                        + "returns to local playback.\n\n"
                        + "The TV needs Chromecast built-in (or a "
                        + "Chromecast plugged in), on the same Wi-Fi "
                        + "as this phone. Files play as-is "
                        + "when the TV supports them; otherwise the "
                        + "phone converts on the way, which can "
                        + "buffer (4K especially) and uses battery. "
                        + "DRM streams and Vault files can't be "
                        + "cast. A same-name .vtt subtitle next to "
                        + "a local or network file is sent too.",
                13, p.secondary, false);
        LinearLayout.LayoutParams glp = CastUi.full();
        glp.topMargin = CastUi.dp(a, 26);
        guide.setLayoutParams(glp);
        col.addView(guide);
        col.addView(CastUi.section(a, p, "Diagnostics"));
        r.diag = CastUi.text(a, "", 12, p.secondary, false);
        r.diag.setTypeface(android.graphics.Typeface.MONOSPACE);
        r.diag.setOnLongClickListener(v -> {
            mod.copyDiagnostics(a);
            return true;
        });
        col.addView(r.diag, CastUi.full());
        TextView diagHint = CastUi.text(a,
                "Long-press diagnostics to copy.", 12,
                p.secondary, false);
        diagHint.setPadding(0, CastUi.dp(a, 6), 0, 0);
        col.addView(diagHint, CastUi.full());

        wireSeek(r);

        r.scroll = new ScrollView(a);
        r.scroll.setFillViewport(true);
        r.scroll.setClipToPadding(false);
        r.scroll.addView(col);
        holder.addView(r.scroll);
        if (keepScrollY > 0) {
            int y = keepScrollY;
            r.scroll.post(() -> r.scroll.scrollTo(0, y));
        }
        update(holder, mod);
    }

    private static TextView chevron(Activity a, ModuleHost.Palette p) {
        return CastUi.text(a, CastUi.chevron(), 20, p.secondary, false);
    }

    private static void wireSeek(Refs r) {
        r.npSeek.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v,
                                                    boolean user) {
                if (user) {
                    long durMs = r.mod.durationMs();
                    r.npPos.setText(CastUtil.time(durMs * v / 1000));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar s) {
                r.npDragging = true;
            }
            @Override public void onStopTrackingTouch(SeekBar s) {
                r.npDragging = false;
                long durMs = r.mod.durationMs();
                if (durMs > 0)
                    r.mod.controlSeek(durMs * s.getProgress() / 1000);
            }
        });
    }

    /** In-place update; rebuilds only on a palette change. */
    static void update(FrameLayout holder, CastHostState mod) {
        if (!(holder.getTag() instanceof Refs)) return;
        Refs r = (Refs) holder.getTag();
        ModuleHost.Palette p = CastUi.orDefault(
                r.host == null ? null : r.host.palette(r.activity));
        if (!paletteKey(p).equals(r.paletteKey)) {
            build(r.activity, r.host, mod, holder,
                    r.scroll.getScrollY());
            return;
        }
        r.status.setText(mod.status);
        if (r.diag != null) r.diag.setText(mod.log.text());
        updateDevices(r, mod);
        r.searchLabel.setText(mod.searching() && !mod.hasSession()
                ? "Searching\u2026" : "Search again");

        boolean showNp = mod.hasSession();
        r.nowPlaying.setVisibility(showNp ? View.VISIBLE : View.GONE);
        if (showNp) {
            // Title is the file; TV name lives in state line.
            r.npTitle.setText(!mod.castingTitle.isEmpty()
                    ? mod.castingTitle : mod.deviceName());
            r.npState.setText(stateLine(mod));
            long durMs = mod.durationMs();
            long posMs = mod.positionMs();
            if (!r.npDragging) {
                r.npSeek.setProgress(durMs > 0
                        ? (int) Math.min(1000, posMs * 1000 / durMs) : 0);
                r.npPos.setText(CastUtil.time(posMs));
            }
            r.npSeek.setEnabled(
                    CastUtil.canSeek(mod.playerState(), durMs));
            r.npDur.setText(durMs > 0 ? "-" + CastUtil.time(
                    Math.max(0, durMs - posMs)) : "0:00");
            r.playPause.setText(
                    CastUtil.playPauseLabel(mod.playerState()));
            boolean ppEnabled = CastUtil.playPauseEnabled(
                    mod.playerState());
            r.playPause.setEnabled(ppEnabled);
            r.playPause.setAlpha(ppEnabled ? 1f : 0.45f);
        }
    }

    /** VLC wording: Connected to renderer '<name>' from
     *  connect, Connecting while loading, Buffering/Playing
     *  once the receiver session is real. */
    static String stateLine(CastHostState mod) {
        String device = mod.deviceName();
        if (mod.selecting && !CastUtil.isSelectedPlus(mod.playerState()))
            return "Connecting to " + device + "\u2026";
        switch (mod.playerState()) {
            case "selected":
                return "Connected to renderer '" + device
                        + "' \u2014 play a file normally";
            case "loading":
                return "Connecting to " + device + "\u2026";
            case "buffering":
                return "Buffering on " + device + "\u2026";
            case "playing":
                return "Playing on " + device;
            case "paused":
                return "Paused on " + device;
            case "ended":
                return "Finished on " + device;
            case "error":
                return mod.detailLine.isEmpty()
                        ? "Playback failed on " + device
                        : mod.detailLine;
            case "device-lost":
                return "TV disconnected";
            case "discovering":
                return "Searching for TVs\u2026";
            default:
                return "Connected to renderer '" + device
                        + "' \u2014 play a file normally";
        }
    }

    private static String deviceStateWord(CastHostState mod) {
        if (mod.selecting
                && !CastUtil.isSelectedPlus(mod.playerState()))
            return "Connecting\u2026";
        switch (mod.playerState()) {
            case "loading": return "Connecting\u2026";
            case "buffering": return "Buffering\u2026";
            case "playing": return "Playing";
            case "paused": return "Paused";
            case "ended": return "Finished";
            case "error": return "Error";
            case "device-lost": return "Disconnected";
            default: return "Connected";
        }
    }

    private static void updateDevices(Refs r, CastHostState mod) {
        List<ModuleHost.CastDevice> devices = mod.deviceList();
        StringBuilder key = new StringBuilder();
        for (ModuleHost.CastDevice d : devices)
            key.append(d.id).append('|').append(d.name)
                    .append('|').append(CastUtil.nz(d.type)).append(';');
        key.append('#').append(mod.selected == null ? "" : mod.selected.id);
        key.append('#').append(mod.playerState());
        key.append('#').append(mod.selecting);
        key.append('#').append(mod.searching());
        if (key.toString().equals(r.devicesKey)) return;
        r.devicesKey = key.toString();
        Activity a = r.activity;
        ModuleHost.Palette p = r.palette;
        r.devices.removeAllViews();
        if (devices.isEmpty()) {
            TextView empty = CastUi.text(a, mod.searching()
                    ? "Searching for TVs\u2026"
                    : CastUtil.NO_DEVICE_GUIDE, 14, p.secondary, false);
            empty.setPadding(0, CastUi.dp(a, 10), 0, CastUi.dp(a, 12));
            r.devices.addView(empty);
            r.devices.addView(CastUi.hairline(a, p));
            return;
        }
        for (ModuleHost.CastDevice d : devices) {
            boolean isSelected = mod.selected != null
                    && mod.selected.id.equals(d.id)
                    && (mod.selecting
                            || CastUtil.isSelectedPlus(
                                    mod.playerState()));
            TextView trailing = CastUi.text(a,
                    isSelected ? "\u2713" : CastUi.chevron(), 18,
                    isSelected ? p.text : p.secondary, isSelected);
            String type = CastUtil.nz(d.type).isEmpty()
                    ? "Chromecast" : d.type;
            String subtitle = isSelected
                    ? type + " \u00b7 " + deviceStateWord(mod)
                    : type;
            LinearLayout row = CastUi.row(a, p, r.devices, d.name,
                    subtitle, trailing);
            row.setClickable(true);
            row.setOnClickListener(v -> mod.pickDevice(a, d));
            r.devices.addView(CastUi.hairline(a, p));
        }
    }
}
