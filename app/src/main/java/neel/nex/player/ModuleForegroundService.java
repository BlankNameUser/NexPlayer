package neel.nex.player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import java.util.LinkedHashMap;
import java.util.Map;

import neel.nex.player.modules.host.ModuleHost;

/** Host foreground-service proxy for .nx modules (5.0.14-test).
 *  A module cannot declare its own Android service (its classes
 *  are not in the APK manifest), so the host owns ONE dataSync
 *  foreground service and lends it out per module id: the module
 *  keeps its own work (sockets/threads) in module code, this
 *  service only holds the process alive — notification with a
 *  Stop action, partial wake lock, Wi-Fi lock — plus the two
 *  host-side guards a LAN server needs: an auto-off timer and
 *  Wi-Fi change/loss watching (polled every few seconds against
 *  the network snapshot taken at start; a changed IP/SSID stops
 *  the module so a server never lingers on the wrong network).
 *
 *  No new permissions: FOREGROUND_SERVICE +
 *  FOREGROUND_SERVICE_DATA_SYNC + WAKE_LOCK + ACCESS_WIFI_STATE
 *  are already declared for transfers/audio. Multicast lock is
 *  deliberately NOT requested — mDNS registration goes through
 *  the system NsdManager daemon, which needs no multicast lock
 *  (that lock is only for receiving multicast in-process).
 *
 *  START_NOT_STICKY: if the system kills the process the module
 *  work dies with it; a restarted empty proxy would be a zombie. */
public class ModuleForegroundService extends Service {
    static final String ACTION_START = "neel.nex.player.action.MODULE_SERVICE_START";
    static final String ACTION_UPDATE = "neel.nex.player.action.MODULE_SERVICE_UPDATE";
    static final String ACTION_STOP = "neel.nex.player.action.MODULE_SERVICE_STOP";
    static final String EXTRA_MODULE_ID = "module_id";
    private static final String EXTRA_TITLE = "title";
    private static final String EXTRA_TEXT = "text";
    private static final String EXTRA_AUTO_OFF = "auto_off_minutes";

    private static final String CHANNEL_ID = "nexplayer_modules";
    private static final long POLL_MS = 4000;

    /** One running module slot. Events + network snapshot live in
     *  process memory only — exactly as long as the module work. */
    static final class Slot {
        final String moduleId;
        String title, text;
        int autoOffMinutes;
        ModuleHost.ServiceEvents events;
        String startIp = "", startSsid = "";
        long deadlineMs; // 0 = no auto-off
        Slot(String id) { moduleId = id; }
    }

    private static final Map<String, Slot> SLOTS = new LinkedHashMap<>();
    private static ModuleForegroundService instance;

    // ------------------------------------------------ static API
    /** Register/replace a slot and start the proxy. Returns false
     *  when Android refuses the foreground start. */
    static synchronized boolean start(Context ctx, String moduleId, String title,
                                      String text, int autoOffMinutes,
                                      ModuleHost.ServiceEvents events) {
        if (ctx == null || moduleId == null || moduleId.isEmpty()) return false;
        Slot slot = SLOTS.get(moduleId);
        if (slot == null) { slot = new Slot(moduleId); SLOTS.put(moduleId, slot); }
        slot.title = title; slot.text = text;
        slot.autoOffMinutes = Math.max(0, autoOffMinutes);
        slot.events = events;
        ModuleHost.NetworkState net = HostBridge.networkStateOf(ctx);
        slot.startIp = net.wifiIp; slot.startSsid = net.ssid;
        slot.deadlineMs = slot.autoOffMinutes > 0
                ? System.currentTimeMillis() + slot.autoOffMinutes * 60000L : 0;
        try {
            Intent i = new Intent(ctx.getApplicationContext(),
                    ModuleForegroundService.class);
            i.setAction(ACTION_START);
            i.putExtra(EXTRA_MODULE_ID, moduleId);
            i.putExtra(EXTRA_TITLE, title);
            i.putExtra(EXTRA_TEXT, text);
            i.putExtra(EXTRA_AUTO_OFF, slot.autoOffMinutes);
            ContextCompat.startForegroundService(ctx.getApplicationContext(), i);
            return true;
        } catch (Exception e) {
            SLOTS.remove(moduleId);
            return false;
        }
    }

    static synchronized boolean update(Context ctx, String moduleId,
                                       String title, String text) {
        Slot slot = SLOTS.get(moduleId);
        if (slot == null) return false;
        slot.title = title; slot.text = text;
        if (instance != null) instance.refreshNotifications();
        return true;
    }

    /** Caller-owned stop: drop the slot, no events callback. */
    static synchronized void stop(Context ctx, String moduleId) {
        SLOTS.remove(moduleId);
        if (instance != null) instance.afterSlotRemoved();
        else if (SLOTS.isEmpty() && ctx != null) {
            try {
                ctx.getApplicationContext().stopService(new Intent(
                        ctx.getApplicationContext(), ModuleForegroundService.class));
            } catch (Exception ignored) {}
        }
    }

    static synchronized boolean running(String moduleId) {
        return SLOTS.containsKey(moduleId);
    }

    /** Loader delete path: force-stop a module's slot and tell the
     *  module why ("delete") so it closes sockets/wipes state
     *  before its .nx file disappears. Safe with no context and
     *  when nothing is running. */
    static void forceStop(String moduleId, String reason) {
        Slot slot;
        synchronized (ModuleForegroundService.class) {
            slot = SLOTS.remove(moduleId);
        }
        if (slot == null) return;
        notifyStop(slot, reason);
        ModuleForegroundService svc = instance;
        if (svc != null) svc.afterSlotRemoved();
    }

    private static void notifyStop(Slot slot, String reason) {
        if (slot.events == null) return;
        // Module stop work (closing sockets) must not block the
        // caller (delete flow / notification tap) for long.
        new Thread(() -> {
            try { slot.events.onServiceStopRequested(reason); }
            catch (Throwable ignored) {}
        }, "nex-module-service-stop").start();
    }

    // ------------------------------------------------ service
    private NotificationManager notifications;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private boolean foreground;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            checkGuards();
            synchronized (ModuleForegroundService.class) {
                if (!SLOTS.isEmpty()) handler.postDelayed(this, POLL_MS);
            }
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        notifications = (NotificationManager)
                getSystemService(Context.NOTIFICATION_SERVICE);
        createChannel();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || intent.getAction() == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        String action = intent.getAction();
        String moduleId = intent.getStringExtra(EXTRA_MODULE_ID);
        if (ACTION_STOP.equals(action) && moduleId != null) {
            // Notification Stop: module stops its own work first.
            forceStop(moduleId, "user");
            return START_NOT_STICKY;
        }
        synchronized (ModuleForegroundService.class) {
            if (SLOTS.isEmpty()) { stopSelf(); return START_NOT_STICKY; }
        }
        acquireLocks();
        refreshNotifications();
        handler.removeCallbacks(poll);
        handler.postDelayed(poll, POLL_MS);
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        handler.removeCallbacks(poll);
        releaseLocks();
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    /** Auto-off + network-change guards, polled. A slot whose
     *  deadline passed or whose Wi-Fi IP/SSID no longer matches
     *  the start snapshot is stopped with its reason. */
    private void checkGuards() {
        long now = System.currentTimeMillis();
        ModuleHost.NetworkState net = null;
        java.util.List<String[]> due = new java.util.ArrayList<>();
        synchronized (ModuleForegroundService.class) {
            for (Slot s : SLOTS.values()) {
                if (s.deadlineMs > 0 && now >= s.deadlineMs) {
                    due.add(new String[]{s.moduleId, "timer"});
                    continue;
                }
                if (net == null) net = HostBridge.networkStateOf(this);
                boolean ipChanged = !s.startIp.isEmpty()
                        && !s.startIp.equals(net.wifiIp);
                boolean ssidChanged = !s.startSsid.isEmpty()
                        && !net.ssid.isEmpty() && !s.startSsid.equals(net.ssid);
                if (!net.wifiConnected || ipChanged || ssidChanged)
                    due.add(new String[]{s.moduleId, "network"});
            }
        }
        for (String[] d : due) forceStop(d[0], d[1]);
    }

    private void afterSlotRemoved() {
        synchronized (ModuleForegroundService.class) {
            if (!SLOTS.isEmpty()) { refreshNotifications(); return; }
        }
        handler.removeCallbacks(poll);
        releaseLocks();
        try { stopForeground(true); } catch (Exception ignored) {}
        foreground = false;
        stopSelf();
    }

    // ------------------------------------------------ locks
    private void acquireLocks() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                        "NexPlayer:module-service");
                wakeLock.setReferenceCounted(false);
            }
            if (!wakeLock.isHeld()) wakeLock.acquire();
        } catch (Exception ignored) {}
        try {
            if (wifiLock == null) {
                WifiManager wm = (WifiManager) getApplicationContext()
                        .getSystemService(Context.WIFI_SERVICE);
                wifiLock = wm.createWifiLock(
                        WifiManager.WIFI_MODE_FULL_LOW_LATENCY,
                        "NexPlayer:module-service");
                wifiLock.setReferenceCounted(false);
            }
            if (!wifiLock.isHeld()) wifiLock.acquire();
        } catch (Exception ignored) {}
    }

    private void releaseLocks() {
        try { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); }
        catch (Exception ignored) {}
        try { if (wifiLock != null && wifiLock.isHeld()) wifiLock.release(); }
        catch (Exception ignored) {}
    }

    // ------------------------------------------------ notification
    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && notifications.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                    "Module services", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Running NexPlayer modules (e.g. SMB Server)");
            ch.setShowBadge(false);
            notifications.createNotificationChannel(ch);
        }
    }

    private static int notifId(String moduleId) {
        return 4200 + (Math.abs(moduleId.hashCode()) % 400);
    }

    private void refreshNotifications() {
        java.util.List<Slot> slots;
        synchronized (ModuleForegroundService.class) {
            slots = new java.util.ArrayList<>(SLOTS.values());
        }
        if (slots.isEmpty()) { afterSlotRemoved(); return; }
        boolean first = true;
        for (Slot s : slots) {
            Notification n = buildNotification(s);
            if (first && !foreground) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ServiceCompat.startForeground(this, notifId(s.moduleId), n,
                                android.content.pm.ServiceInfo
                                        .FOREGROUND_SERVICE_TYPE_DATA_SYNC);
                    } else {
                        startForeground(notifId(s.moduleId), n);
                    }
                    foreground = true;
                } catch (Exception ignored) {}
            } else {
                notifications.notify(notifId(s.moduleId), n);
            }
            first = false;
        }
    }

    private Notification buildNotification(Slot s) {
        Intent open = new Intent(this, ModuleScreenActivity.class);
        open.putExtra(ModuleScreenActivity.EXTRA_MODULE_ID, s.moduleId);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
            flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent content = PendingIntent.getActivity(
                this, notifId(s.moduleId), open, flags);
        Intent stop = new Intent(this, ModuleForegroundService.class);
        stop.setAction(ACTION_STOP);
        stop.putExtra(EXTRA_MODULE_ID, s.moduleId);
        PendingIntent stopPi = PendingIntent.getService(
                this, notifId(s.moduleId) + 1000, stop, flags);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_server)
                .setContentTitle(s.title == null ? "Module running" : s.title)
                .setContentText(s.text == null ? "" : s.text)
                .setStyle(new NotificationCompat.BigTextStyle()
                        .bigText(s.text == null ? "" : s.text))
                .setContentIntent(content)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .addAction(R.drawable.ic_stop, "Stop", stopPi)
                .build();
    }
}
