package neel.nex.player.modules.smbserver;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.view.View;

import java.io.File;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NexModule;

/** SMB Server module entry point, shipped inside
 *  smb-server-1.0.0.nx. Shares ONE local folder over SMB2.1
 *  (2.0.2 fallback) on the same Wi-Fi LAN, port 1445, with
 *  NTLMv2 username/password auth and signing. The server runs
 *  in module code; the host lends a foreground-service proxy
 *  (notification Stop, locks, auto-off, network-change stop)
 *  through the additive ModuleHost contract. Deleting the
 *  module stops the server and wipes credentials/settings —
 *  the shared folder is never touched. */
public final class SmbServerModule implements NexModule {
    static final int PORT = 1445;
    static final String SERVER_NAME = "NEXPLAYER";

    private ModuleHost host;
    private SmbScreen screen;

    // Live runtime (process-wide: survives screen close while the
    // host foreground service keeps the process alive).
    static SmbServer server;
    static Discovery discovery;
    static String statusNote = "";
    static Context appContext;

    public SmbServerModule() {}

    @Override public void onLoad(ModuleHost host) { this.host = host; }

    @Override public View createScreen(Activity activity) {
        appContext = activity.getApplicationContext();
        screen = new SmbScreen(activity, host, this);
        return screen.buildView();
    }
    @Override public void onScreenResume() { if (screen != null) screen.onResume(); }
    @Override public void onScreenPause() { if (screen != null) screen.onPause(); }
    @Override public boolean onBackPressed() { return false; }
    @Override public void onActivityResult(int req, int res, Intent data) {
        if (screen != null) screen.onActivityResult(req, res, data);
    }

    @Override public String itemMenuLabel() { return null; }
    @Override public void onItemMenu(Activity activity, File root,
                                     boolean isDirectory, String displayName,
                                     Runnable onDone) {
        if (onDone != null) onDone.run();
    }

    @Override public String removalPrompt(Activity activity) {
        return "The SMB server will be stopped and its username, "
                + "password and settings wiped. The shared folder "
                + "and its files stay exactly as they are.";
    }

    /** Delete hook: stop everything, wipe credentials/settings.
     *  Shared folder untouched. Always succeeds. */
    @Override public int[] onRemove(Activity activity,
                                    ModuleHost.Progress progress,
                                    String[] errorOut) {
        stopRuntime(activity, host, "delete");
        new SmbSettings(activity).wipe();
        return new int[]{1, 0};
    }

    /** Host backgrounding lock: a LAN server is meant to keep
     *  serving with the screen off (foreground service), so
     *  lock() deliberately does not stop it. Stop paths are the
     *  toggle, notification Stop, auto-off, network change and
     *  module deletion. */
    @Override public void lock() {}

    // ------------------------------------------------ runtime
    /** Validate + start from saved settings. Returns "" on
     *  success or a human error. Caller persists enabled=true
     *  only after success. */
    synchronized String startRuntime(Context context, SmbSettings settings) {
        appContext = context.getApplicationContext();
        String problem = validate(settings);
        if (problem != null) return problem;
        ModuleHost.NetworkState net = host.networkState(context);
        if (!net.lan) return net.note;
        stopServerOnly();
        SmbConfig cfg = new SmbConfig(
                new File(settings.folder), settings.shareName.trim(),
                settings.username.trim(), settings.ntHash(),
                settings.readOnly, net.wifiIp, net.prefixLength, PORT,
                SERVER_NAME, settings.serverGuid(), 16, 500);
        SmbServer candidate = new SmbServer(cfg);
        if (!candidate.start()) {
            return "Could not start on " + net.wifiIp + ":" + PORT
                    + " — " + candidate.lastError();
        }
        server = candidate;
        if (discovery == null) discovery = new Discovery(context);
        discovery.start(settings.shareName.trim(), net.wifiIp,
                net.prefixLength, PORT);
        String title = "SMB Server · " + settings.shareName.trim();
        String text = "smb://" + net.wifiIp + ":" + PORT + "/"
                + settings.shareName.trim()
                + (settings.readOnly ? " · read-only" : " · read/write")
                + (net.ssid.isEmpty() ? "" : " · " + net.ssid);
        boolean fg = host.startModuleService(context, title, text,
                settings.autoOffMinutes, reason -> {
                    // Host-initiated stop: user/timer/network/delete.
                    Context ctx = appContext;
                    if (ctx != null) {
                        SmbSettings s = new SmbSettings(ctx);
                        s.enabled = false;
                        s.save();
                    }
                    stopServerOnly();
                    statusNote = "Stopped (" + reason + ")";
                    if (screen != null) screen.refreshSoon();
                });
        if (!fg) {
            stopServerOnly();
            return "Android refused the foreground service — "
                    + "server not started";
        }
        statusNote = "";
        return "";
    }

    /** Full stop including the host service proxy. */
    synchronized void stopRuntime(Context context, ModuleHost hostRef,
                                  String reason) {
        stopServerOnly();
        if (hostRef != null && context != null) {
            try { hostRef.stopModuleService(context); }
            catch (Throwable ignored) {}
        }
        statusNote = "Stopped";
    }

    static synchronized void stopServerOnly() {
        if (server != null) { server.stop(); server = null; }
        if (discovery != null) discovery.stop();
    }

    static boolean isRunning() {
        return server != null && server.isRunning();
    }

    /** Diagnostic for the screen: most recent client event
     *  (listening / negotiate / auth / tree connect / share
     *  enumeration / refusal). Same value as
     *  {@code SmbState.lastEvent}; timestamp in
     *  {@code SmbState.lastEventMillis}. */
    static String lastClientEvent() {
        return SmbState.lastEvent;
    }

    static String validate(SmbSettings s) {
        if (s.folder == null || s.folder.isEmpty())
            return "Choose a folder to share first";
        File folder = new File(s.folder);
        if (!folder.isDirectory())
            return "Shared folder no longer exists: " + s.folder;
        String share = s.shareName == null ? "" : s.shareName.trim();
        if (share.isEmpty() || share.length() > 64
                || share.contains("\\") || share.contains("/")
                || share.contains(":") || share.contains("*")
                || share.contains("?") || share.contains("\"")
                || share.contains("<") || share.contains(">")
                || share.contains("|"))
            return "Share name is invalid";
        if (share.equalsIgnoreCase("IPC$") || share.equalsIgnoreCase("ADMIN$")
                || share.endsWith("$"))
            return "Share name is reserved";
        if (s.username == null || s.username.trim().isEmpty())
            return "Set a username";
        if (!s.hasPassword() || s.ntHash() == null)
            return "Set a password";
        return null;
    }
}
