package neel.nex.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

import neel.nex.player.modules.host.ModuleHost;

/** VLC-style playback routing + portrait cast screen
 *  (5.4.17 stability round). When a renderer is selected
 *  through the host Cast bridge (all Cast code host-side;
 *  the .nx only enables it, dormant unless installed +
 *  "cast-home" on), playing a file normally casts it and
 *  this screen replaces the landscape player: artwork,
 *  title, filled cast icon + TV name, real played /
 *  remaining time from the engine tick, working
 *  play/pause/seek/-10/+10 only — NO volume control,
 *  portrait only. After 8 s idle the screen goes black
 *  like VLC (tap wakes). Subtitles honestly unsupported
 *  while casting (same-name .vtt rides the load).
 *  Disconnect hands the position back for local playback;
 *  Stop ends the cast and leaves. Back does NOT stop the
 *  cast — the renderer stays selected, exactly like VLC,
 *  and the media notification keeps controls + resume
 *  saving alive. No auto-next, no auto-reconnect. */
final class PlayerCastMode {
    interface Callbacks {
        void saveCastPosition(long positionMs, long durationMs);
        void disconnectToLocal(long positionMs);
        void castStopped();
    }

    static final long DIM_AFTER_MS = 8000L;

    private final Activity activity;
    private final CastBridge bridge;
    private final Callbacks callbacks;
    private final Handler main =
            new Handler(Looper.getMainLooper());
    private View root;
    private View dimOverlay;
    private TextView stateLine, posLabel, remainLabel, totalLabel, info;
    private ImageButton playPause;
    private ModuleHost.CastState state;
    private String uri = "", title = "", subtitle = "";
    private String smbUser = "", smbPass = "", smbDomain = "";
    private long fileSizeBytes, knownDurationMs;
    private long lastSaveMs;
    private boolean closed;
    private boolean inOnState; // 5.4.16 recursion guard
    private boolean dimmed;
    // 6.0.2 live renderer (CastLiveState): engine snapshot
    // is the icon's single source of truth. Built showing
    // pause, so displayed seeds playing; first differing
    // snapshot animates like every later change.
    private final CastLiveState.Renderer renderer =
            new CastLiveState.Renderer(true);
    private ModuleHost.CastState queuedState;

    private final Runnable dimRunnable = () -> {
        if (closed || dimOverlay == null) return;
        if (state != null && ("playing".equals(state.stage)
                || "buffering".equals(state.stage)
                || "loading".equals(state.stage))) {
            dimmed = true;
            dimOverlay.setVisibility(View.VISIBLE);
            dimOverlay.animate().alpha(1f).setDuration(400)
                    .start();
        }
    };

    private PlayerCastMode(Activity activity, CastBridge bridge,
                           Callbacks callbacks) {
        this.activity = activity; this.bridge = bridge;
        this.callbacks = callbacks;
    }

    /** Bridge for the Cast enabler, or null when dormant. */
    static CastBridge bridgeFor(Context context) {
        return bridgeFor(context, "host-player");
    }

    static CastBridge bridgeFor(Context context, String suffix) {
        ModuleLoader.Loaded l = CastHostState.enabledEnabler(context);
        return l == null ? null : new CastBridge(
                l.manifest.id + "#" + suffix, l.manifest.permissions);
    }

    /** VLC routing copied: renderer != null routes, whatever
     *  the stage. Vault never casts. */
    static boolean routes(String deviceId, boolean vault) {
        return !vault && deviceId != null && !deviceId.isEmpty();
    }

    static boolean shouldRoute(Context context, boolean vault) {
        if (vault) return false;
        CastBridge bridge = bridgeFor(context);
        if (bridge == null) return false;
        ModuleHost.CastState s = bridge.state(context);
        return s != null && routes(s.deviceId, false);
    }

    /** First .vtt subtitle of the passed sidecars, else "". */
    static String castSubtitle(List<String> subtitles) {
        if (subtitles == null) return "";
        for (String sub : subtitles) {
            if (sub != null && sub.toLowerCase(Locale.ROOT)
                    .endsWith(".vtt"))
                return sub;
        }
        return "";
    }

    static PlayerCastMode create(Activity activity,
                                 Callbacks callbacks) {
        CastBridge bridge = bridgeFor(activity);
        return bridge == null ? null
                : new PlayerCastMode(activity, bridge, callbacks);
    }

    /** Screen + listener only, no load yet: the player shows
     *  "Connecting…" while the local engine tears down off
     *  the main thread, then beginLoad() runs. Also used to
     *  reopen the cast screen from the notification without
     *  reloading the file. */
    void prepare(String uri, String title, String subtitle,
                 String smbUser, String smbPass,
                 String smbDomain, String historyKey) {
        prepare(uri, title, subtitle, smbUser, smbPass,
                smbDomain, historyKey, 0, 0);
    }

    void prepare(String uri, String title, String subtitle,
                 String smbUser, String smbPass,
                 String smbDomain, String historyKey,
                 long fileSizeBytes, long durationMs) {
        this.uri = uri == null ? "" : uri;
        this.title = title == null ? "" : title;
        this.subtitle = subtitle == null ? "" : subtitle;
        this.smbUser = smbUser == null ? "" : smbUser;
        this.smbPass = smbPass == null ? "" : smbPass;
        this.smbDomain = smbDomain == null ? "" : smbDomain;
        this.fileSizeBytes = Math.max(0, fileSizeBytes);
        this.knownDurationMs = Math.max(0, durationMs);
        CastHostState.bindForCast(activity);
        CastHostState.setCastingTitle(this.title);
        CastNotify.set(this.title, this.uri, historyKey);
        // Portrait cast screen, never landscape (5.4.17).
        try { activity.setRequestedOrientation(
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        } catch (Exception ignored) {}
        View video = activity.findViewById(R.id.videoLayout);
        if (video != null) video.setKeepScreenOn(false);
        seamlessBars();
        buildScreen();
        if (stateLine != null)
            stateLine.setText("Connecting…");
        bridge.registerListener(activity, listener);
        ModuleHost.CastState s = bridge.state(activity);
        if (s != null) onState(s);
        CastNotify.start(activity);
        poke();
    }

    private void seamlessBars() {
        PlayerCastUi.seamlessBars(activity, palette()); }

    /** Issue the load prepared above. No-op once closed. */
    void beginLoad(long resumeMs) {
        if (!closed) load(resumeMs); }

    private void load(long resumeMs) {
        boolean ok = bridge.load(activity, uri, title,
                resumeMs, subtitle, smbUser, smbPass, smbDomain,
                fileSizeBytes, knownDurationMs);
        if (!ok && stateLine != null) {
            ModuleHost.CastState s = bridge.state(activity);
            if (s == null || (!"loading".equals(s.stage)
                    && !"buffering".equals(s.stage)))
                stateLine.setText(s != null
                        && !s.error.isEmpty()
                        ? firstLine(s.error) + " — tap Retry"
                        : "Couldn't start on the TV — tap Retry");
        }
        poke();
    }

    private final ModuleHost.CastListener listener =
            new ModuleHost.CastListener() {
        @Override public void onDevices(
                List<ModuleHost.CastDevice> devices) {}
        @Override public void onState(ModuleHost.CastState s) {
            if (!closed && s != null) onState(s);
        }
    };

    private void onState(ModuleHost.CastState s) {
        // Never nest, never drop (6.0.2): queue + replay a
        // snapshot arriving mid-render; dropping it left
        // the icon static on notification changes.
        if (inOnState) { queuedState = s; return; }
        inOnState = true;
        try { renderSnapshot(s); }
        finally {
            inOnState = false;
            ModuleHost.CastState q = queuedState;
            queuedState = null;
            if (q != null && q != s && !closed)
                main.post(() -> onState(q));
        }
    }

    /** Render one engine snapshot (single source of truth
     *  for state line, animated icon, times). Every state
     *  path goes through here: broadcast, prepare, info
     *  poll, resume/tap resync. Same-icon re-renders are
     *  icon no-ops, so the tick never cancels animation. */
    private void renderSnapshot(ModuleHost.CastState s) {
        if (s == null) return;
        state = s;
        if (root == null || stateLine == null
                || playPause == null) return;
        String device = s.deviceName.isEmpty()
                ? "TV" : s.deviceName;
        stateLine.setText(CastLiveState.controllerLine(
                s.stage, device,
                s.error.isEmpty() ? "" : firstLine(s.error)));
        if (CastLiveState.wakes(s.stage)) wake();
        renderPlayPause(s.stage);
        updateTimes(s.positionMs, s.durationMs);
        long now = System.currentTimeMillis();
        if (s.positionMs > 0 && now - lastSaveMs >= 5000) {
            lastSaveMs = now;
            callbacks.saveCastPosition(
                    s.positionMs, s.durationMs);
        }
    }

    /** Icon + label via live renderer (animate on change). */
    private void renderPlayPause(String stage) {
        renderDecision(stage, renderer.render(stage));
    }

    /** Instant tap feedback via same renderer; the loaded
     *  snapshot after the command confirms/corrects it. */
    private void renderPlayPauseTarget(boolean playing,
                                       String stage) {
        renderDecision(stage, renderer.renderTarget(playing));
    }

    private void renderDecision(String stage,
            CastLiveState.Decision d) {
        if (playPause == null) return;
        playPause.setContentDescription(
                CastLiveState.label(stage));
        if (d.changed)
            PlayerCastUi.animatePlayPause(
                    playPause, d.playing, d.animate);
    }

    /** Load + render the engine snapshot now (heals icon
     *  if a broadcast was missed); after taps + on resume. */
    void resync() {
        if (closed) return;
        ModuleHost.CastState s = bridge.state(activity);
        if (s != null) onState(s);
    }

    private static String firstLine(String error) {
        int nl = error.indexOf('\n');
        return nl < 0 ? error : error.substring(0, nl); }

    static String fmt(long ms) {
        long sec = Math.max(0, ms) / 1000;
        long h = sec / 3600, m = (sec % 3600) / 60, s = sec % 60;
        return h > 0
                ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
                : String.format(Locale.ROOT, "%d:%02d", m, s);
    }

    /** "-12:34" remaining, real duration minus position. */
    static String remaining(long positionMs, long durationMs) {
        if (durationMs <= 0) return "-0:00 left";
        return "-" + fmt(Math.max(0, durationMs - positionMs))
                + " left";
    }

    private void updateTimes(long posMs, long durMs) {
        if (posLabel != null)
            posLabel.setText(fmt(posMs) + " played");
        if (totalLabel != null)
            totalLabel.setText(fmt(durMs) + " total");
        if (remainLabel != null)
            remainLabel.setText(remaining(posMs, durMs));
    }

    /** Save the latest cast position now (pause/destroy). */
    void saveNow() {
        if (state != null && state.positionMs > 0)
            callbacks.saveCastPosition(
                    state.positionMs, state.durationMs);
    }

    /** Unregister + remove the screen. Does NOT stop the
     *  cast (Back leaves it playing on the TV, VLC-style). */
    void close() {
        closed = true;
        main.removeCallbacks(dimRunnable);
        main.removeCallbacks(infoRunnable);
        bridge.registerListener(activity, null);
        if (root != null && root.getParent() instanceof ViewGroup)
            ((ViewGroup) root.getParent()).removeView(root);
        root = null;
        dimOverlay = null;
    }

    // ---- idle black screen (VLC-style) ----

    /** Any interaction: wake + restart the dim timer. */
    private void poke() {
        wake();
        main.removeCallbacks(dimRunnable);
        if (!closed)
            main.postDelayed(dimRunnable, DIM_AFTER_MS);
    }

    private void wake() {
        if (!dimmed || dimOverlay == null) return;
        dimmed = false;
        dimOverlay.animate().cancel();
        dimOverlay.setAlpha(0f);
        dimOverlay.setVisibility(View.GONE);
    }

    // ---- portrait screen ----

    private void buildScreen() {
        if (root != null) return;
        PlayerCastUi.Refs r = PlayerCastUi.build(
                activity, palette(), title,
                new PlayerCastUi.Actions() {
            @Override public void poke() {
                PlayerCastMode.this.poke();
            }
            @Override public void back() { activity.finish(); }
            @Override public void playPause() { toggle(); }
            @Override public void rewind() { seekBy(-10_000L); }
            @Override public void forward() { seekBy(10_000L); }
            @Override public void audio() { showAudioPicker(); }
            @Override public void subtitles() {
                showSubtitleNote();
            }
            @Override public void stop() {
                saveNow();
                CastHostState.get().stopCast();
                close();
                callbacks.castStopped();
            }
            @Override public void disconnect() {
                long pos = state == null ? 0 : state.positionMs;
                saveNow();
                CastHostState.get().stopCast();
                close();
                callbacks.disconnectToLocal(pos);
            }
        });
        root = r.root;
        // Fresh button shows pause; seed tracker to match.
        renderer.reset(true);
        info = r.info;
        startInfoPoll();
        dimOverlay = r.dimOverlay;
        stateLine = r.stateLine;
        posLabel = r.posLabel;
        remainLabel = r.remainLabel;
        playPause = r.playPause;
        totalLabel = r.totalLabel;
        if (r.artwork != null && r.glyph != null)
            loadArtwork(r.artwork, r.glyph);
    }

    private ModuleHost.Palette palette() {
        try {
            ModuleLoader.Loaded l =
                    CastHostState.enabledEnabler(activity);
            if (l != null) {
                HostBridge host = new HostBridge(
                        l.manifest.id, l.manifest.permissions);
                return CastUi.orDefault(host.palette(activity));
            }
        } catch (Throwable ignored) {}
        return CastUi.orDefault(null);
    }

    private void loadArtwork(ImageView artwork, ImageView glyph) {
        if (uri.isEmpty()) return;
        boolean smb = uri.toLowerCase(Locale.ROOT)
                .startsWith("smb://");
        MediaItem item = new MediaItem(
                title.isEmpty() ? "Cast" : title, uri,
                false, smb, 0);
        if (!item.isVideo()) return; // audio: glyph tile stays
        try {
            new ThumbnailLoader(activity).load(item, artwork,
                    smbUser, smbPass, () -> {
                        glyph.setVisibility(View.GONE);
                        Drawable d = artwork.getDrawable();
                        if (d instanceof BitmapDrawable) {
                            Bitmap bmp =
                                    ((BitmapDrawable) d).getBitmap();
                            if (bmp != null)
                                CastNotify.setArtwork(
                                        activity, bmp);
                        }
                    }, null);
        } catch (Throwable ignored) {}
    }

    private void seekBy(long deltaMs) {
        if (state == null) return;
        // 5.4.19: never bail on unknown duration — the
        // seek bar scrub reaches the engine, +-10 must too.
        long target = state.positionMs + deltaMs;
        if (state.durationMs > 0)
            target = Math.min(state.durationMs, target);
        target = Math.max(0, target);
        if (!bridge.seek(activity, target))
            Toast.makeText(activity,
                    "Seek is not available yet",
                    Toast.LENGTH_SHORT).show();
    }

    // ---- file / network information (2s refresh) ----

    private final Runnable infoRunnable = new Runnable() {
        @Override public void run() {
            if (closed) return;
            refreshInfo();
            main.postDelayed(this, 2000L);
        }
    };

    private void startInfoPoll() {
        main.removeCallbacks(infoRunnable);
        main.post(infoRunnable); }

    private void refreshInfo() {
        if (info == null || closed) return;
        CastInfo i = bridge.castInfo(activity);
        // Same snapshot notification publishes: times and
        // duration/size seeds never lag behind it.
        ModuleHost.CastState snap = bridge.state(activity);
        if (snap != null) {
            // 2 s poll heals icon + state line too (6.0.2).
            renderSnapshot(snap);
            if (i != null && i.durationMs <= 0)
                i.durationMs = snap.durationMs;
        }
        if (i != null) {
            if (i.fileSizeBytes <= 0 && fileSizeBytes > 0)
                i.fileSizeBytes = fileSizeBytes;
            if (i.durationMs <= 0 && knownDurationMs > 0)
                i.durationMs = knownDurationMs;
            i.deriveBitrates();
        }
        if (i == null || i.isEmpty()) {
            info.setText("Reading file information…");
            return;
        }
        info.setText(i.rows());
    }

    /** True when this exact file is already casting, so
     *  re-opening it shows the controller, never reloads. */
    static boolean isCastingSame(Context context, String uri) {
        if (uri == null || uri.isEmpty()
                || !uri.equals(CastNotify.uri)) return false;
        CastBridge bridge = bridgeFor(context);
        if (bridge == null) return false;
        ModuleHost.CastState s = bridge.state(context);
        return s != null && ("playing".equals(s.stage)
                || "paused".equals(s.stage)
                || "buffering".equals(s.stage)
                || "loading".equals(s.stage));
    }

    private void toggle() {
        if (state == null) return;
        // Decide from the last engine snapshot, never a
        // local optimistic stage (6.0.2).
        String stage = state.stage;
        String device = state.deviceName.isEmpty()
                ? "TV" : state.deviceName;
        switch (stage) {
            case "playing": case "buffering":
                // Instant flip on touch; loaded snapshot
                // after the command confirms/corrects.
                if (stateLine != null) stateLine.setText(
                        "Paused on " + device);
                renderPlayPauseTarget(false, "paused");
                wake();
                bridge.pause(activity);
                resync();
                break;
            case "paused":
                if (stateLine != null) stateLine.setText(
                        "Playing on " + device);
                renderPlayPauseTarget(true, "playing");
                bridge.play(activity);
                resync();
                break;
            case "ended": case "error":
                load(0);
                break;
            case "idle": case "discovering":
            case "device-lost": {
                long pos = state.positionMs;
                saveNow();
                close();
                callbacks.disconnectToLocal(pos);
                break;
            }
            default: // loading/selected: render truth
                resync();
                break;
        }
    }

    /** Real audio tracks from the casting engine. */
    private void showAudioPicker() {
        List<CastBridge.AudioTrack> tracks =
                bridge.audioTracks(activity);
        if (tracks == null || tracks.isEmpty()) {
            Toast.makeText(activity,
                    "Audio tracks are not available yet",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        String[] names = new String[tracks.size()];
        int checked = -1;
        for (int i = 0; i < tracks.size(); i++) {
            CastBridge.AudioTrack t = tracks.get(i);
            names[i] = t.name == null || t.name.trim().isEmpty()
                    ? "Track " + (i + 1) : t.name;
            if (t.current) checked = i;
        }
        new AlertDialog.Builder(activity)
                .setTitle("Audio")
                .setSingleChoiceItems(names, checked,
                        (dialog, which) -> {
                            dialog.dismiss();
                            poke();
                            boolean ok = bridge.setAudioTrack(
                                    activity,
                                    tracks.get(which).id);
                            if (!ok)
                                Toast.makeText(activity,
                                        "Couldn't switch audio track",
                                        Toast.LENGTH_SHORT).show();
                        })
                .setNegativeButton(android.R.string.cancel, null)
                .setOnDismissListener(d -> poke())
                .show();
    }

    /** Honest, like VLC: no subtitle switching while casting. */
    private void showSubtitleNote() {
        String message = subtitle == null || subtitle.isEmpty()
                ? "Subtitles not yet supported while casting"
                : "Subtitles not yet supported while casting. "
                        + "The same-name .vtt subtitle was sent "
                        + "when playback started.";
        new AlertDialog.Builder(activity)
                .setTitle("Subtitles")
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, null)
                .setOnDismissListener(d -> poke())
                .show();
    }
}
