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
import android.os.IBinder;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

/**
 * v3.4.1-phone: the foreground service that keeps file copies alive
 * while the app is in the background or the screen is off. PHONE
 * ONLY — the TV tree does not have this file, and Neel said the TV
 * does not need it (on a TV the app stays in the foreground while
 * you copy).
 *
 * The bug it fixes: a copy ran on a plain thread owned by the
 * BrowserActivity. Minimise the app or turn the screen off and
 * Doze / App Standby suspended the process's network and CPU, and
 * the Wi-Fi radio could sleep — the transfer stalled until the user
 * came back (Neel, 10 Dec 2026: "transfer paused or stopped, if
 * you're back on, it resumed"). A foreground service is exempt
 * from Doze and keeps the process alive; the partial wake lock
 * keeps the CPU up; the Wi-Fi lock keeps the radio up. The copy
 * itself still runs on FileCopier's threads — this service only
 * holds the locks, shows progress, and lets the user cancel from
 * the notification.
 *
 * Lifecycle (ref-counted, because a single copy and a batch copy
 * are the only two entry points and they never overlap in
 * practice, but the count makes overlap safe anyway):
 *   FileCopier calls begin() when bytes are about to move and
 *   end() when the copy finishes, is cancelled, or fails. The
 *   first begin() starts the service + acquires both locks; the
 *   last end() releases them and stops the service.
 * Progress: FileCopier.reportProgress() calls updateProgress()
 * on every % change; the notification shows file name + %.
 * Cancel: the notification's Cancel action sets cancelRequested;
 * FileCopier.isCancelled() (checked in every transfer loop) sees
 * it and stops the copy the same way the dialog's Cancel button
 * does. The flag is cleared by begin(), so a later copy never
 * inherits an old cancel.
 * If the system kills the service, it is NOT restarted
 * (START_NOT_STICKY) — a restarted service with no transfer
 * behind it would be a zombie holding locks for nothing.
 */
public class TransferService extends Service {

    public static final String ACTION_BEGIN =
            "neel.nex.player.action.TRANSFER_BEGIN";
    public static final String ACTION_END =
            "neel.nex.player.action.TRANSFER_END";
    public static final String ACTION_PROGRESS =
            "neel.nex.player.action.TRANSFER_PROGRESS";
    public static final String ACTION_CANCEL =
            "neel.nex.player.action.TRANSFER_CANCEL";

    private static final String EXTRA_DONE = "done";
    private static final String EXTRA_TOTAL = "total";

    private static final String CHANNEL_ID = "nexplayer_transfers";
    private static final int NOTIF_ID = 4001;
    private static final String WAKE_TAG = "NexPlayer:transfer";
    private static final String WIFI_TAG = "NexPlayer:transfer";

    private static final int REQ_CONTENT = 4101;
    private static final int REQ_CANCEL = 4102;
    private static final int REQ_PROGRESS = 4103;

    /** How many copies are currently running. */
    private static final java.util.concurrent.atomic.AtomicInteger refCount =
            new java.util.concurrent.atomic.AtomicInteger(0);
    /** Set by the notification's Cancel action; read by
     *  FileCopier.isCancelled(). Cleared by begin(). */
    private static volatile boolean cancelRequested = false;
    /** The file currently moving (set by FileCopier.transferFile). */
    private static volatile String currentFile = null;
    private static volatile long currentDone = 0;
    private static volatile long currentTotal = 0;
    /** Last % the notification showed — updateProgress() only
     *  re-posts the notification when it changes. */
    private static volatile int lastPct = -1;

    // ---------------------------------------------------------------
    // In-flight items (R10): while a copy/move runs — sheet hidden
    // or not — its source items (and each destination file being
    // written) are registered here, so rename/delete/move/share on
    // them is refused until the transfer finishes. Without this, a
    // hidden sheet let the user rename a source mid-copy, and the
    // move completion then deleted by the old URI — which could be
    // a different, recreated file. Keys are normalized for compare
    // (FileOps.normalizeForCompare); an item is busy when it is, is
    // inside, or contains a registered URI.
    // ---------------------------------------------------------------
    private static final java.util.Set<String> inFlight =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    public static void registerInFlight(java.util.Collection<String> uris) {
        if (uris == null) return;
        for (String u : uris) if (u != null) inFlight.add(FileOps.normalizeForCompare(u));
    }

    public static void registerInFlight(String uri) {
        if (uri != null) inFlight.add(FileOps.normalizeForCompare(uri));
    }

    public static void unregisterInFlight(java.util.Collection<String> uris) {
        if (uris == null) return;
        for (String u : uris) if (u != null) inFlight.remove(FileOps.normalizeForCompare(u));
    }

    public static void unregisterInFlight(String uri) {
        if (uri != null) inFlight.remove(FileOps.normalizeForCompare(uri));
    }

    public static boolean isInFlight(String uri) {
        if (uri == null || inFlight.isEmpty()) return false;
        String n = FileOps.normalizeForCompare(uri);
        synchronized (inFlight) {
            for (String r : inFlight) {
                if (n.equals(r) || n.startsWith(r + "/") || r.startsWith(n + "/")) return true;
            }
        }
        return false;
    }

    /** A move that finished while its screen was gone still tells
     *  the user what happened, instead of silently leaving copies
     *  in both places. Posted on the transfer channel, separate id
     *  so it survives the progress notification being removed. */
    public static void notifyResult(Context ctx, String title, String text) {
        if (ctx == null) return;
        try {
            Context app = ctx.getApplicationContext();
            NotificationManager nm = (NotificationManager)
                    app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                        app.getString(R.string.transfer_notif_channel),
                        NotificationManager.IMPORTANCE_LOW);
                nm.createNotificationChannel(ch);
            }
            Intent i = new Intent(app, MainActivity.class);
            i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
            Notification n = new NotificationCompat.Builder(app, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_download)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                    .setContentIntent(PendingIntent.getActivity(app, REQ_CONTENT, i, flags))
                    .setAutoCancel(true)
                    .build();
            nm.notify(NOTIF_ID + 1, n);
        } catch (Exception ignored) {}
    }

    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private NotificationManager notificationManager;
    private boolean isForeground = false;

    // ---------------------------------------------------------------
    // Static API used by FileCopier. All of these are safe to call
    // from any thread; the intents are the cross-thread hand-off.
    // ---------------------------------------------------------------

    /** A copy is about to move bytes: start the service (first
     *  caller only) and clear any stale cancel request. */
    public static void begin(Context ctx) {
        if (ctx == null) return;
        cancelRequested = false;
        lastPct = -1;
        if (refCount.incrementAndGet() == 1) {
            try {
                Context app = ctx.getApplicationContext();
                Intent i = new Intent(app, TransferService.class);
                i.setAction(ACTION_BEGIN);
                ContextCompat.startForegroundService(app, i);
            } catch (Exception ignored) {
                // Starting a foreground service can be refused when
                // the app is in the background (API 26+) — the copy
                // itself still runs on its thread; it just has no
                // wake/Wi-Fi protection. Never crash a copy over it.
                refCount.decrementAndGet();
            }
        }
    }

    /** A copy finished / was cancelled / failed: release the
     *  service when the last one ends. */
    public static void end(Context ctx) {
        if (ctx == null) return;
        if (refCount.decrementAndGet() <= 0) {
            refCount.set(0);
            try {
                Context app = ctx.getApplicationContext();
                Intent i = new Intent(app, TransferService.class);
                i.setAction(ACTION_END);
                app.startService(i);
            } catch (Exception ignored) {}
        }
    }

    /** File currently moving — shown in the notification title. */
    public static void setCurrentFile(String name) {
        currentFile = name;
        lastPct = -1; // a new file always refreshes the notification
    }

    /** Progress update from FileCopier.reportProgress() (already
     *  throttled to % changes there). Sends an intent; the service
     *  rebuilds the notification. */
    public static void updateProgress(Context ctx, long done, long total) {
        if (ctx == null) return;
        currentDone = done;
        currentTotal = total;
        int pct = total > 0 ? (int) Math.min(100, done * 100 / total) : -1;
        if (pct == lastPct && pct >= 0) return;
        lastPct = pct;
        try {
            Context app = ctx.getApplicationContext();
            Intent i = new Intent(app, TransferService.class);
            i.setAction(ACTION_PROGRESS);
            i.putExtra(EXTRA_DONE, done);
            i.putExtra(EXTRA_TOTAL, total);
            app.startService(i);
        } catch (Exception ignored) {}
    }

    /** True after the notification's Cancel action, until the next
     *  begin(). Read by FileCopier.isCancelled(). */
    public static boolean isCancelRequested() {
        return cancelRequested;
    }

    // ---------------------------------------------------------------
    // Service lifecycle.
    // ---------------------------------------------------------------

    @Override
    public void onCreate() {
        super.onCreate();
        notificationManager =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || intent.getAction() == null) {
            // Restarted by the system with no transfer behind it —
            // nothing to protect. Do not linger holding locks.
            stopSelf();
            return START_NOT_STICKY;
        }
        String action = intent.getAction();
        if (ACTION_BEGIN.equals(action)) {
            acquireLocks();
            goForeground(buildNotification(
                    getString(R.string.transfer_notif_preparing), 0, 0));
        } else if (ACTION_PROGRESS.equals(action)) {
            long done = intent.getLongExtra(EXTRA_DONE, currentDone);
            long total = intent.getLongExtra(EXTRA_TOTAL, currentTotal);
            currentDone = done;
            currentTotal = total;
            Notification n = buildNotification(currentFile, done, total);
            if (isForeground) {
                notificationManager.notify(NOTIF_ID, n);
            } else {
                goForeground(n);
            }
        } else if (ACTION_CANCEL.equals(action)) {
            // Only the flag — the transfer thread owns the cleanup
            // (partial-file deletion + end()), exactly as the
            // dialog's Cancel button does.
            cancelRequested = true;
        } else if (ACTION_END.equals(action)) {
            releaseLocks();
            stopForeground(true);
            isForeground = false;
            currentFile = null;
            currentDone = 0;
            currentTotal = 0;
            lastPct = -1;
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        releaseLocks();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null; // never bound — started only, like the audio service
    }

    // ---------------------------------------------------------------
    // Locks: CPU + Wi-Fi, held only while a transfer runs.
    // ---------------------------------------------------------------

    private void acquireLocks() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_TAG);
                wakeLock.setReferenceCounted(false);
            }
            if (!wakeLock.isHeld()) wakeLock.acquire();
        } catch (Exception ignored) {}
        try {
            if (wifiLock == null) {
                WifiManager wm = (WifiManager) getApplicationContext()
                        .getSystemService(Context.WIFI_SERVICE);
                wifiLock = wm.createWifiLock(
                        WifiManager.WIFI_MODE_FULL_LOW_LATENCY, WIFI_TAG);
                wifiLock.setReferenceCounted(false);
            }
            if (!wifiLock.isHeld()) wifiLock.acquire();
        } catch (Exception ignored) {}
    }

    private void releaseLocks() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Exception ignored) {}
        try {
            if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        } catch (Exception ignored) {}
    }

    // ---------------------------------------------------------------
    // Notification.
    // ---------------------------------------------------------------

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                    getString(R.string.transfer_notif_channel),
                    NotificationManager.IMPORTANCE_LOW);
            ch.setDescription(getString(R.string.transfer_notif_channel_desc));
            ch.setShowBadge(false);
            notificationManager.createNotificationChannel(ch);
        }
    }

    private PendingIntent contentIntent() {
        Intent i = new Intent(this, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(this, REQ_CONTENT, i, flags);
    }

    private PendingIntent cancelIntent() {
        Intent i = new Intent(this, TransferService.class);
        i.setAction(ACTION_CANCEL);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getService(this, REQ_CANCEL, i, flags);
    }

    private Notification buildNotification(String file, long done, long total) {
        String title;
        if (file == null || file.trim().isEmpty()) {
            title = getString(R.string.transfer_notif_preparing);
        } else {
            title = getString(R.string.transfer_notif_copying, file);
        }
        String text;
        boolean indeterminate = total <= 0;
        int pct = indeterminate ? 0 : (int) Math.min(100, done * 100 / total);
        if (indeterminate) {
            text = getString(R.string.transfer_notif_progress_unknown);
        } else {
            text = getString(R.string.transfer_notif_progress,
                    MediaItem.formatSize(done), MediaItem.formatSize(total));
        }
        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(contentIntent())
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setProgress(100, pct, indeterminate)
                .addAction(R.drawable.ic_close,
                        getString(R.string.transfer_notif_cancel), cancelIntent());
        return b.build();
    }

    /** Promote to a foreground service (the audio service's
     *  goForeground pattern). The dataSync type is what lets the
     *  system keep the service alive with the screen off. */
    private void goForeground(Notification n) {
        if (isForeground) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(this, NOTIF_ID, n,
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIF_ID, n);
            }
            isForeground = true;
        } catch (Exception ignored) {
            // startForeground can throw if the service was stopped
            // first (a copy that ended instantly) — the copy is
            // already done, nothing to protect.
        }
    }
}
