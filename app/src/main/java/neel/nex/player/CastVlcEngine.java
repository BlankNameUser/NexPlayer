package neel.nex.player;

import android.content.Context;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.RendererDiscoverer;
import org.videolan.libvlc.RendererItem;
import org.videolan.libvlc.interfaces.IMedia;
import org.videolan.libvlc.interfaces.IVLCVout;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import neel.nex.player.modules.host.ModuleHost;

/** Host Cast engine (5.4.9, docs/CAST_HARD_PLAN.md §5–§11):
 *  VLC Android's Chromecast flow — RendererDiscoverer list +
 *  MediaPlayer.setRenderer() + sout chromecast chain feeding
 *  ORIGINAL media URIs; libVLC alone decides passthrough vs
 *  conversion. One dedicated LibVLC (VLC chromecast options
 *  + non-conflicting prefs, CastVlcOptions) and ONE
 *  long-lived MediaPlayer per session, as VLC's
 *  PlayerController: loads setMedia on the same player,
 *  selecting another TV mid-play switches the renderer
 *  live on that player, slaves are added after play.
 *  The player/instance are released only at stop, device
 *  lost, or idle shutdown — not per load (fresh-per-load
 *  was a divergence: sout/http state and the internal
 *  volume reset every load). VLC uses ONE singleton LibVLC
 *  for local + cast; ours is dedicated because the local
 *  player lives in activity chunks behind the module
 *  boundary — mitigation is option/lifecycle parity here
 *  (docs §22 diff table).
 *
 *  5.4.11 VLC-exact pass (Neel: copy VLC, no inventions):
 *  RendererDelegate/RendererLiveData/PlayerController paths
 *  copied — the selected RendererItem is retained (old one
 *  released), ItemDeleted only removes it from the list
 *  (selection survives mDNS flaps), network loss stops
 *  discovery and clears the renderer only when not playing,
 *  connect sets the renderer on the long-lived player at
 *  once, load is PlayerController.startPlayback order
 *  (event listener off, setMedia + parse() on IO, listener
 *  on, equalizer off, title display off, play, slaves).
 *  Deviations kept: dedicated cast LibVLC + module bridge
 *  (no PlaybackService singleton), state machine/error
 *  taxonomy/file log, stop = disconnect+stop combined.
 *
 *  5.4.12 crash-sequencing pass (Neel video: Displays +
 *  toast fine, SMB episode play -> dim/hang -> "keeps
 *  stopping", repeatable; VLC Android casts the same
 *  file/TV fine). This is an ADAPTED copy of VLC, not an
 *  exact one — the module is not the issue, the host
 *  lifecycle seams are (docs/CAST_HARD_PLAN.md §24):
 *  setRenderer only at player creation / on an actual
 *  selection change (per-load re-apply restarted the sout
 *  chain natively), releasePlayer never stop()s first
 *  (VLC PlayerController.release), the loaded Media is
 *  retained until replaced/stopped/error/end instead of
 *  released right after play(), SMB login options are
 *  skipped when the URI already carries userinfo, and a
 *  persisted redacted stage log (cast-stage.log) names
 *  where a crashed previous session died. The local
 *  player's teardown before a cast load moved off the
 *  main thread in PlayerStartChunk.
 *  Every control
 *  returns true only when the state machine accepted it.
 *  Failures carry the CastError taxonomy (code + stage),
 *  never a bare number, plus the cast-vlc.log tail on
 *  EncounteredError (no Java log API exists; the cast
 *  instance always file-logs, CastLogTail). Receiver volume
 *  is unreadable in libvlc 3.6.5 (getVolume is local
 *  software volume), so nothing polls it: the snapshot
 *  reports the user-set value only, else -1 unknown, and
 *  the player's internal volume is pinned to 100
 *  before load unless the user set one this session
 *  (CastVolume). The 500 ms tick is position/state only.
 *  Picked files reach libVLC as a named file path (real
 *  path or cache copy, CastUriResolver) with a :meta-title,
 *  never as an fd the TV would display as "fd://118".
 *
 *  Threading: ALL engine state is main-thread confined.
 *  Discovery start and media construction/resolution run on
 *  named background threads and post back with a generation
 *  token; stale completions are dropped. The SELECTED
 *  RendererItem is retained exactly as VLC's
 *  RendererLiveData.setValue does (old.release(),
 *  new.retain()); unselected items are list-only. */
final class CastVlcEngine implements CastBridge.Backend,
        RendererDiscoverer.EventListener {
    private static final long LOAD_TIMEOUT_MS = 30_000;
    private static final long TICK_MS = 500;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final CastStateMachine machine = new CastStateMachine();
    private final CastBroadcastGate broadcastGate =
            new CastBroadcastGate();
    // 6.0.2: stale sout events after a play/pause command
    // must not flip the machine (and both icons) back.
    private final CastIntentLatch intentLatch =
            new CastIntentLatch();
    private final Map<String, ModuleHost.CastListener> listeners =
            new LinkedHashMap<>();
    private final List<RendererDiscoverer> discoverers =
            new ArrayList<>();
    private final Map<String, RendererItem> items =
            new LinkedHashMap<>();

    // Main-thread confined unless marked volatile.
    private Context app;
    private volatile LibVLC libVlc;
    private MediaPlayer player;
    /** 5.4.13: latch for the latest async cast-player
     *  release, so a local engine start (disconnect-to-
     *  local, or play after DISCONNECT) can sequence after
     *  it instead of overlapping the sout teardown — the
     *  residual seam named in docs §24. */
    private volatile CountDownLatch releaseLatch;
    private RendererItem selected;
    private String selectedId = "";
    /** Renderer id last applied to the CURRENT player via
     *  setRenderer; null = nothing applied to it yet.
     *  Guards the per-load re-apply (CastStageLog). */
    private String appliedRendererId;
    /** Media currently handed to the player, retained
     *  until a new load's setMedia succeeds or the
     *  session stops/errors/ends — never released right
     *  after play() while sout is starting. */
    private Media loadedMedia;
    /** Stage a previous process died at, from
     *  cast-stage.log; surfaced in the snapshot error
     *  (diagnostics) until a connect succeeds. */
    private String previousSessionStage = "";
    private boolean stageLogChecked;
    private CastError lastError;
    private final CastVolume volumeModel = new CastVolume();
    private boolean volumeApplyPending;
    private boolean discoveryStarted;
    private boolean discoveryStarting;
    private ConnectivityManager.NetworkCallback networkCallback;
    private int audiotrackSessionId;
    private WifiManager.MulticastLock multicastLock;
    private CastUriResolver.Resolved heldMedia;
    private CastUriResolver.Resolved heldSubtitle;
    private boolean reachedPlaying;
    private String loadScheme = "";
    // 5.4.18 progress (VLC PlayerController model): position
    // and length come from TimeChanged/LengthChanged events
    // seeded with media.duration at load — polling
    // getTime()/getLength() returns 0 under sout, which froze
    // the cast UI at 0:00/-0:00 and deadened seek buttons.
    private long knownPositionMs, knownDurationMs;
    private long positionEventAtMs; // wall clock of last event
    private boolean seekable = true;
    private String loadTitle = "";
    private long loadFileSizeBytes;
    private long lastSentBytes = -1, lastSentAtMs;
    private double sendBytesPerSec = -1;
    private long lastTxBytes = -1, lastTxAtMs;
    private Runnable loadTimeout;
    private Runnable tick;
    private volatile ModuleHost.CastState lastSnapshot =
            new ModuleHost.CastState(false, "", "", "idle",
                    0, 0, -1, false, 0, "", "idle");

    // ---- main-thread confinement ----

    /** Run on main, synchronously when called off it, so the
     *  boolean results stay honest. False on timeout. */
    private boolean onMain(Runnable action) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run();
            return true;
        }
        CountDownLatch done = new CountDownLatch(1);
        main.post(() -> {
            try { action.run(); } finally { done.countDown(); }
        });
        try {
            return done.await(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private boolean onMainBool(java.util.function.BooleanSupplier s) {
        AtomicBoolean result = new AtomicBoolean(false);
        return onMain(() -> result.set(s.getAsBoolean()))
                && result.get();
    }

    // ---- discovery (§5): retryable, multicast lock held ----

    private void ensureDiscovery(Context context) {
        app = context.getApplicationContext();
        checkPreviousStageLog();
        registerNetworkCallback();
        if (discoveryStarted || discoveryStarting) return;
        discoveryStarting = true;
        stage("discovery-start");
        acquireMulticastLock();
        final Context ctx = app;
        new Thread(() -> {
            List<RendererDiscoverer> started = new ArrayList<>();
            try {
                LibVLC vlc = libVlc;
                if (vlc == null) {
                    // 5.4.13 overlap gate: drop the static
                    // SMB-browse/DLNA LibVLC instances before
                    // creating the cast one (sequenced here,
                    // off main; VLC has one singleton).
                    stage("shared-libvlc");
                    // Fresh instance, fresh log: truncate
                    // cast-vlc.log so an error tail can only
                    // ever describe this instance's session.
                    truncateCastLog(ctx);
                    vlc = SharedLibVlc.get(ctx); stage("libvlc-create-end");
                    libVlc = vlc;
                }
                for (RendererDiscoverer.Description d
                        : RendererDiscoverer.list(vlc)) {
                    RendererDiscoverer rd =
                            new RendererDiscoverer(vlc, d.name);
                    rd.setEventListener(this);
                    started.add(rd);
                    for (int i = 0; i < 5; i++) {
                        if (!rd.isReleased() && rd.start()) break;
                        Thread.sleep(1000);
                    }
                }
                main.post(() -> {
                    discoveryStarting = false;
                    discoveryStarted = true;
                    discoverers.addAll(started);
                    machine.transition(
                            CastStateMachine.Event.START_DISCOVERY);
                    broadcastDevices();
                    broadcastState();
                });
            } catch (Exception e) {
                for (RendererDiscoverer rd : started) {
                    try { rd.stop(); } catch (Exception ignored) {}
                    try { rd.release(); } catch (Exception ignored) {}
                }
                // Failure is retryable: flags reset, lock dropped,
                // next startDiscovery tries again (§5, gap G9).
                main.post(() -> {
                    discoveryStarting = false;
                    discoveryStarted = false;
                    releaseMulticastLock();
                    lastError = new CastError(
                            CastError.Code.E_DISCOVERY,
                            e.getClass().getSimpleName());
                    broadcastState();
                });
            }
        }, "cast-vlc-discovery").start();
    }

    private ArrayList<String> castOptions(Context ctx) {
        Prefs prefs = new Prefs(ctx);
        CastVlcOptions.Params p = new CastVlcOptions.Params();
        // No hwAccel/audioOut: cast never forces --avcodec-hw
        // or --aout (sout err9, CastVlcOptions doc).
        p.networkCachingMs = prefs.networkCachingMs();
        p.deblocking = PlayerEngineChunk.deblockingValue();
        p.subSize = prefs.subSize();
        p.subBold = prefs.subBold();
        p.customOptions = prefs.customVlcOptions();
        p.preferSmb1 = prefs.preferSmb1();
        p.keystoreFile = new File(
                ctx.getDir("keystore", Context.MODE_PRIVATE),
                "file").getAbsolutePath();
        p.logFile = castLogFile(ctx).getAbsolutePath();
        // VLC generates one audiotrack session id per
        // process and passes it in libOptions.
        if (audiotrackSessionId == 0) {
            try {
                AudioManager am = (AudioManager) ctx
                        .getSystemService(Context.AUDIO_SERVICE);
                if (am != null)
                    audiotrackSessionId =
                            am.generateAudioSessionId();
            } catch (Exception ignored) {}
        }
        p.audiotrackSessionId = audiotrackSessionId;
        return CastVlcOptions.libOptions(p);
    }

    /** The cast instance's own log file — never the local
     *  player's vlc.log, so tails never mix sessions. */
    private static File castLogFile(Context ctx) {
        return new File(ctx.getCacheDir(), "cast-vlc.log");
    }

    private static void truncateCastLog(Context ctx) {
        try (RandomAccessFile f = new RandomAccessFile(
                castLogFile(ctx), "rw")) {
            f.setLength(0);
        } catch (Exception ignored) {
            // Logging must never block discovery/casting.
        }
    }

    /** Filtered tail of cast-vlc.log for an error detail
     *  (CastLogTail); "" when unreadable/nothing relevant.
     *  Reads only the last 64 KB — the failure is at the
     *  end, and the file can grow over a long session. */
    private String castLogTail() {
        Context ctx = app;
        if (ctx == null) return "";
        try (RandomAccessFile f = new RandomAccessFile(
                castLogFile(ctx), "r")) {
            long len = f.length();
            long from = Math.max(0, len - 65536);
            byte[] buf = new byte[(int) (len - from)];
            f.seek(from);
            f.readFully(buf);
            return CastLogTail.summarize(
                    new String(buf, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return "";
        }
    }

    // ---- persisted stage log (5.4.12 crash diagnostics) ----

    private static File castStageFile(Context ctx) {
        return new File(ctx.getCacheDir(), "cast-stage.log");
    }

    /** First engine touch per process: read the previous
     *  session's last stage (a native crash writes no clean
     *  marker), remember it for the snapshot/diagnostics,
     *  then start this process's log fresh. Main thread. */
    private void checkPreviousStageLog() {
        if (stageLogChecked || app == null) return;
        stageLogChecked = true;
        try {
            File f = castStageFile(app);
            if (f.isFile()) {
                byte[] buf = new byte[(int) Math.min(
                        f.length(), 65536)];
                try (RandomAccessFile r =
                        new RandomAccessFile(f, "r")) {
                    r.seek(Math.max(0, f.length() - buf.length));
                    r.readFully(buf);
                }
                previousSessionStage = CastStageLog
                        .previousStage(new String(buf,
                                StandardCharsets.UTF_8));
                String tail = castLogTail();
                if (!previousSessionStage.isEmpty()
                        && !tail.isEmpty())
                    previousSessionStage += " | vlc: " + tail;
                try (RandomAccessFile w =
                        new RandomAccessFile(f, "rw")) {
                    w.setLength(0);
                }
            }
        } catch (Exception ignored) {
            // Diagnostics must never block discovery/casting.
        }
    }

    /** Append+flush one redacted stage line. Called from
     *  main and the load thread; synchronized so lines
     *  never interleave. Scheme only, never a URI. */
    private void stage(String stage) { stage(stage, ""); }

    private void stage(String stage, String scheme) {
        Context ctx = app;
        if (ctx == null) return;
        synchronized (CastVlcEngine.class) {
            try (FileOutputStream out = new FileOutputStream(
                    castStageFile(ctx), true)) {
                out.write(CastStageLog.line(stage, scheme)
                        .getBytes(StandardCharsets.UTF_8));
                out.flush();
            } catch (Exception ignored) {}
        }
    }

    /** Session ended through stop/disconnect/device-lost:
     *  the clean marker the next process checks for. */
    private void stageCleanShutdown() {
        stage(CastStageLog.CLEAN);
        previousSessionStage = "";
    }

    /** VLC RendererDelegate: discovery follows the network
     *  (connected -> start, lost -> stop + clear renderers,
     *  renderer dropped when not playing). Ours is on-demand
     *  (listener/session) rather than app-wide, but while
     *  wanted it follows the same network rule: loss stops
     *  discovery and clears the list, return restarts it.
     *  A playing session is left to sout to end/error; a
     *  merely-selected TV is device-lost. */
    private void registerNetworkCallback() {
        if (networkCallback != null || app == null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) app
                    .getSystemService(
                            Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            networkCallback =
                    new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network n) {
                    main.post(() -> {
                        if (!listeners.isEmpty()
                                || selected != null)
                            ensureDiscovery(app);
                    });
                }
                @Override public void onLost(Network n) {
                    main.post(CastVlcEngine.this::onNetworkLost);
                }
            };
            cm.registerDefaultNetworkCallback(networkCallback);
        } catch (Exception ignored) {
            networkCallback = null;
        }
    }

    private void unregisterNetworkCallback() {
        if (networkCallback == null || app == null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) app
                    .getSystemService(
                            Context.CONNECTIVITY_SERVICE);
            if (cm != null)
                cm.unregisterNetworkCallback(networkCallback);
        } catch (Exception ignored) {}
        networkCallback = null;
    }

    /** RendererDelegate.stop() copied: stop discoverers,
     *  clear the list, and clear the renderer only when not
     *  playing (VLC: isAppStarted() || !isPlaying). A playing
     *  cast is left to sout to end/error. */
    private void onNetworkLost() {
        for (RendererDiscoverer rd : discoverers) {
            try { rd.stop(); } catch (Exception ignored) {}
            try { rd.release(); } catch (Exception ignored) {}
        }
        discoverers.clear();
        items.clear();
        discoveryStarted = false;
        releaseMulticastLock();
        broadcastDevices();
        if (selected != null && !machine.ticking()
                && machine.state()
                        != CastStateMachine.State.LOADING)
            deviceLost(selected.displayName);
        else
            broadcastState();
    }

    private void acquireMulticastLock() {
        try {
            if (multicastLock == null) {
                WifiManager wifi = (WifiManager) app
                        .getSystemService(Context.WIFI_SERVICE);
                if (wifi == null) return;
                multicastLock = wifi.createMulticastLock(
                        "nexplayer-cast");
                multicastLock.setReferenceCounted(false);
            }
            if (!multicastLock.isHeld()) multicastLock.acquire();
        } catch (Exception ignored) {
            // Discovery may still work; never block on the lock.
        }
    }

    private void releaseMulticastLock() {
        try {
            if (multicastLock != null && multicastLock.isHeld())
                multicastLock.release();
        } catch (Exception ignored) {}
    }

    /** Screen closed and no session: stop discovery, drop the
     *  lock and the instance so prefs are re-read next time. */
    private void shutdownDiscoveryIfIdle() {
        if (!listeners.isEmpty() || selected != null) return;
        for (RendererDiscoverer rd : discoverers) {
            try { rd.stop(); } catch (Exception ignored) {}
            try { rd.release(); } catch (Exception ignored) {}
        }
        discoverers.clear();
        items.clear();
        discoveryStarted = false;
        releaseMulticastLock();
        unregisterNetworkCallback();
        // VLCInstance is a process singleton, never released
        // on idle; ours stays too (releasing it raced the
        // async player release and dropped the renderer).
        broadcastDevices();
    }

    /** RendererDelegate.onEvent copied: ItemAdded adds,
     *  ItemDeleted removes from the list ONLY. VLC never
     *  clears PlaybackService.renderer on a delete — mDNS
     *  flaps delete+re-add the same TV, and clearing the
     *  selection here was a root cause of cast-selected
     *  files playing locally. The retained selected item
     *  stays valid across the flap. */
    @Override public void onEvent(RendererDiscoverer.Event event) {
        if (event == null || event.getItem() == null) return;
        RendererItem item = event.getItem();
        // Capture identity fields on the callback thread;
        // the item itself is only retained if selected.
        String id = item.name + "|" + item.type;
        int type = event.type;
        main.post(() -> {
            if (type == RendererDiscoverer.Event.ItemAdded) {
                // Replacement audit (5.4.12): list items are
                // NOT retained by us (only the selected one
                // is, setSelected), so a replaced list entry
                // is never released here — releasing it could
                // double-release the selected item when the
                // re-added instance is the selected one. The
                // discoverer owns unselected items, as in
                // VLC's LiveDataset.
                items.put(id, item);
                broadcastDevices();
            } else if (type
                    == RendererDiscoverer.Event.ItemDeleted) {
                // Only drop the list entry if it is still
                // this instance (a re-add may have replaced it).
                if (items.get(id) == item) items.remove(id);
                broadcastDevices();
            }
        });
    }

    /** RendererLiveData.setValue copied: release the old
     *  selected item, retain the new one. Every selection
     *  change goes through here. */
    private void setSelected(RendererItem item, String id) {
        // Same item re-selected: no retain/release pair at
        // all (VLC's setValue releases+retains even then;
        // the no-op is the crash-safe equivalent).
        if (item == selected) {
            selectedId = item == null ? "" : id;
            return;
        }
        // Retain the new item BEFORE releasing the old, so
        // a re-added instance of the same TV never drops
        // to zero refs mid-switch. clearSelected() lands
        // here with item == null and releases exactly once.
        if (item != null) {
            try { item.retain(); } catch (Exception ignored) {}
        }
        if (selected != null) {
            try { selected.release(); } catch (Exception ignored) {}
        }
        selected = item;
        selectedId = item == null ? "" : id;
    }

    private void clearSelected() { setSelected(null, ""); }

    private void deviceLost(String displayName) {
        intentLatch.clear();
        CastLibVlcGate.clearExclusive();
        if (!machine.transition(
                CastStateMachine.Event.DEVICE_LOST)) return;
        cancelTimeoutAndTick();
        releasePlayer();
        closeHeld();
        lastError = new CastError(CastError.Code.E_DEVICE_LOST,
                displayName);
        stage("device-lost");
        stageCleanShutdown();
        clearSelected();
        volumeModel.sessionEnded();
        broadcastState();
    }

    @Override public ModuleHost.CastSearch startDiscovery(
            Context context, String moduleId,
            ModuleHost.CastListener listener) {
        onMain(() -> {
            listeners.put(moduleId, listener);
            ensureDiscovery(context);
            main.post(() -> {
                listener.onDevices(deviceList());
                deliverSnapshot(moduleId, listener);
            });
        });
        return () -> onMain(() -> {
            listeners.remove(moduleId);
            shutdownDiscoveryIfIdle();
        });
    }

    @Override public boolean registerListener(Context context,
            String moduleId, ModuleHost.CastListener listener) {
        return onMainBool(() -> {
            if (listener == null) {
                listeners.remove(moduleId);
                shutdownDiscoveryIfIdle();
            } else {
                listeners.put(moduleId, listener);
                ensureDiscovery(context);
                // Force-deliver the current snapshot to the
                // new listener (6.0.2): a deduped broadcast
                // starved late registrants while paused
                // (frozen position = identical tick key),
                // leaving their icon static.
                main.post(() ->
                        deliverSnapshot(moduleId, listener));
            }
            return true;
        });
    }

    // ---- connect: PlaybackService.renderer.value = item ----

    @Override public boolean connect(Context context,
                                     String deviceId) {
        return onMainBool(() -> {
            ensureDiscovery(context);
            RendererItem item = items.get(deviceId);
            String id = deviceId;
            if (item == null) {
                // Tolerate a bare name from older module state.
                for (Map.Entry<String, RendererItem> e
                        : items.entrySet())
                    if (e.getValue().name.equals(deviceId)
                            || e.getValue().displayName
                                    .equals(deviceId)) {
                        item = e.getValue();
                        id = e.getKey();
                        break;
                    }
            }
            if (item == null || libVlc == null) {
                lastError = new CastError(
                        CastError.Code.E_NO_DEVICE, deviceId);
                broadcastState();
                return false;
            }
            if (id.equals(selectedId)
                    && machine.state()
                            == CastStateMachine.State.SELECTED)
                return true; // re-pick same TV while idle: no-op
            // Live renderer switch (VLC PlayerController.
            // setRenderer on the long-lived player): picking
            // another TV while buffering/playing/paused moves
            // the sout chain to it without stopping playback,
            // a new load, or a state reset. The user-sent
            // volume carries (same internal volume).
            if (player != null && !player.isReleased()
                    && machine.ticking()) {
                if (id.equals(selectedId)) return true;
                setSelected(item, id);
                lastError = null;
                stage("connect");
                // PlayerController.setRenderer copied: the
                // one live-switch call, on an actual change.
                if (CastStageLog.rendererNeedsApply(
                        appliedRendererId, id)) {
                    stage("renderer-apply");
                    try { player.setRenderer(item); }
                    catch (Exception ignored) {}
                    appliedRendererId = id;
                    stage("renderer-apply-done");
                }
                broadcastState();
                return true;
            }
            if (!machine.transition(
                    CastStateMachine.Event.DEVICE_SELECTED)) {
                lastError = new CastError(
                        CastError.Code.E_BUSY_DROPPED,
                        "select while " + machine.stageName());
                return false;
            }
            cancelTimeoutAndTick();
            closeHeld();
            setSelected(item, id);
            lastError = null;
            stage("connect");
            // Diagnostics already broadcast the previous
            // session's stage at discovery; a fresh connect
            // supersedes it in the snapshot.
            previousSessionStage = "";
            volumeModel.sessionEnded();
            reachedPlaying = false;
            ensurePlayer();
            broadcastState();
            return true;
        });
    }

    /** The ONE long-lived player of this session (VLC
     *  PlayerController): created once with the renderer
     *  set before any media, digital output off (VLC
     *  default pref), no forced aout (VLC default aaudio =
     *  no setAudioOutput call), then reused for every load
     *  and live renderer switch. Released only at stop /
     *  device lost / idle shutdown. */
    private void ensurePlayer() {
        if (player == null || player.isReleased()) {
            // PlayerController.newMediaPlayer copied:
            // MediaPlayer(singleton) + digital output pref +
            // setRenderer(current renderer) at creation.
            player = new MediaPlayer(libVlc);
            appliedRendererId = null;
            try {
                player.setAudioDigitalOutputEnabled(false);
            } catch (Exception ignored) {}
            player.setEventListener(playerListener);
        }
        // setRenderer ONLY at creation and on an actual
        // selection change (VLC: newMediaPlayer +
        // PlayerController.setRenderer on renderer change).
        // Re-applying it on every load restarted the sout
        // chain natively — a prime crash suspect (5.4.12).
        if (CastStageLog.rendererNeedsApply(
                appliedRendererId, selectedId)) {
            stage("renderer-apply");
            try { player.setRenderer(selected); }
            catch (Exception ignored) {}
            appliedRendererId = selectedId;
            // 5.4.15: done marker — without it a select-
            // then-close read as death at renderer-apply.
            stage("renderer-apply-done");
        }
    }

    /** PlayerController: the controller is the player's
     *  event listener; startPlayback nulls it while media
     *  is set+parsed on IO, then restores it. Events are
     *  marshalled to main (VLC: event channel on Main). */
    private final MediaPlayer.EventListener playerListener =
            event -> {
        final MediaPlayer mine = player;
        if (mine == null) return;
        // Capture payloads now (VLC PlayerController reads
        // timeChanged/lengthChanged/seekable off the event).
        final int type = event.type;
        final long arg = type == MediaPlayer.Event.TimeChanged
                ? event.getTimeChanged()
                : type == MediaPlayer.Event.LengthChanged
                ? event.getLengthChanged() : 0;
        final float posFrac =
                type == MediaPlayer.Event.PositionChanged
                ? event.getPositionChanged() : -1f;
        final boolean seek = type
                == MediaPlayer.Event.SeekableChanged
                && event.getSeekable();
        main.post(() -> {
            if (player != mine) return;
            onPlayerEvent(type, arg, posFrac, seek);
        });
    };

    private void onPlayerEvent(int type, long arg,
                               float posFrac, boolean seek) {
        // Progress events: record, let the 500ms tick
        // broadcast (never broadcast per event).
        switch (type) {
            case MediaPlayer.Event.TimeChanged:
                if (arg >= 0) {
                    knownPositionMs = arg;
                    positionEventAtMs =
                            System.currentTimeMillis();
                    // Real progress while "buffering" means
                    // it IS playing (sout may never emit
                    // Playing): promote so play/pause +
                    // notification show pause, not spinner.
                    if (machine.state()
                            == CastStateMachine.State.BUFFERING
                            && intentLatch
                                .allowProgressPromotion(
                                    System.currentTimeMillis())
                            && machine.transition(
                                CastStateMachine.Event.PLAYING)) {
                        reachedPlaying = true;
                        cancelLoadTimeout();
                        startTick();
                        broadcastState();
                    }
                }
                return;
            case MediaPlayer.Event.LengthChanged:
                if (arg > 0) knownDurationMs = arg;
                broadcastState();
                return;
            case MediaPlayer.Event.PositionChanged:
                if (posFrac >= 0 && knownDurationMs > 0) {
                    knownPositionMs = Math.min(knownDurationMs,
                            (long) (posFrac * knownDurationMs));
                    positionEventAtMs =
                            System.currentTimeMillis();
                }
                return;
            case MediaPlayer.Event.SeekableChanged:
                seekable = seek;
                return;
            default:
                break;
        }
        switch (type) {
            case MediaPlayer.Event.Playing:
                stage("event-playing"); break;
            case MediaPlayer.Event.Paused:
                stage("event-paused"); break;
            case MediaPlayer.Event.Buffering:
                stage("event-buffering"); break;
            case MediaPlayer.Event.EndReached:
                stage("event-ended"); break;
            case MediaPlayer.Event.EncounteredError:
                stage("event-error"); break;
            default: break;
        }
        // 6.0.2 stale-event guard: a contradicting event
        // inside the command-intent window is queued sout
        // noise, not truth. Ignore the transition and
        // force-broadcast the real snapshot so every
        // surface icon heals to it at once.
        long nowMs = System.currentTimeMillis();
        if ((type == MediaPlayer.Event.Playing
                || type == MediaPlayer.Event.Buffering)
                && intentLatch.ignorePlayingEvent(nowMs)) {
            broadcastState(true);
            return;
        }
        if (type == MediaPlayer.Event.Paused
                && intentLatch.ignorePausedEvent(nowMs)) {
            broadcastState(true);
            return;
        }
        switch (type) {
            case MediaPlayer.Event.Playing:
                CastLibVlcGate.clearExclusive();
                if (machine.transition(
                        CastStateMachine.Event.PLAYING)) {
                    reachedPlaying = true;
                    lastError = null;
                    cancelLoadTimeout();
                    applyPendingVolume();
                    startTick();
                }
                break;
            case MediaPlayer.Event.Paused:
                CastLibVlcGate.clearExclusive();
                if (machine.transition(
                        CastStateMachine.Event.PAUSED)) {
                    cancelLoadTimeout();
                    startTick();
                }
                break;
            case MediaPlayer.Event.Buffering:
                CastLibVlcGate.clearExclusive();
                if (machine.transition(
                        CastStateMachine.Event.BUFFERING)) {
                    applyPendingVolume();
                    startTick();
                }
                break;
            case MediaPlayer.Event.EndReached:
                intentLatch.clear();
                CastLibVlcGate.clearExclusive();
                if (machine.transition(
                        CastStateMachine.Event.END_REACHED)) {
                    cancelTimeoutAndTick();
                    releaseLoadedMedia();
                    closeHeld();
                }
                break;
            case MediaPlayer.Event.EncounteredError:
                intentLatch.clear();
                CastLibVlcGate.clearExclusive();
                if (machine.transition(
                        CastStateMachine.Event.ERROR)) {
                    cancelTimeoutAndTick();
                    releaseLoadedMedia();
                    closeHeld();
                    lastError = CastError.encountered(
                            reachedPlaying, loadScheme)
                            .withLogTail(castLogTail());
                }
                break;
            default:
                return; // Stopped etc.: we drive those ourselves
        }
        broadcastState();
    }

    // ---- load (§8): resolve + parse off-main, play on main ----

    @Override public boolean load(Context context,
                                  CastBridge.LoadParams p) {
        return onMainBool(() -> {
            if (selected == null || libVlc == null) {
                lastError = new CastError(
                        CastError.Code.E_NOT_SELECTED, "");
                broadcastState();
                return false;
            }
            if (!machine.canLoad()) {
                // Dropped, never queued (§7); log-only error.
                lastError = new CastError(
                        CastError.Code.E_BUSY_DROPPED,
                        "load while " + machine.stageName());
                broadcastState();
                return false;
            }
            intentLatch.clear();
            machine.transition(CastStateMachine.Event.LOAD);
            // VLC resetPlaybackState(time, media.duration):
            // seed progress at load; duration refines from
            // the parsed media / LengthChanged.
            knownPositionMs = Math.max(0, p.startPositionMs);
            knownDurationMs = p.durationMs;
            positionEventAtMs = System.currentTimeMillis();
            seekable = true;
            loadTitle = p.title;
            loadFileSizeBytes = p.fileSizeBytes;
            lastSentBytes = -1;
            lastTxBytes = -1;
            sendBytesPerSec = -1;
            final int generation = machine.generation();
            cancelTimeoutAndTick();
            closeHeld();
            // 5.4.15: apply only a user-set volume. VLC
            // never pins internal volume before play; the
            // 5.4.7 pin-to-100 was a divergence at sout
            // start. Unknown stays unknown (no bluff).
            volumeApplyPending = volumeModel.reported() >= 0;
            lastError = null;
            reachedPlaying = false;
            loadScheme = CastError.schemeOf(p.url);
            stage("load-submit", loadScheme);
            // Same long-lived player for every load incl.
            // retry/replay. ensurePlayer applies the
            // renderer only at creation / on change — a
            // repeat load never re-applies it (5.4.12).
            ensurePlayer();
            final MediaPlayer mine = player;
            final LibVLC vlc = libVlc;
            final Context ctx = app;
            final boolean rendererApplied = selected != null;
            final String hwMode = new Prefs(ctx).hwAccel();
            // PlayerController.startPlayback copied:
            // mediaplayer.setEventListener(null) first.
            try { mine.setEventListener(null); }
            catch (Exception ignored) {}
            broadcastState();
            // No load timeout yet: resolving a picked file can
            // mean copying it to cache, which legitimately
            // takes longer than the receiver-start timeout.
            // The timeout starts when play() is issued below.
            new Thread(() -> {
                // 5.4.13 overlap gate: the user may have
                // browsed SMB/DLNA since selecting the TV,
                // recreating those static instances. Drop
                // them (waiting out any in-flight browse)
                // and suppress recreation until this load
                // is playing/errored, so the sout start
                // never overlaps another LibVLC.
                stage("shared-libvlc-load", loadScheme);
                Media media = null;
                CastUriResolver.Resolved mediaRes = null;
                CastUriResolver.Resolved subRes = null;
                try {
                    mediaRes = CastUriResolver.resolve(
                            ctx, p.url, p.title);
                    stage("resolve-ok", loadScheme);
                    // Always a named path/URI (real path, cache
                    // copy, smb/http) — never Media(fd), whose
                    // fd:// MRL the TV displayed verbatim.
                    media = new Media(vlc,
                            Uri.parse(mediaRes.libVlcUri));
                    String title = p.title.isEmpty()
                            ? mediaRes.displayName : p.title;
                    // PlaybackController media options +
                    // VLCOptions.setMediaOptions(hasRenderer).
                    for (String opt : CastVlcOptions.mediaOptions(
                            p.startPositionMs, title, hwMode))
                        media.addOption(opt);
                    // SMB login as media options ONLY when
                    // neither the original nor the resolved
                    // URI carries userinfo (5.4.12: the old
                    // code said this but never checked, so
                    // credentials were duplicated against
                    // the userinfo libVLC already reads).
                    // Same option names the local player
                    // passes as instance options. Values
                    // never logged.
                    if ("smb".equals(loadScheme)
                            && !p.smbUser.isEmpty()
                            && !CastStageLog.hasUserinfo(p.url)
                            && !CastStageLog.hasUserinfo(
                                    mediaRes.libVlcUri)) {
                        media.addOption(":smb-user=" + p.smbUser);
                        media.addOption(":smb-pwd=" + p.smbPass);
                        if (!p.smbDomain.isEmpty())
                            media.addOption(
                                    ":smb-domain=" + p.smbDomain);
                    }
                    // VLCOptions.setMediaOptions HW copy:
                    // disabled (false,false), full/decoding
                    // (true,true), auto = no call.
                    try {
                        // 5.4.15 VLC-exact setMediaOptions:
                        // AUTOMATIC (and any non-full pref
                        // here) = NO call at all. NexPlayer's
                        // pref defaults "full", which forced
                        // HW decode into sout where VLC's
                        // automatic default lets libVLC pick
                        // the decoder that can feed the
                        // transcode scaler. Only an explicit
                        // disabled/decoding choice is honoured;
                        // decoding adds :no-*-dr in
                        // mediaOptions, as VLC does.
                        if ("disabled".equals(hwMode))
                            media.setHWDecoderEnabled(false, false);
                        else if ("decoding".equals(hwMode))
                            media.setHWDecoderEnabled(true, true);
                    } catch (Exception ignored) {}
                    if (!p.subtitleUrl.isEmpty())
                        subRes = CastUriResolver.resolve(
                                ctx, p.subtitleUrl);
                    // PlayerController.startPlayback copied:
                    // on IO, mediaplayer.media = media.apply
                    // { if (hasRenderer) parse() }.
                    final Media ready = media;
                    final CastUriResolver.Resolved heldM = mediaRes;
                    final CastUriResolver.Resolved heldS = subRes;
                    media = null;
                    mediaRes = null;
                    subRes = null;
                    // Guarded setMedia+parse (5.4.12): a
                    // released player/media or a stale
                    // generation must never reach native.
                    boolean appliedToPlayer = false;
                    if (generation == machine.generation()
                            && player == mine
                            && !mine.isReleased()
                            && !ready.isReleased()) {
                        stage("media-create-end", loadScheme);
                        stage("set-media", loadScheme);
                        mine.setMedia(ready);
                        appliedToPlayer = true;
                        if (rendererApplied
                                && !ready.isReleased()) {
                            stage("parse-start", loadScheme);
                            ready.parse();
                            stage("parse-end", loadScheme);
                            try {
                                long d = ready.getDuration();
                                if (d > 0) main.post(() -> {
                                    if (generation
                                            == machine.generation())
                                        if (d > knownDurationMs) knownDurationMs = d;
                                });
                            } catch (Exception ignored) {}
                            try {
                                java.io.File f = new java.io.File(
                                        android.net.Uri.parse(
                                                heldM.libVlcUri)
                                                .getPath());
                                if (f.isFile() && f.length() > 0)
                                    loadFileSizeBytes = f.length();
                            } catch (Exception ignored) {}
                        }
                    }
                    final boolean applied = appliedToPlayer;
                    main.post(() -> {
                        if (!applied
                                || generation
                                        != machine.generation()
                                || player != mine
                                || mine.isReleased()
                                || ready.isReleased()) {
                            if (loadedMedia != ready
                                    && !ready.isReleased())
                                ready.release();
                            heldM.close();
                            if (heldS != null) heldS.close();
                            return; // stale: dropped
                        }
                        // New setMedia succeeded: only NOW is
                        // the previous media released, and the
                        // new one retained in its place
                        // (5.4.12 — no release right after
                        // play() while sout is starting).
                        releaseLoadedMedia();
                        loadedMedia = ready;
                        heldMedia = heldM;
                        heldSubtitle = heldS;
                        // startPlayback tail copied: listener
                        // back, equalizer off, video title
                        // display disabled, play, THEN slaves
                        // (setSlaves after startPlayback).
                        mine.setEventListener(playerListener);
                        try { mine.setEqualizer(null); }
                        catch (Exception ignored) {}
                        try {
                            mine.setVideoTitleDisplay(
                                    MediaPlayer.Position.Disable, 0);
                        } catch (Exception ignored) {}
                        applyPendingVolume();
                        // Diagnostics (redacted): scheme only,
                        // never URI/userinfo.
                        android.util.Log.i("NexCast",
                                "load scheme=" + loadScheme
                                + " rendererApplied="
                                + (rendererApplied ? "Y" : "N"));
                        stage("play", loadScheme);
                        mine.play();
                        stage("play-return", loadScheme);
                        if (heldS != null
                                && !mine.isReleased()) {
                            // VLC setSlaves: player.addSlave
                            // after startPlayback, not
                            // media.addSlave.
                            try {
                                mine.addSlave(
                                        IMedia.Slave.Type.Subtitle,
                                        android.net.Uri.parse(
                                                heldS.slaveUri()),
                                        true);
                            } catch (Exception ignored) {}
                        }
                        // ready stays retained as loadedMedia
                        // until replaced/stopped/error/end.
                        startLoadTimeout(generation);
                        applyPendingVolume();
                    });
                } catch (CastError e) {
                    if (media != null) media.release();
                    if (mediaRes != null) mediaRes.close();
                    if (subRes != null) subRes.close();
                    main.post(() -> failLoad(generation, e));
                } catch (Exception e) {
                    if (media != null) media.release();
                    if (mediaRes != null) mediaRes.close();
                    if (subRes != null) subRes.close();
                    main.post(() -> failLoad(generation,
                            CastError.encountered(false,
                                    loadScheme)));
                }
            }, "cast-vlc-load").start();
            return true;
        });
    }

    private void failLoad(int generation, CastError error) {
        CastLibVlcGate.clearExclusive();
        if (generation != machine.generation()) return;
        stage("load-failed", loadScheme);
        if (player != null) {
            try { player.setEventListener(playerListener); }
            catch (Exception ignored) {}
        }
        if (machine.transition(CastStateMachine.Event.ERROR)) {
            cancelTimeoutAndTick();
            releaseLoadedMedia();
            closeHeld();
            lastError = error;
            broadcastState();
        }
    }

    /** Release the retained loaded media exactly once.
     *  Main thread (loadedMedia is main-confined). */
    private void releaseLoadedMedia() {
        Media m = loadedMedia;
        loadedMedia = null;
        if (m != null && !m.isReleased()) {
            try { m.setEventListener(null); }
            catch (Exception ignored) {}
            try { m.release(); } catch (Exception ignored) {}
        }
    }

    private void startLoadTimeout(int generation) {
        cancelLoadTimeout();
        loadTimeout = () -> {
            if (generation != machine.generation()) return;
            CastStateMachine.State s = machine.state();
            if (s != CastStateMachine.State.LOADING
                    && s != CastStateMachine.State.BUFFERING)
                return;
            if (machine.transition(
                    CastStateMachine.Event.ERROR)) {
                stage("load-timeout", loadScheme);
                cancelTick();
                if (player != null && !player.isReleased()) {
                    try { player.stop(); }
                    catch (Exception ignored) {}
                }
                releaseLoadedMedia();
                closeHeld();
                lastError = new CastError(
                        CastError.Code.E_LOAD_TIMEOUT,
                        "scheme=" + loadScheme)
                        .withLogTail(castLogTail());
                broadcastState();
            }
        };
        main.postDelayed(loadTimeout, LOAD_TIMEOUT_MS);
    }

    private void cancelLoadTimeout() {
        if (loadTimeout != null) {
            main.removeCallbacks(loadTimeout);
            loadTimeout = null;
        }
    }

    // ---- tick: position/state only (§9) ----

    private void startTick() {
        if (tick != null || !machine.ticking()) return;
        tick = new Runnable() {
            @Override public void run() {
                if (!machine.ticking()) {
                    tick = null;
                    return;
                }
                broadcastState();
                main.postDelayed(this, TICK_MS);
            }
        };
        main.postDelayed(tick, TICK_MS);
    }

    private void cancelTick() {
        if (tick != null) {
            main.removeCallbacks(tick);
            tick = null;
        }
    }

    private void cancelTimeoutAndTick() {
        cancelLoadTimeout();
        cancelTick();
    }

    /** Pin the player's internal volume: the user's
     *  session value, else 100 (CastVolume). Applied once at
     *  play and once when the receiver session is real
     *  (buffering/playing). Nothing is ever read back —
     *  getVolume() is local software volume, not the
     *  receiver's, and polling it bluffed known=50. */
    private void applyPendingVolume() {
        if (!volumeApplyPending || player == null
                || player.isReleased()) return;
        try {
            player.setVolume(volumeModel.libVlcToApply());
        } catch (Exception ignored) {}
        if (machine.ticking()) volumeApplyPending = false;
    }

    // ---- controls: gated, honest (§7/§9) ----

    @Override public boolean play(Context context) {
        return onMainBool(() -> {
            if (!machine.canPlay() || player == null
                    || player.isReleased()) return false;
            intentLatch.command(true,
                    System.currentTimeMillis());
            player.play();
            // Optimistic: icon/notification sync at once;
            // Playing/Buffering event confirms after.
            machine.transition(
                    CastStateMachine.Event.PLAYING);
            positionEventAtMs = System.currentTimeMillis();
            startTick();
            broadcastState();
            return true;
        });
    }

    @Override public boolean pause(Context context) {
        return onMainBool(() -> {
            if (!machine.canPause() || player == null
                    || player.isReleased()) return false;
            intentLatch.command(false,
                    System.currentTimeMillis());
            player.pause();
            // Optimistic: Paused event may lag/not arrive
            // under sout buffering; UI must not look dead.
            machine.transition(
                    CastStateMachine.Event.PAUSED);
            broadcastState();
            return true;
        });
    }

    @Override public boolean seek(Context context, long ms) {
        return onMainBool(() -> {
            if (!machine.canSeek() || player == null
                    || player.isReleased()) return false;
            long duration = knownDurationMs;
            if (duration <= 0) {
                try { duration = player.getLength(); }
                catch (Exception ignored) {}
            }
            if (duration <= 0 && loadedMedia != null) {
                try { duration = loadedMedia.getDuration(); }
                catch (Exception ignored) {}
            }
            // 5.4.19: duration may still be unknown under
            // sout (SMB MKV) while the seek bar scrub works;
            // +-10 buttons must not bail on that. Clamp only
            // when duration is actually known.
            if (duration > 0) knownDurationMs = duration;
            long target = duration > 0
                    ? Math.max(0, Math.min(ms, duration))
                    : Math.max(0, ms);
            // VLC PlayerController.setTime guard: seekable
            // from SeekableChanged (seeded true at load).
            // Seeking while buffering is allowed by the
            // state machine; sout restarts at the target.
            if (!seekable) return false;
            player.setTime(target, false);
            knownPositionMs = target;
            positionEventAtMs = System.currentTimeMillis();
            stage("seek");
            broadcastState();
            return true;
        });
    }

    @Override public boolean setVolume(Context context, double v) {
        return onMainBool(() -> {
            if (!machine.canVolume() || player == null
                    || player.isReleased())
                return false;
            // Slider 0..1 -> libVLC 0..100 for a receiver
            // (CastVolume scale; boost >100 never sent).
            // Stored even when the player has no audio output
            // yet (selected/loading): applied on load.
            volumeModel.userSet(v);
            volumeApplyPending = true;
            try {
                player.setVolume(CastVolume.toLibVlc(v));
            } catch (Exception ignored) {}
            broadcastState();
            return true;
        });
    }

    @Override public boolean stop(Context context) {
        return onMainBool(() -> {
            if (!machine.canStop()) return false;
            intentLatch.clear();
            CastLibVlcGate.clearExclusive();
            machine.transition(CastStateMachine.Event.STOP);
            stage("stop");
            cancelTimeoutAndTick();
            releasePlayer();
            closeHeld();
            clearSelected();
            volumeModel.sessionEnded();
            volumeApplyPending = false;
            knownPositionMs = 0;
            knownDurationMs = 0;
            sendBytesPerSec = -1;
            lastSentBytes = -1;
            lastError = null;
            reachedPlaying = false;
            machine.transition(CastStateMachine.Event.STOPPED);
            if (discoveryStarted)
                machine.transition(
                        CastStateMachine.Event.START_DISCOVERY);
            stageCleanShutdown();
            broadcastState();
            shutdownDiscoveryIfIdle();
            return true;
        });
    }

    /** File/network info for the cast screen (5.4.18),
     *  polled every 2s by the UI. Tracks from the parsed
     *  media; sending speed from stats sentBytes delta
     *  (fallback sendBitrate kB/s ×1024). */
    @Override public CastInfo castInfo(Context context) {
        final CastInfo info = new CastInfo();
        onMain(() -> {
            info.format = CastInfo.containerOf(loadTitle);
            info.durationMs = knownDurationMs;
            info.fileSizeBytes = loadFileSizeBytes;
            if (loadedMedia == null
                    || loadedMedia.isReleased()) return;
            try {
                int count = loadedMedia.getTrackCount();
                int currentAudio = player == null
                        || player.isReleased() ? -1
                        : player.getAudioTrack();
                for (int ti = 0; ti < count; ti++) {
                    IMedia.Track t = loadedMedia.getTrack(ti);
                    if (t != null) {
                        if (t instanceof IMedia.VideoTrack
                                && info.videoCodec.isEmpty()) {
                            IMedia.VideoTrack v =
                                    (IMedia.VideoTrack) t;
                            info.videoCodec = CastUtil.nz(v.codec);
                            info.width = v.width;
                            info.height = v.height;
                            if (v.frameRateDen > 0)
                                info.fps = (double) v.frameRateNum
                                        / v.frameRateDen;
                            info.videoBitrateBps = v.bitrate;
                        } else if (t instanceof IMedia.AudioTrack
                                && (info.audioCodec.isEmpty()
                                        || t.id == currentAudio)) {
                            IMedia.AudioTrack a =
                                    (IMedia.AudioTrack) t;
                            info.audioCodec = CastUtil.nz(a.codec);
                            info.audioBitrateBps = a.bitrate;
                            info.audioChannels = a.channels;
                            info.audioRateHz = a.rate;
                        }
                    }
                }
            } catch (Exception ignored) {}
            if (info.fileSizeBytes <= 0
                    && knownDurationMs > 0) {
                long bps = info.videoBitrateBps
                        + info.audioBitrateBps;
                if (bps > 0) {
                    info.fileSizeBytes =
                            knownDurationMs / 1000 * bps / 8;
                    info.fileSizeApprox = true;
                }
            }
            if (info.durationMs <= 0) {
                try {
                    long d = loadedMedia.getDuration();
                    if (d > 0) info.durationMs = d;
                } catch (Exception ignored) {}
            }
            if (info.durationMs <= 0 && player != null
                    && !player.isReleased()) {
                try {
                    long gl = player.getLength();
                    if (gl > 0) {
                        info.durationMs = gl;
                        knownDurationMs = gl;
                    }
                } catch (Exception ignored) {}
            }
            info.deriveBitrates();
            // Sending speed (5.4.19): libVLC stats sentBytes
            // stays 0 under sout (input media stats, not the
            // chromecast output). TrafficStats UID TX is the
            // real bytes this app uploads to the TV.
            try {
                long tx = android.net.TrafficStats
                        .getUidTxBytes(
                                android.os.Process.myUid());
                long nowTx = System.currentTimeMillis();
                if (tx >= 0 && lastTxBytes >= 0
                        && tx >= lastTxBytes
                        && nowTx > lastTxAtMs) {
                    sendBytesPerSec = (tx - lastTxBytes)
                            * 1000.0 / (nowTx - lastTxAtMs);
                    info.sendBytesPerSec = sendBytesPerSec;
                }
                if (tx >= 0) {
                    lastTxBytes = tx;
                    lastTxAtMs = nowTx;
                }
            } catch (Exception ignored) {}
            try {
                IMedia.Stats st = loadedMedia.getStats();
                if (st != null) {
                    info.sentBytes = st.sentBytes;
                    long now = System.currentTimeMillis();
                    if (lastSentBytes >= 0
                            && st.sentBytes >= lastSentBytes
                            && now > lastSentAtMs) {
                        sendBytesPerSec =
                                (st.sentBytes - lastSentBytes)
                                * 1000.0 / (now - lastSentAtMs);
                    } else if (st.sendBitrate > 0) {
                        sendBytesPerSec = st.sendBitrate * 1024.0;
                    }
                    lastSentBytes = st.sentBytes;
                    lastSentAtMs = now;
                    if (info.sendBytesPerSec < 0)
                        info.sendBytesPerSec = sendBytesPerSec;
                    // Overall from demux/input stats
                    // (kB/s x8x1024, VLC VideoStatsDelegate)
                    // when size/track bitrates are missing;
                    // derive size/video from it after.
                    float kbps = Math.max(st.demuxBitrate,
                            st.inputBitrate);
                    if (info.overallBitrateBps <= 0
                            && kbps > 0)
                        info.overallBitrateBps =
                                (long) (kbps * 8 * 1024);
                    if (info.durationMs <= 0
                            && knownDurationMs > 0)
                        info.durationMs = knownDurationMs;
                    info.deriveBitrates();
                }
            } catch (Exception ignored) {}
        });
        return info;
    }

    /** Audio tracks of the live cast player (5.4.17):
     *  libVLC's own list + current id, read on main. Empty
     *  until playback has parsed the file. Switching goes
     *  through setAudioTrack on the same player VLC uses;
     *  while transcoding the sout chain re-picks the track
     *  (brief buffering is normal). */
    @Override public java.util.List<CastBridge.AudioTrack>
            audioTracks(Context context) {
        final java.util.List<CastBridge.AudioTrack> out =
                new ArrayList<>();
        onMain(() -> {
            if (player == null || player.isReleased()
                    || !machine.ticking()) return;
            try {
                int current = player.getAudioTrack();
                MediaPlayer.TrackDescription[] tracks =
                        player.getAudioTracks();
                if (tracks == null) return;
                for (MediaPlayer.TrackDescription t : tracks) {
                    if (t == null || t.id < 0) continue;
                    out.add(new CastBridge.AudioTrack(t.id,
                            t.name, t.id == current));
                }
            } catch (Exception ignored) {}
        });
        return out;
    }

    @Override public boolean setAudioTrack(Context context,
                                           int trackId) {
        return onMainBool(() -> {
            if (player == null || player.isReleased()
                    || !machine.ticking()) return false;
            try {
                if (player.getAudioTrack() == trackId)
                    return true;
                player.setAudioTrack(trackId);
                return true;
            } catch (Exception e) {
                return false;
            }
        });
    }

    @Override public ModuleHost.CastState state(Context context) {
        if (Looper.myLooper() == Looper.getMainLooper())
            return snapshot();
        return lastSnapshot;
    }

    // ---- snapshots ----

    private ModuleHost.CastState snapshot() {
        long pos = 0, dur = 0;
        if (machine.ticking()) {
            dur = knownDurationMs;
            pos = knownPositionMs;
            // Extrapolate between TimeChanged events while
            // playing so the UI/notification seek bar moves
            // smoothly even if events are sparse under sout.
            if (machine.state()
                    == CastStateMachine.State.PLAYING
                    && positionEventAtMs > 0) {
                pos += Math.max(0,
                        System.currentTimeMillis()
                                - positionEventAtMs);
            }
            try {
                if (player != null && !player.isReleased()) {
                    long gt = player.getTime();
                    if (gt > pos) pos = gt;
                    long gl = player.getLength();
                    if (gl > dur) dur = gl;
                }
                if (dur <= 0 && loadedMedia != null
                        && !loadedMedia.isReleased()) {
                    long md = loadedMedia.getDuration();
                    if (md > 0) dur = md;
                }
            } catch (Exception ignored) {}
            if (dur > 0) {
                knownDurationMs = dur;
                pos = Math.min(pos, dur);
            }
            pos = Math.max(0, pos);
        }
        String playerState;
        switch (machine.state()) {
            case LOADING: playerState = "loading"; break;
            case BUFFERING: playerState = "buffering"; break;
            case PLAYING: playerState = "playing"; break;
            case PAUSED: playerState = "paused"; break;
            case ENDED: playerState = "ended"; break;
            case ERROR: case DEVICE_LOST:
                playerState = "error"; break;
            default: playerState = "idle"; break;
        }
        // Previous-session crash stage rides the error
        // text (errorCode 0 = no live error) so module
        // Diagnostics logs it after a crash (5.4.12).
        String errorText = lastError != null
                ? lastError.userText()
                : CastStageLog.previousMessage(
                        previousSessionStage);
        ModuleHost.CastState s = new ModuleHost.CastState(
                machine.connected(), selectedId,
                selected == null ? "" : selected.displayName,
                playerState, pos, dur, volumeModel.reported(),
                volumeModel.muted(),
                lastError == null ? 0 : lastError.number(),
                errorText,
                machine.stageName());
        lastSnapshot = s;
        return s;
    }

    private List<ModuleHost.CastDevice> deviceList() {
        List<ModuleHost.CastDevice> out = new ArrayList<>();
        for (Map.Entry<String, RendererItem> e : items.entrySet())
            out.add(new ModuleHost.CastDevice(e.getKey(),
                    e.getValue().displayName,
                    e.getValue().type));
        return out;
    }

    private void broadcastDevices() {
        List<ModuleHost.CastDevice> devices = deviceList();
        for (ModuleHost.CastListener l
                : new ArrayList<>(listeners.values())) {
            try { l.onDevices(devices); }
            catch (Throwable ignored) {}
        }
    }

    /** 5.4.16: gated broadcast. Crash log showed infinite
     *  onState recursion (StackOverflowError): a listener
     *  synchronously triggered another broadcast. Reentrant
     *  requests mark pending and are re-posted to the main
     *  Handler (never nested); identical snapshots dedupe. */
    /** Deliver the latest snapshot to one listener if it
     *  is still registered under that key. Main thread. */
    private void deliverSnapshot(String moduleId,
            ModuleHost.CastListener listener) {
        if (listeners.get(moduleId) != listener) return;
        try { listener.onState(snapshot()); }
        catch (Throwable ignored) {}
    }

    private void broadcastState() { broadcastState(false); }

    private void broadcastState(boolean force) {
        ModuleHost.CastState s = snapshot();
        String key = s.stage + '|' + s.playerState + '|'
                + s.deviceId + '|' + s.connected + '|'
                + s.positionMs + '|' + s.durationMs + '|'
                + s.volume + '|' + s.errorCode + '|' + s.error;
        if (!broadcastGate.begin(key, force)) return;
        try {
            for (ModuleHost.CastListener l
                    : new ArrayList<>(listeners.values())) {
                try { l.onState(s); }
                catch (Throwable ignored) {}
            }
        } finally {
            if (broadcastGate.end())
                main.post(this::broadcastState);
        }
    }

    private void closeHeld() {
        if (heldMedia != null) heldMedia.close();
        if (heldSubtitle != null) heldSubtitle.close();
        heldMedia = null;
        heldSubtitle = null;
    }

    /** PlayerController.release copied exactly (5.4.12):
     *  listener null, detach views ONLY if attached
     *  (isVideoPlaying), release the current media, then
     *  player.release() on IO — with NO stop() first.
     *  VLC never stops there; stop-then-release raced the
     *  sout teardown natively. The field is nulled first
     *  so a new player can be created while the old one
     *  releases, as VLC restart() does. */
    private void releasePlayer() {
        if (player == null) {
            releaseLoadedMedia();
            return;
        }
        final MediaPlayer mine = player;
        player = null;
        appliedRendererId = null;
        stage("release");
        try { mine.setEventListener(null); }
        catch (Exception ignored) {}
        try {
            IVLCVout vout = mine.isReleased()
                    ? null : mine.getVLCVout();
            if (vout != null && vout.areViewsAttached())
                vout.detachViews();
        } catch (Exception ignored) {}
        // releaseMedia copied: the player's current media,
        // listener null then release — once, whether or
        // not it is the retained loadedMedia.
        IMedia current = null;
        try {
            if (!mine.isReleased()) current = mine.getMedia();
        } catch (Exception ignored) {}
        if (current != null && current != loadedMedia) {
            try { current.setEventListener(null); }
            catch (Exception ignored) {}
            try {
                if (!current.isReleased()) current.release();
            } catch (Exception ignored) {}
        }
        releaseLoadedMedia();
        final CountDownLatch latch = new CountDownLatch(1);
        releaseLatch = latch;
        new Thread(() -> {
            try {
                if (!mine.isReleased()) mine.release();
            } catch (Exception ignored) {}
            latch.countDown();
        }, "cast-vlc-release").start();
    }

    /** Token for the latest cast-player release, or null
     *  when none is pending/finished. */
    @Override public Object releaseToken() {
        CountDownLatch latch = releaseLatch;
        return latch != null && latch.getCount() > 0
                ? latch : null;
    }

    /** Wait (off main) for that release to finish. */
    @Override public boolean awaitRelease(Object token,
                                          long timeoutMs) {
        if (!(token instanceof CountDownLatch)) return true;
        try {
            return ((CountDownLatch) token).await(
                    Math.max(0, timeoutMs),
                    TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
