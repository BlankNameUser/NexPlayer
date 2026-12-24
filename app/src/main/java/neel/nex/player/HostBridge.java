package neel.nex.player;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.DhcpInfo;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;

import java.net.Inet4Address;
import java.net.InetAddress;

import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.FragmentActivity;

import neel.nex.player.modules.host.ModuleHost;

/** Host-side implementation of the module contract. This is the
 *  single bridge between main-player code and modules: modules
 *  call ModuleHost, this class maps it onto BottomNav, Prefs,
 *  PlayerActivity, the document picker and BiometricPrompt.
 *  One bridge instance per module id (5.0.14-test): the loader
 *  binds each module to its own bridge so service slots, folder
 *  picking and delete force-stop are scoped to that module and
 *  one module can never stop another module's service. */
public final class HostBridge implements ModuleHost {
    private final String moduleId;
    /** Manifest permissions, for the calls that need one declared
     *  (5.1: "player-events"). */
    private final java.util.List<String> permissions;
    public HostBridge(String moduleId) { this(moduleId, java.util.Collections.emptyList()); }
    public HostBridge(String moduleId, java.util.List<String> permissions) {
        this.moduleId = moduleId;
        this.permissions = new java.util.ArrayList<>(permissions);
    }
    String moduleId() { return moduleId; }

    @Override public Palette palette(Activity activity) {
        ThemeEngine.Active themed = ThemeEngine.active(activity);
        if (themed != null) return themed.palette;
        return new Palette(
                Themes.color(activity, R.attr.nexBg),
                Themes.color(activity, R.attr.nexCard),
                Themes.color(activity, R.attr.nexText),
                Themes.color(activity, R.attr.nexText2),
                Themes.color(activity, R.attr.nexAccent),
                Themes.color(activity, R.attr.nexAccentInk),
                Themes.color(activity, R.attr.nexDivider),
                Themes.color(activity, R.attr.nexAccentSoft),
                Themes.color(activity, R.attr.nexOnAccent));
    }

    @Override public byte[] moduleAsset(String name) {
        return ModuleLoader.asset(moduleId, name);
    }

    @Override public boolean applyModuleTheme(Activity activity, ThemeSpec spec) {
        if (spec == null) return false;
        // Every asset the maker named must exist in its signed
        // .nx; a named-but-missing asset refuses the whole theme
        // rather than applying half of it. Empty slot = host
        // default for that slot.
        java.util.Map<String, byte[]> assets = new java.util.HashMap<>();
        String[][] slots = {
                {ThemeEngine.ASSET_WALLPAPER, spec.wallpaperAsset},
                {ThemeEngine.ASSET_ACCENT, spec.accentAsset},
                {ThemeIcons.SLOT_HEADER, spec.headerIconAsset},
                {ThemeIcons.SLOT_REFRESH, spec.refreshIconAsset},
                {ThemeIcons.SLOT_NAV_HOME, spec.navHomeIconAsset},
                {ThemeIcons.SLOT_NAV_VIDEOS, spec.navVideosIconAsset},
                {ThemeIcons.SLOT_NAV_NETWORK, spec.navNetworkIconAsset},
                {ThemeIcons.SLOT_NAV_MODULES, spec.navModulesIconAsset},
                {ThemeIcons.SLOT_NAV_SETTINGS, spec.navSettingsIconAsset}};
        for (String[] slot : slots) {
            if (slot[1].isEmpty()) continue;
            byte[] data = moduleAsset(slot[1]);
            if (data == null) return false;
            assets.put(slot[0], data);
        }
        return ThemeEngine.apply(activity, moduleId, spec, assets);
    }

    @Override public boolean applyUserTheme(Activity activity,
            ThemeSpec spec, java.util.Map<String, byte[]> assets) {
        return applyUserThemeDetailed(activity, spec, assets) == null;
    }

    @Override public String applyUserThemeDetailed(Activity activity,
            ThemeSpec spec, java.util.Map<String, byte[]> assets) {
        if (spec == null || spec.palette == null)
            return "Theme colours are missing — pick a colour variant";
        if (assets == null) assets = new java.util.HashMap<>();
        // Host normalizes user artwork (downscale/re-encode)
        // instead of refusing oversized images; only a truly
        // unreadable image fails, named specifically.
        ThemeUserAssets.Result r = ThemeUserAssets.normalize(assets);
        if (r.error != null) return r.error;
        return ThemeEngine.apply(activity, moduleId, spec, r.assets)
                ? null : "Theme could not be stored on this device";
    }

    @Override public void pickImage(Activity activity, int requestCode) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        activity.startActivityForResult(i, requestCode);
    }

    @Override public boolean clearModuleTheme(Activity activity) {
        return ThemeEngine.clear(activity, moduleId);
    }

    @Override public String activeModuleThemeId(Activity activity) {
        return ThemeEngine.activeThemeId(activity);
    }

    @Override public void attachModulesNav(Activity activity) {
        BottomNav.attach(activity, BottomNav.MODULES);
    }

    @Override public boolean modulesEnabled(Activity activity) {
        return new Prefs(activity).modulesTabShown();
    }

    @Override public void playForMe(Activity activity, String url, String title,
                                    boolean vault) {
        Intent i = new Intent(activity, PlayerActivity.class);
        i.putExtra(PlayerActivity.EXTRA_URI, url);
        i.putExtra(PlayerActivity.EXTRA_TITLE, title);
        i.putExtra(PlayerActivity.EXTRA_VAULT, vault);
        i.putExtra(PlayerActivity.EXTRA_FROM_START, true);
        activity.startActivity(i);
    }

    @Override public void pickMediaFiles(Activity activity, int requestCode) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"video/*", "audio/*"});
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        activity.startActivityForResult(i, requestCode);
    }


    // ---- local folder picker / network / service (additive v1) ----
    @Override public void pickFolder(Activity activity, int requestCode) {
        Intent i = new Intent(activity, BrowserActivity.class);
        i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_INTERNAL);
        i.putExtra(BrowserActivity.EXTRA_URI, BottomNav.primaryStorageRoot(activity));
        i.putExtra(BrowserActivity.EXTRA_PICK_MODE, true);
        i.putExtra(BrowserActivity.EXTRA_PICK_LOCAL_ONLY, true);
        i.putExtra(BrowserActivity.EXTRA_PICK_SUMMARY, "Choose a folder");
        activity.startActivityForResult(i, requestCode);
    }

    @Override public NetworkState networkState(Context context) {
        return networkStateOf(context);
    }

    /** Fresh Wi-Fi LAN snapshot. LinkProperties gives the real
     *  prefix length + gateway; WifiManager/DhcpInfo is the
     *  fallback. lan only for a private IPv4 Wi-Fi address. */
    static NetworkState networkStateOf(Context context) {
        if (context == null)
            return new NetworkState(false, false, "", 0, "", "", "No context");
        Context app = context.getApplicationContext();
        boolean wifi = false;
        String ip = "", ssid = "", gateway = "";
        int prefix = 0;
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    app.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network net = cm == null ? null : cm.getActiveNetwork();
            NetworkCapabilities caps = net == null ? null
                    : cm.getNetworkCapabilities(net);
            wifi = caps != null && caps.hasTransport(
                    NetworkCapabilities.TRANSPORT_WIFI);
            LinkProperties lp = net == null ? null : cm.getLinkProperties(net);
            if (lp != null) {
                for (LinkAddress la : lp.getLinkAddresses()) {
                    InetAddress a = la.getAddress();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        ip = a.getHostAddress();
                        prefix = la.getPrefixLength();
                        break;
                    }
                }
                for (RouteInfo r : lp.getRoutes()) {
                    if (r.isDefaultRoute() && r.getGateway() instanceof Inet4Address) {
                        gateway = r.getGateway().getHostAddress();
                        break;
                    }
                }
            }
        } catch (Exception ignored) {}
        try {
            WifiManager wm = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
            WifiInfo info = wm == null ? null : wm.getConnectionInfo();
            if (info != null) {
                if (info.getNetworkId() != -1) wifi = true;
                String s = info.getSSID();
                if (s != null && !s.equals("<unknown ssid>"))
                    ssid = s.replaceAll("^\"|\"$", "");
                if (ip.isEmpty() && info.getIpAddress() != 0)
                    ip = intToIp(info.getIpAddress());
            }
            DhcpInfo dhcp = wm == null ? null : wm.getDhcpInfo();
            if (dhcp != null) {
                if (gateway.isEmpty() && dhcp.gateway != 0)
                    gateway = intToIp(dhcp.gateway);
                if (prefix == 0 && dhcp.netmask != 0)
                    prefix = Integer.bitCount(dhcp.netmask);
            }
        } catch (Exception ignored) {}
        if (prefix <= 0 || prefix > 32) prefix = ip.isEmpty() ? 0 : 24;
        boolean priv = isPrivateIpv4(ip);
        boolean lan = wifi && priv;
        String note = lan ? ""
                : !wifi ? "Not connected to Wi-Fi. Join your home Wi-Fi first."
                : ip.isEmpty() ? "Wi-Fi has no IPv4 address yet."
                : "Wi-Fi address " + ip + " is not a private LAN address.";
        return new NetworkState(wifi, lan, ip, prefix, ssid, gateway, note);
    }

    static String intToIp(int v) {
        return (v & 0xFF) + "." + ((v >> 8) & 0xFF) + "."
                + ((v >> 16) & 0xFF) + "." + ((v >> 24) & 0xFF);
    }

    static boolean isPrivateIpv4(String ip) {
        if (ip == null) return false;
        String[] p = ip.split("\\.");
        if (p.length != 4) return false;
        try {
            int a = Integer.parseInt(p[0]), b = Integer.parseInt(p[1]);
            return a == 10 || (a == 172 && b >= 16 && b <= 31)
                    || (a == 192 && b == 168) || (a == 169 && b == 254);
        } catch (NumberFormatException e) { return false; }
    }

    @Override public boolean startModuleService(Context context, String title,
            String text, int autoOffMinutes, ServiceEvents events) {
        return ModuleForegroundService.start(context, moduleId, title, text,
                autoOffMinutes, events);
    }

    @Override public boolean updateModuleService(Context context, String title,
                                                  String text) {
        return ModuleForegroundService.update(context, moduleId, title, text);
    }

    @Override public void stopModuleService(Context context) {
        ModuleForegroundService.stop(context, moduleId);
    }

    @Override public boolean isModuleServiceRunning(Context context) {
        return ModuleForegroundService.running(moduleId);
    }

    @Override public boolean biometricAvailable(Activity activity) {
        return BiometricManager.from(activity)
                .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                == BiometricManager.BIOMETRIC_SUCCESS;
    }

    @Override public String biometricUnavailableNote(Activity activity) {
        int can = BiometricManager.from(activity)
                .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK);
        if (can == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED)
            return "No biometric enrolled on this device.\n"
                    + "Enroll fingerprint/face in Android Settings to use the vault.";
        if (can != BiometricManager.BIOMETRIC_SUCCESS)
            return "Biometric unavailable on this device.\n"
                    + "Vault stays locked; deleting the Vault module restores files.";
        return "";
    }

    @Override public void authenticateBiometric(Activity activity, String title,
                                                String subtitle,
                                                BiometricCallback callback) {
        if (!(activity instanceof FragmentActivity) || !biometricAvailable(activity)) {
            callback.onError();
            return;
        }
        BiometricPrompt prompt = new BiometricPrompt((FragmentActivity) activity,
                ContextCompat.getMainExecutor(activity),
                new BiometricPrompt.AuthenticationCallback() {
                    @Override public void onAuthenticationSucceeded(
                            BiometricPrompt.AuthenticationResult result) {
                        callback.onSuccess();
                    }
                    @Override public void onAuthenticationError(int code, CharSequence msg) {
                        callback.onError();
                    }
                });
        prompt.authenticate(new BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                .setNegativeButtonText("Cancel")
                .build());
    }

    // ---- feature switches (5.1) ----
    @Override public boolean featureEnabled(Context context, String featureId) {
        return context != null && featureId != null
                && ModuleFeatureStore.enabled(context, moduleId, featureId);
    }

    @Override public void registerFeatureEvents(FeatureEvents events) {
        ModuleFeatureStore.register(moduleId, events);
    }

    // ---- video player (5.1) ----
    private static PlayerActivity playerOf(Activity a) {
        return a instanceof PlayerActivity && !a.isFinishing() ? (PlayerActivity) a : null;
    }

    @Override public boolean playerSetBrightness(Activity activity, float level) {
        PlayerActivity p = playerOf(activity);
        if (p == null || Float.isNaN(level)) return false;
        android.view.WindowManager.LayoutParams lp = p.getWindow().getAttributes();
        // Floor at 1 %: a 0 window brightness can turn some panels off.
        lp.screenBrightness = level < 0f ? -1f : Math.max(0.01f, Math.min(1f, level));
        p.getWindow().setAttributes(lp);
        return true;
    }

    @Override public float playerBrightness(Activity activity) {
        PlayerActivity p = playerOf(activity);
        if (p == null) return -1f;
        float w = p.getWindow().getAttributes().screenBrightness;
        if (w >= 0f) return w;
        try {
            int sys = android.provider.Settings.System.getInt(p.getContentResolver(),
                    android.provider.Settings.System.SCREEN_BRIGHTNESS);
            return Math.max(0f, Math.min(1f, sys / 255f));
        } catch (Exception e) {
            return -1f;
        }
    }

    @Override public boolean playerShowChip(Activity activity, String text) {
        PlayerActivity p = playerOf(activity);
        if (p == null || text == null) return false;
        String t = text.length() > 40 ? text.substring(0, 40) : text;
        p.showCenterChip(t, 0, 1200);
        return true;
    }

    @Override public boolean playerShowLevel(Activity activity, String kind, float level) {
        PlayerActivity p = playerOf(activity);
        return p != null && p.showModuleLevel(kind, level);
    }

    @Override public boolean playerSetInputLocked(Activity activity, boolean locked) {
        PlayerActivity p = playerOf(activity);
        if (p == null) return false;
        if (locked && !p.locked) p.lock();
        else if (!locked && p.locked) p.unlock();
        return true;
    }

    @Override public boolean playerInputLocked(Activity activity) {
        PlayerActivity p = playerOf(activity);
        return p != null && p.locked;
    }

    @Override public String installAppUpdate(Activity activity, java.io.File apk) {
        if (activity == null) return "The update could not be opened.";
        try {
            String refusal = UpdateInstallGate.check(permissions, apk,
                    new java.io.File(activity.getFilesDir(), "updates"));
            if (refusal != null) return refusal;
            refusal = SecUtil.verifyUpdateApk(activity, apk);
            if (refusal != null) return refusal;
            if (android.os.Build.VERSION.SDK_INT >= 26
                    && !activity.getPackageManager().canRequestPackageInstalls()) {
                try {
                    activity.startActivity(new Intent(
                            android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            android.net.Uri.parse("package:" + activity.getPackageName())));
                } catch (android.content.ActivityNotFoundException e) {
                    // Some TV builds have no such screen.
                    return "Allow NexPlayer to \"Install unknown apps\" in this device's "
                            + "Settings (Security or Apps), then tap Install again.";
                }
                return "Allow NexPlayer to install updates, then tap Install again.";
            }
            android.net.Uri uri = androidx.core.content.FileProvider.getUriForFile(
                    activity, ApkInstaller.PROVIDER_AUTHORITY, apk);
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(uri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                activity.startActivity(install);
            } catch (android.content.ActivityNotFoundException e) {
                return "This device has no app installer to open the update.";
            }
            return null;
        } catch (Exception e) {
            NexLog.survived("module installAppUpdate", e);
            return "The update could not be opened.";
        }
    }

    @Override public boolean setAttention(Context context, boolean on) {
        if (context == null) return false;
        ModuleAttention.prefs(context).set(moduleId, on);
        return true;
    }

    @Override public boolean registerPlayerEvents(PlayerEvents events) {
        return PlayerEventHub.DEFAULT.register(moduleId, permissions, events);
    }

    @Override public boolean playerSeek(Activity activity, long posMs) {
        PlayerActivity p = playerOf(activity);
        if (p == null || p.player == null) return false;
        long len = 0;
        try { len = p.player.getLength(); } catch (Exception ignored) {}
        long t = Math.max(0, posMs);
        if (len > 0 && t > len) t = len;
        boolean paused;
        try { paused = !p.player.isPlaying(); } catch (Exception e) { paused = true; }
        p.requestSeek(t, paused);
        return true;
    }

    @Override public long playerPosition(Activity activity) {
        PlayerActivity p = playerOf(activity);
        if (p == null || p.player == null) return -1;
        try { return p.player.getTime(); } catch (Exception e) { return -1; }
    }

    @Override public void readMediaDetails(Context context, String uri, DetailsCallback callback) {
        if (callback == null) return;
        if (context == null || !permissions.contains(MediaDetailsReader.PERMISSION)) {
            callback.onDetails(null, MediaDetailsReader.ERROR_CANT_READ);
            return;
        }
        MediaDetailsReader.read(context, moduleId, uri, callback);
    }

    @Override public MediaDetails playerMediaDetails(Activity activity) {
        if (!permissions.contains(MediaDetailsReader.PERMISSION)) return null;
        PlayerActivity p = playerOf(activity);
        if (p == null || p.player == null) return null;
        try {
            org.videolan.libvlc.interfaces.IMedia m = p.player.getMedia();
            if (m == null) return null;
            int n = m.getTrackCount();
            org.videolan.libvlc.interfaces.IMedia.Track[] tracks =
                    new org.videolan.libvlc.interfaces.IMedia.Track[n];
            for (int i = 0; i < n; i++) tracks[i] = m.getTrack(i);
            long len = p.player.getLength();
            m.release();
            String uri = p.playUri;
            long size = uri != null && uri.startsWith("/") ? new java.io.File(uri).length() : 0;
            return MediaDetailsReader.details(tracks, len, size,
                    MediaDetailsReader.containerOf(PlayerEventHub.sanitize(uri)));
        } catch (Exception e) {
            return null;
        }
    }

    @Override public boolean playerNotifyAt(Activity activity, long posMs, PositionAlarm alarm) {
        if (!permissions.contains(PlayerEventHub.PERMISSION)) return false;
        PlayerActivity p = playerOf(activity);
        if (p == null || p.player == null) return false;
        p.alarms.arm(moduleId, posMs, alarm);
        p.kickAlarms();
        return true;
    }

    /** Player for the playback calls: needs "player-controls". */
    private PlayerActivity controlledPlayer(Activity activity) {
        if (!permissions.contains("player-controls")) return null;
        PlayerActivity p = playerOf(activity);
        return p == null || p.player == null ? null : p;
    }

    private static boolean playing(PlayerActivity p) {
        try { return FrameStep.playingForModules(p.player.isPlaying(), p.seekPreview); }
        catch (Exception e) { return false; }
    }

    @Override public boolean playerPause(Activity activity) {
        PlayerActivity p = controlledPlayer(activity);
        if (p == null) return false;
        if (playing(p)) p.togglePlayPause();
        return true;
    }

    @Override public boolean playerPlay(Activity activity) {
        PlayerActivity p = controlledPlayer(activity);
        if (p == null) return false;
        if (!playing(p)) p.togglePlayPause();
        return true;
    }

    @Override public boolean playerIsPlaying(Activity activity) {
        PlayerActivity p = controlledPlayer(activity);
        return p != null && playing(p);
    }

    @Override public long playerStepFrame(Activity activity, int direction) {
        if (direction != 1 && direction != -1) return -1;
        PlayerActivity p = controlledPlayer(activity);
        if (p == null) return -1;
        if (playing(p)) p.togglePlayPause();
        long frame = FrameStep.FALLBACK_FRAME_MS;
        try {
            org.videolan.libvlc.interfaces.IMedia.VideoTrack vt = p.player.getCurrentVideoTrack();
            if (vt != null) frame = FrameStep.frameMs(vt.frameRateNum, vt.frameRateDen);
        } catch (Exception ignored) {}
        long pos, len;
        try { pos = p.player.getTime(); len = p.player.getLength(); }
        catch (Exception e) { return -1; }
        // getTime lags a paused seek: step from the last paused target,
        // like the player's own seekBy, so quick repeated steps add up.
        if (p.pausedSeekTarget >= 0) pos = p.pausedSeekTarget;
        long t = p.clampPausedTarget(FrameStep.target(pos, direction, frame, len));
        p.requestSeek(t, true);
        return t;
    }

    @Override public boolean playerAddSubtitle(Activity activity, java.io.File file, boolean select) {
        PlayerActivity p = playerOf(activity);
        if (p == null || p.player == null || file == null) return false;
        // Only files the app (so a module) wrote to its private storage.
        if (!PlayerModuleSlots.insideDir(file, p.getFilesDir())) return false;
        if (!PlayerModuleSlots.acceptableSubtitle(file.getName(), file.length(), file.isFile()))
            return false;
        try {
            return p.player.addSlave(org.videolan.libvlc.interfaces.IMedia.Slave.Type.Subtitle,
                    android.net.Uri.fromFile(file), select);
        } catch (Exception e) {
            return false;
        }
    }

    // ---- 5.3: LAN media ("lan-media") ----

    @Override public LanDiscovery lanStartDiscovery(Context context, LanDiscoveryListener listener) {
        if (context == null || listener == null || !permissions.contains(LanMedia.PERMISSION)) {
            return () -> { };
        }
        return LanMedia.startDiscovery(context, moduleId, listener);
    }

    @Override public void lanList(Context context, String uri, LanListCallback callback) {
        if (callback == null) return;
        if (!permissions.contains(LanMedia.PERMISSION)) {
            callback.onList(null, LanMedia.ERROR_PERMISSION);
            return;
        }
        if (context == null || !LanMedia.listable(uri)) {
            callback.onList(null, LanMedia.ERROR_REACH);
            return;
        }
        LanMedia.list(context, uri, callback);
    }

    @Override public void refreshNetworkRows() {
        NetworkSourceSlots.requestRefresh();
    }

    // ---- 5.4: official Cast bridge ("cast") ----
    // Host-only capability: the Cast SDK needs manifest
    // declarations + Play Services, which a .nx cannot carry.
    // CastBridge gates on the permission and normalises; the
    // libVLC renderer work lives in CastVlcEngine.
    // Built lazily: field initialisers run before the
    // constructor assigns moduleId/permissions.
    private CastBridge castBridge;
    private CastBridge cast() {
        if (castBridge == null)
            castBridge = new CastBridge(moduleId, permissions);
        return castBridge;
    }

    @Override public CastSearch castStartDiscovery(Context context,
            CastListener listener) {
        return cast().startDiscovery(context, listener);
    }

    @Override public boolean castRegisterListener(Context context,
            CastListener listener) {
        return cast().registerListener(context, listener);
    }

    @Override public boolean castConnect(Context context, String deviceId) {
        return cast().connect(context, deviceId);
    }

    @Override public boolean castLoad(Context context, String url,
            String contentType, String title, long startPositionMs,
            String subtitleUrl, String subtitleType) {
        return cast().load(context, url, contentType, title,
                startPositionMs, subtitleUrl, subtitleType);
    }

    @Override public boolean castPlay(Context context) {
        return cast().play(context);
    }

    @Override public boolean castPause(Context context) {
        return cast().pause(context);
    }

    @Override public boolean castSeek(Context context, long positionMs) {
        return cast().seek(context, positionMs);
    }

    @Override public boolean castSetVolume(Context context, double volume) {
        return cast().setVolume(context, volume);
    }

    @Override public boolean castStop(Context context) {
        return cast().stop(context);
    }

    @Override public CastState castState(Context context) {
        return cast().state(context);
    }

    // ---- 5.3.3: saved SMB login ("smb-login") ----
    @Override public SmbLogin smbLogin(Context context, String host) {
        if (context == null || host == null || host.isEmpty()
                || !permissions.contains("smb-login")) return null;
        try {
            String[] creds = new Prefs(context).credsFor(host);
            if (creds == null || creds[0] == null || creds[0].isEmpty())
                return null;
            return new SmbLogin(creds[0],
                    creds[1] == null ? "" : creds[1], "");
        } catch (Throwable t) {
            return null;
        }
    }
}
