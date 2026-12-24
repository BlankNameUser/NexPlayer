package neel.nex.player;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import neel.nex.player.modules.host.ModuleHost;

/** Host Cast UI state (5.4.13): ALL Cast code lives in the
 *  host APK now — engine/bridge (CastVlcEngine/CastBridge),
 *  player overlay (PlayerCastMode), and the UI/discovery
 *  state that used to be the Cast module's CastModule /
 *  CastScreen / CastDialogs / CastRemote / CastStateSync /
 *  CastUi / CastLog / CastUtil, moved here chunk-for-chunk.
 *  The .nx module (cast 2.4.0) is a thin enabler only: it
 *  declares the "cast" + "home-actions" permissions, the
 *  "cast-home" feature and the cast.png icon inside its
 *  signed package, and implements NexModuleHomeActions so
 *  the generic Home slot can show that icon. It carries no
 *  discovery, UI or playback logic.
 *
 *  Gating (dormant otherwise): the Home cast icon beside
 *  Refresh, the Displays dialog and playback routing exist
 *  only while a module declaring that enabler contract is
 *  installed AND its "cast-home" feature is switched on.
 *  The host names the permission/feature contract, never a
 *  module id. Turning the feature off stops any session
 *  and discovery; removing the module does the same.
 *
 *  Flow (VLC-style, unchanged): tap the Home cast icon ->
 *  Displays dialog -> pick a TV (Connected to renderer
 *  toast) -> play any file normally, the host routes it to
 *  the selected renderer. DISCONNECT / Stop returns to
 *  local playback. The module page (host-rendered) is
 *  status/guide/diagnostics only. */
final class CastHostState {

    static final String FEATURE = "cast-home";
    static final String ACTION_ID = "cast";

    private static final CastHostState INSTANCE =
            new CastHostState();

    static CastHostState get() { return INSTANCE; }

    ModuleHost host;
    private String moduleId;
    private Context app;
    private final Handler main =
            new Handler(Looper.getMainLooper());

    // bridge state (main thread)
    ModuleHost.CastSearch search;
    private boolean listenerRegistered;
    List<ModuleHost.CastDevice> devices = new ArrayList<>();
    ModuleHost.CastDevice selected;
    ModuleHost.CastState castState;
    /** Select issued, host has not reported selected+ yet. */
    boolean selecting;
    String status = "";
    final CastLog log = new CastLog();
    String castingTitle = "";
    // Dialog detail: error wording + stage, nothing else.
    String detailLine = "";
    boolean userStopping;
    WeakReference<Activity> lastActivity =
            new WeakReference<>(null);
    /** Send to TV / cast-from-player: run once a TV pick
     *  succeeds in Displays; cleared on dismiss/disconnect. */
    Runnable pendingAfterConnect;
    private WeakReference<FrameLayout> screen =
            new WeakReference<>(null);
    private Runnable uiListener;

    // remote state (CastRemote)
    String lastRequest = "none";

    private CastHostState() {}

    // ---- enabler gate ----

    /** Pure gate predicate (unit-tested): a manifest enables
     *  host Cast only with both permissions and the feature
     *  switched on. */
    static boolean enables(List<String> permissions,
                           boolean featureOn) {
        return featureOn && permissions != null
                && permissions.contains(CastBridge.PERMISSION)
                && permissions.contains(
                        HomeModuleSlots.PERMISSION);
    }

    /** First installed module declaring the enabler
     *  contract, feature state ignored (module page /
     *  removal), or null. */
    static ModuleLoader.Loaded installedEnabler(Context c) {
        if (c == null) return null;
        for (ModuleLoader.Loaded l : ModuleLoader.installed(c)) {
            if (l.manifest.permissions
                    .contains(CastBridge.PERMISSION)
                    && l.manifest.permissions.contains(
                            HomeModuleSlots.PERMISSION))
                return l;
        }
        return null;
    }

    /** The enabler that currently turns host Cast on:
     *  installed + "cast-home" feature on, else null
     *  (dormant: no icon, no Displays, no routing). */
    static ModuleLoader.Loaded enabledEnabler(Context c) {
        ModuleLoader.Loaded l = installedEnabler(c);
        if (l == null) return null;
        return ModuleFeatureStore.enabled(
                c, l.manifest.id, FEATURE) ? l : null;
    }

    static boolean isEnabled(Context c) {
        return enabledEnabler(c) != null;
    }

    /** Bind the singleton to the enabler module (bridge
     *  scoped to its id, so palette/icon/service-slot and
     *  the permission gate behave exactly as they did for
     *  the module). Rebinding to a different module resets
     *  all session state. Main thread. */
    private void bind(ModuleLoader.Loaded l) {
        if (l == null) return;
        if (l.manifest.id.equals(moduleId) && host != null)
            return;
        stopDiscovery();
        moduleId = l.manifest.id;
        host = new HostBridge(moduleId, l.manifest.permissions);
        listenerRegistered = false;
        devices = new ArrayList<>();
        selected = null;
        castState = null;
        selecting = false;
        castingTitle = "";
        detailLine = "";
        userStopping = false;
        lastRequest = "none";
        // Feature off = dormant at once: stop any session
        // and discovery instead of leaving a selected TV
        // routing files with no icon to disconnect from.
        host.registerFeatureEvents((id, on) -> {
            if (!FEATURE.equals(id)) { refreshUi(); return; }
            if (!on) {
                stopDiscovery();
                CastNotify.stop(app);
                CastNotify.clear();
                if (hasSession()) stopCast();
                else refreshUi();
            } else {
                refreshUi();
            }
        });
    }

    /** Module removed (ModulesActivity delete path, before
     *  the .nx file goes): stop cast + discovery + service
     *  and drop the bridge. The thin module's onRemove also
     *  castStops through the contract, as a belt. */
    static void moduleRemoved(Context c,
                              ModuleLoader.Loaded l) {
        if (l == null || !l.manifest.permissions
                .contains(CastBridge.PERMISSION))
            return;
        CastHostState s = INSTANCE;
        if (s.app == null && c != null)
            s.app = c.getApplicationContext();
        s.bind(l);
        s.stopDiscovery();
        if (s.host != null && s.app != null) {
            s.host.castStop(s.app);
            s.host.castRegisterListener(s.app, null);
        }
        s.listenerRegistered = false;
        s.stopService();
        CastNotify.stop(s.app);
        CastNotify.clear();
        s.selected = null;
        s.selecting = false;
        s.castingTitle = "";
        s.moduleId = null;
        s.host = null;
    }

    Context app() { return app; }

    void remember(Activity a) {
        if (a != null) {
            lastActivity = new WeakReference<>(a);
            if (app == null) app = a.getApplicationContext();
            if (!listenerRegistered && host != null
                    && app != null) {
                listenerRegistered =
                        host.castRegisterListener(
                                app, castListener);
            }
        }
    }

    void setUiListener(Runnable r) { uiListener = r; }

    /** Clear only if {@code own} is still the listener: a
     *  closing dialog must never clear the fill runnable of
     *  the dialog that replaced it (ghost/stale UI). */
    void clearUiListener(Runnable own) {
        if (uiListener == own) uiListener = null;
    }

    void runOnMain(Runnable r) { main.post(r); }
    void runOnMainDelayed(Runnable r, long ms) {
        main.postDelayed(r, ms);
    }

    /** In-place UI refresh: the screen tree is stable, so
     *  scroll position survives every state tick. */
    void refreshUi() {
        FrameLayout v = screen.get();
        if (v != null) v.post(() -> CastScreen.update(v, this));
        if (uiListener != null) uiListener.run();
    }

    /** A TV is selected (or being selected): Now Playing
     *  and Stop apply. Not the same as connected. */
    boolean hasSession() {
        return selecting
                || CastUtil.isSelectedPlus(playerState());
    }

    String playerState() {
        return castState == null ? "idle"
                : CastUtil.effectiveState(castState.playerState,
                        castState.stage);
    }

    String stage() {
        return castState == null ? ""
                : CastUtil.nz(castState.stage);
    }

    long positionMs() {
        return castState == null ? 0 : castState.positionMs;
    }

    long durationMs() {
        return castState == null ? 0 : castState.durationMs;
    }

    /** User-sent volume 0..1 this session, or -1 unknown.
     *  Receiver volume is unreadable: a value here is only
     *  ever what the user sent, never a read. */
    double volumeLevel() {
        return castState == null ? -1 : castState.volume;
    }

    boolean searching() { return search != null; }

    List<ModuleHost.CastDevice> deviceList() {
        return new ArrayList<>(devices);
    }

    String deviceName() {
        if (castState != null
                && !castState.deviceName.isEmpty())
            return castState.deviceName;
        if (selected != null && !selected.name.isEmpty())
            return selected.name;
        return "TV";
    }

    // ---- bridge callbacks (CastStateSync) ----

    private final ModuleHost.CastListener castListener =
            new ModuleHost.CastListener() {
        @Override public void onDevices(
                List<ModuleHost.CastDevice> found) {
            CastStateSync.onDevices(CastHostState.this, found);
        }

        @Override public void onState(
                ModuleHost.CastState state) {
            CastStateSync.onState(CastHostState.this, state);
        }
    };

    // ---- Home entry: Displays (gated) ----

    /** Home cast icon tap, dispatched by HomeModuleSlots
     *  when the tapped action belongs to the enabler.
     *  Dormant (no enabler / feature off) = no dialog, no
     *  discovery, nothing. */
    static boolean openDisplays(Activity a) {
        return openDisplays(a, null, null);
    }

    /** Displays with an optional run-after-connect (Send to
     *  TV: pick a TV, then that file casts) and an optional
     *  dismiss callback (notification Output trampoline).
     *  False when dormant (no enabler / feature off) or the
     *  dialog is already showing. */
    static boolean openDisplays(Activity a,
            Runnable afterConnect, Runnable onDismiss) {
        if (a == null) return false;
        ModuleLoader.Loaded l = enabledEnabler(a);
        if (l == null) return false;
        CastHostState s = INSTANCE;
        s.bind(l);
        s.remember(a);
        s.pendingAfterConnect = afterConnect;
        s.discover(a);
        boolean shown = CastDialogs.displays(
                a, s.host, s, () -> {
                    // Dismissed without a successful pick:
                    // the pending file must not cast later.
                    s.pendingAfterConnect = null;
                    if (onDismiss != null) onDismiss.run();
                });
        if (!shown) s.pendingAfterConnect = null;
        return shown;
    }

    /** Bind the singleton from a cast load path (the cast
     *  screen), so Stop/Disconnect/header state work even
     *  when Displays was not the last surface touched. */
    static void bindForCast(Activity a) {
        if (a == null) return;
        ModuleLoader.Loaded l = enabledEnabler(a);
        if (l == null) return;
        INSTANCE.bind(l);
        INSTANCE.remember(a);
    }

    /** The file now casting (cast screen / Send to TV):
     *  module page title + notification wording. */
    static void setCastingTitle(String title) {
        INSTANCE.castingTitle = title == null ? "" : title;
    }

    // ---- discovery ----

    void discover(Activity a) {
        remember(a);
        if (host == null || app == null) return;
        if (!isEnabled(app)) return; // dormant
        if (search != null) search.stop();
        status = "Searching for TVs on this Wi-Fi…";
        log.add("discovery start engine=vlc-renderer");
        search = host.castStartDiscovery(app, castListener);
        main.postDelayed(() -> {
            if (search != null && devices.isEmpty()
                    && !hasSession()) {
                status = CastUtil.NO_DEVICE_GUIDE;
                refreshUi();
            }
        }, 10000);
        refreshUi();
    }

    void stopDiscovery() {
        if (search != null) search.stop();
        search = null;
    }

    // ---- select / disconnect ----

    /** Connect a TV: VLC RenderersDialog.connect copied —
     *  renderer.value = item, dialog dismisses, snacker
     *  "Connected to renderer '<name>'" (a Toast here).
     *  Connecting another TV mid-play switches the renderer
     *  live in the host. After connecting, normal file play
     *  casts. */
    boolean pickDevice(Activity a, ModuleHost.CastDevice device) {
        remember(a);
        String s = playerState();
        if (selected != null && selected.id.equals(device.id)
                && (selecting || CastUtil.isSelectedPlus(s))
                && !"error".equals(s)
                && !"device-lost".equals(s)) {
            refreshUi(); // re-pick same TV: check stays
            runPendingAfterConnect();
            return true;
        }
        selected = device;
        userStopping = false;
        selecting = true;
        status = "Connected to renderer '" + device.name + "'";
        log.add("select " + device.name
                + " type=" + CastUtil.nz(device.type)
                + " engine=vlc-renderer");
        boolean connectOk = host != null && app != null
                && host.castConnect(app, device.id);
        log.add("castConnect -> " + connectOk);
        if (!connectOk) {
            selecting = false;
            selected = null;
            status = "That TV is no longer found. Search again.";
            toast(a, status);
        } else {
            // VLC casting_connected_renderer, exact wording.
            toast(a, "Connected to renderer '"
                    + device.name + "'");
        }
        CastRemote.selectWatchdog(this, device);
        refreshUi();
        CastHeader.refreshAll();
        if (connectOk) runPendingAfterConnect();
        return connectOk;
    }

    private void runPendingAfterConnect() {
        Runnable pending = pendingAfterConnect;
        pendingAfterConnect = null;
        if (pending != null) pending.run();
    }

    /** DISCONNECT / Stop: end playback on the TV, clear the
     *  selection; normal play is local again. Discovery
     *  keeps running while a cast surface is open. */
    void stopCast() {
        pendingAfterConnect = null;
        String name = deviceName();
        log.add("stopCast (disconnect)");
        userStopping = true;
        selecting = false;
        if (host != null && app != null) host.castStop(app);
        stopService();
        castingTitle = "";
        detailLine = "";
        lastRequest = "STOP";
        selected = null;
        status = "Disconnected from renderer '" + name
                + "'. Files play on this phone again.";
        // VLC shows no disconnect message; this Toast is
        // the one kept deviation (explicit user request).
        toast(lastActivity.get(),
                "Disconnected from renderer '" + name + "'");
        CastNotify.stop(app);
        CastNotify.clear();
        refreshUi();
        CastHeader.refreshAll();
    }

    void controlPlay() { CastRemote.play(this); }
    void controlPause() { CastRemote.pause(this); }
    void controlSeek(long ms) { CastRemote.seek(this, ms); }
    void stopService() { CastRemote.stopService(this); }

    /** Long-press diagnostics: copy the redacted ring. */
    void copyDiagnostics(Activity a) {
        if (a == null) return;
        ClipboardManager clipboard = (ClipboardManager)
                a.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null) return;
        clipboard.setPrimaryClip(ClipData.newPlainText(
                "Cast diagnostics", log.copyText()));
        status = "Diagnostics copied.";
        refreshUi();
    }

    // ---- module page: host-rendered status/guide/diag ----

    /** True when this loaded module is the Cast enabler and
     *  the host renders its page (ModuleScreenActivity). */
    static boolean isEnabler(ModuleLoader.Loaded l) {
        return l != null && l.manifest.permissions
                .contains(CastBridge.PERMISSION)
                && l.manifest.permissions.contains(
                        HomeModuleSlots.PERMISSION);
    }

    static View createScreen(Activity a,
                             ModuleLoader.Loaded l) {
        CastHostState s = INSTANCE;
        s.bind(l);
        s.remember(a);
        FrameLayout v = CastScreen.create(a, s.host, s);
        s.screen = new WeakReference<>(v);
        if (!isEnabled(a)) {
            s.status = "Cast is off. Turn on \"Cast icon on "
                    + "Home\" in this module's features to "
                    + "use it.";
            s.refreshUi();
        } else if (s.devices.isEmpty() && !s.hasSession()) {
            s.discover(a);
        } else {
            s.refreshUi();
        }
        return v;
    }

    static void screenResume() {
        CastHostState s = INSTANCE;
        Activity a = s.lastActivity.get();
        if (a != null && isEnabled(a)
                && s.devices.isEmpty() && !s.hasSession())
            s.discover(a);
        else
            s.refreshUi();
    }

    static void screenPause() {
        CastHostState s = INSTANCE;
        if (!s.hasSession()) s.stopDiscovery();
    }

    void toast(Activity a, String text) {
        if (a != null && !a.isFinishing())
            Toast.makeText(a, text, Toast.LENGTH_LONG).show();
        status = text;
        refreshUi();
    }
}
