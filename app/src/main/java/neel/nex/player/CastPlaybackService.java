package neel.nex.player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Build;
import android.os.IBinder;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.media.app.NotificationCompat.MediaStyle;

import java.util.List;

import neel.nex.player.modules.host.ModuleHost;

/** VLC-style cast media notification (5.4.17): a
 *  mediaPlayback foreground service holding a MediaSession
 *  while a file casts — artwork, title, "Playing on <TV>",
 *  play/pause, -10s / +10s, a real seek bar (metadata
 *  duration + playback-state position/speed from the
 *  engine tick, ACTION_SEEK_TO wired to the engine) and an
 *  output-picker action that opens Displays. Every control
 *  drives the same CastBridge the cast screen uses; no
 *  fake state is published (position/duration are the
 *  engine's, volume is never claimed — receiver volume is
 *  unreadable, so there is no volume control anywhere).
 *  The service also saves the resume position from the
 *  tick (throttled), so leaving the player screen does
 *  not stop resume saving. It stops itself when the cast
 *  ends, errors, loses the TV, or is stopped/disconnected;
 *  paused keeps the notification, like VLC.
 *  Host code, dormant without the enabler module: it is
 *  only ever started from cast load paths, which require
 *  the enabler, and its commands re-check the gate. */
public class CastPlaybackService extends Service {
    static final String ACTION_REFRESH =
            "neel.nex.player.cast.REFRESH";
    private static final String ACTION_TOGGLE =
            "neel.nex.player.cast.TOGGLE";
    private static final String ACTION_REWIND =
            "neel.nex.player.cast.REWIND";
    private static final String ACTION_FORWARD =
            "neel.nex.player.cast.FORWARD";
    private static final String ACTION_STOP =
            "neel.nex.player.cast.STOP";
    private static final String CUSTOM_OUTPUT =
            "neel.nex.player.cast.OUTPUT";
    private static final String CHANNEL_ID = "cast_playback";
    private static final int NOTIF_ID = 4717;
    private static final long SEEK_STEP_MS = 10_000L;

    private MediaSessionCompat session;
    private CastBridge bridge;
    private ModuleHost.CastState state;
    private String title = "";
    private String historyKey = "";
    private long lastSaveMs;
    private String lastSignature = "";
    private boolean foreground;

    private final ModuleHost.CastListener listener =
            new ModuleHost.CastListener() {
        @Override public void onDevices(
                List<ModuleHost.CastDevice> devices) {}
        @Override public void onState(
                ModuleHost.CastState s) {
            if (s == null) return;
            state = s;
            saveResumeThrottled(s);
            if (isTerminal(s.stage)) {
                saveResumeNow(s);
                stopSelfClean();
                return;
            }
            publish();
        }
    };

    static boolean isTerminal(String stage) {
        return "ended".equals(stage) || "error".equals(stage)
                || "device-lost".equals(stage)
                || "idle".equals(stage)
                || "discovering".equals(stage);
    }

    @Override public void onCreate() {
        super.onCreate();
        createChannel();
        session = new MediaSessionCompat(this, "NexPlayerCast");
        session.setFlags(
                MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS
                | MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setCallback(new MediaSessionCompat.Callback() {
            @Override public void onPlay() { commandPlay(); }
            @Override public void onPause() { commandPause(); }
            @Override public void onSeekTo(long pos) {
                if (bridge != null) bridge.seek(
                        CastPlaybackService.this, pos);
            }
            @Override public void onRewind() {
                seekBy(-SEEK_STEP_MS);
            }
            @Override public void onSkipToPrevious() {
                seekBy(-SEEK_STEP_MS);
            }
            @Override public void onSkipToNext() {
                seekBy(SEEK_STEP_MS);
            }
            @Override public void onFastForward() {
                seekBy(SEEK_STEP_MS);
            }
            @Override public void onStop() { commandStop(); }
            @Override public void onCustomAction(
                    String action, android.os.Bundle extras) {
                if (CUSTOM_OUTPUT.equals(action))
                    openDisplays();
            }
        });
        session.setActive(true);
    }

    @Override public int onStartCommand(Intent intent,
            int flags, int startId) {
        if (!CastHostState.isEnabled(this)) {
            stopSelfClean();
            return START_NOT_STICKY;
        }
        if (intent != null) {
            String t = intent.getStringExtra("title");
            if (t != null && !t.isEmpty()) title = t;
            String hk = intent.getStringExtra("historyKey");
            if (hk != null && !hk.isEmpty()) historyKey = hk;
            String action = intent.getAction();
            if (ACTION_TOGGLE.equals(action)) {
                toggle();
                if (!foreground) stopSelfClean();
                return START_NOT_STICKY;
            }
            if (ACTION_REWIND.equals(action)) {
                seekBy(-SEEK_STEP_MS);
                if (!foreground) stopSelfClean();
                return START_NOT_STICKY;
            }
            if (ACTION_FORWARD.equals(action)) {
                seekBy(SEEK_STEP_MS);
                if (!foreground) stopSelfClean();
                return START_NOT_STICKY;
            }
            if (ACTION_STOP.equals(action)) {
                commandStop();
                return START_NOT_STICKY;
            }
        }
        if (title.isEmpty()) title = CastNotify.title;
        if (historyKey.isEmpty())
            historyKey = CastNotify.historyKey;
        ensureBridge();
        // Foreground at once (mediaPlayback), then publish
        // the real state; the tick keeps it honest.
        goForeground(buildNotification());
        if (bridge != null) {
            ModuleHost.CastState s = bridge.state(this);
            if (s != null) {
                state = s;
                if (isTerminal(s.stage)
                        && !"selected".equals(s.stage)) {
                    // Started for a cast that already ended.
                    stopSelfClean();
                    return START_NOT_STICKY;
                }
            }
        }
        publish();
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        if (bridge != null)
            bridge.registerListener(this, null);
        bridge = null;
        if (session != null) {
            session.setActive(false);
            session.release();
            session = null;
        }
        foreground = false;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    // ---- commands (all through the gated bridge) ----

    private void ensureBridge() {
        if (bridge == null)
            bridge = PlayerCastMode.bridgeFor(
                    this, "host-notify");
        // Always (re)register (6.0.2): stopSelfClean
        // unregisters but keeps this instance/bridge, and
        // a later start on the same instance used to skip
        // registration entirely — the notification then
        // never received another snapshot and its icon
        // stayed static while the controller changed.
        // Registration is idempotent (same key) and the
        // engine force-delivers the current snapshot.
        if (bridge != null)
            bridge.registerListener(this, listener);
    }

    /** Load the engine snapshot now and publish it: the
     *  notification icon follows the single source of
     *  truth even if a broadcast was deduped/missed.
     *  Called after every transport command, both
     *  directions (notification tap and media session). */
    private void publishSnapshot() {
        ensureBridge();
        if (bridge == null) return;
        ModuleHost.CastState s = bridge.state(this);
        if (s == null) return;
        state = s;
        if (isTerminal(s.stage)) {
            saveResumeNow(s);
            stopSelfClean();
            return;
        }
        publish();
    }

    private void toggle() {
        ensureBridge();
        if (bridge == null) return;
        // Decision from the loaded engine snapshot via
        // the shared live-state logic (6.0.2), then the
        // post-command snapshot publish drives both this
        // notification and (via broadcast) the controller.
        ModuleHost.CastState s = bridge.state(this);
        if (s != null && CastLiveState.playing(s.stage))
            bridge.pause(this);
        else
            bridge.play(this);
        publishSnapshot();
    }

    private void commandPlay() {
        ensureBridge();
        if (bridge != null) bridge.play(this);
        publishSnapshot();
    }

    private void commandPause() {
        ensureBridge();
        if (bridge != null) bridge.pause(this);
        publishSnapshot();
    }

    private void seekBy(long deltaMs) {
        ensureBridge();
        if (bridge == null) return;
        ModuleHost.CastState s = bridge.state(this);
        if (s == null) return;
        // 5.4.19: +-10 must work even while duration is
        // still unknown under sout (seek bar scrub did).
        long target = s.positionMs + deltaMs;
        if (s.durationMs > 0)
            target = Math.min(s.durationMs, target);
        target = Math.max(0, target);
        bridge.seek(this, target);
        publishSnapshot();
    }

    private void commandStop() {
        if (state != null) saveResumeNow(state);
        // Full disconnect semantics (selection cleared,
        // headers/icons refresh, status wording) live in
        // CastHostState; it also stops this service.
        CastHostState.get().stopCast();
        stopSelfClean();
    }

    private void openDisplays() {
        Intent i = new Intent(this, CastDisplaysActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(i); } catch (Exception ignored) {}
    }

    private void stopSelfClean() {
        if (bridge != null)
            bridge.registerListener(this, null);
        try {
            stopForeground(true);
        } catch (Exception ignored) {}
        foreground = false;
        // Next start on this instance must republish from
        // the snapshot, never signature-suppress it.
        lastSignature = "";
        stopSelf();
    }

    // ---- resume position (existing HistoryStore) ----

    private void saveResumeThrottled(ModuleHost.CastState s) {
        long now = System.currentTimeMillis();
        if (s.positionMs > 0 && now - lastSaveMs >= 5000) {
            lastSaveMs = now;
            saveResumeNow(s);
        }
    }

    private void saveResumeNow(ModuleHost.CastState s) {
        if (s == null || s.positionMs <= 0
                || historyKey == null || historyKey.isEmpty())
            return;
        try {
            new HistoryStore(this).savePosition(
                    historyKey, s.positionMs, s.durationMs);
        } catch (Exception ignored) {}
    }

    // ---- MediaSession + notification publishing ----

    /** Shared live-state logic (6.0.2): the notification
     *  icon and the controller icon derive playing from
     *  the same snapshot stage the same way. */
    private boolean playing() {
        return state != null
                && CastLiveState.playing(state.stage);
    }

    private String stateLine() {
        String device = state == null
                || state.deviceName.isEmpty()
                ? "TV" : state.deviceName;
        if (state == null) return "Connecting…";
        switch (state.stage) {
            case "loading":
                return "Connecting to " + device + "…";
            case "buffering":
                return "Buffering on " + device + "…";
            case "playing":
                return "Playing on " + device;
            case "paused":
                return "Paused on " + device;
            case "selected":
                return "Connected to " + device;
            default:
                return "Casting to " + device;
        }
    }

    private Bitmap artwork() {
        if (CastNotify.artwork != null)
            return CastNotify.artwork;
        try {
            return BitmapFactory.decodeResource(
                    getResources(), R.mipmap.ic_launcher);
        } catch (Exception e) {
            return null;
        }
    }

    private void publish() {
        if (session == null) return;
        long pos = state == null ? 0 : state.positionMs;
        long dur = state == null ? 0 : state.durationMs;
        boolean playing = playing();
        int pbState = state == null
                ? PlaybackStateCompat.STATE_CONNECTING
                : playing
                // Buffering publishes PLAYING so system
                // media UI keeps pause button (BUFFERING
                // replaces it with spinner, Neel); text
                // line still honestly says Buffering.
                ? PlaybackStateCompat.STATE_PLAYING
                : "paused".equals(state.stage)
                        ? PlaybackStateCompat.STATE_PAUSED
                        : PlaybackStateCompat.STATE_CONNECTING;
        try {
            MediaMetadataCompat.Builder mb =
                    new MediaMetadataCompat.Builder()
                    .putString(
                        MediaMetadataCompat.METADATA_KEY_TITLE,
                        displayTitle())
                    .putString(
                        MediaMetadataCompat
                                .METADATA_KEY_DISPLAY_TITLE,
                        displayTitle())
                    .putString(
                        MediaMetadataCompat.METADATA_KEY_ARTIST,
                        stateLine())
                    // Duration drives the system seek bar.
                    .putLong(
                        MediaMetadataCompat.METADATA_KEY_DURATION,
                        dur);
            Bitmap art = artwork();
            if (art != null) {
                mb.putBitmap(MediaMetadataCompat
                        .METADATA_KEY_ALBUM_ART, art);
                mb.putBitmap(MediaMetadataCompat
                        .METADATA_KEY_DISPLAY_ICON, art);
            }
            session.setMetadata(mb.build());
            session.setPlaybackState(
                    new PlaybackStateCompat.Builder()
                    .setActions(
                        PlaybackStateCompat.ACTION_PLAY
                        | PlaybackStateCompat.ACTION_PAUSE
                        | PlaybackStateCompat.ACTION_PLAY_PAUSE
                        | PlaybackStateCompat.ACTION_SEEK_TO
                        | PlaybackStateCompat.ACTION_REWIND
                        | PlaybackStateCompat.ACTION_FAST_FORWARD
                        | PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
                        | PlaybackStateCompat.ACTION_SKIP_TO_NEXT
                        | PlaybackStateCompat.ACTION_STOP)
                    .addCustomAction(
                        new PlaybackStateCompat.CustomAction
                                .Builder(CUSTOM_OUTPUT,
                                        "Output",
                                        R.drawable.ic_cast_outline)
                                .build())
                    // Position + speed: the system extrapolates
                    // the seek bar between engine ticks.
                    .setState(pbState, pos,
                            playing ? 1.0f : 0f)
                    .build());
        } catch (Exception ignored) {}
        // Notification rebuild only on a visible change
        // (stage / title / artwork), never per tick.
        String signature = (state == null ? "" : state.stage)
                + "|" + playing()
                + "|" + displayTitle() + "|" + stateLine()
                + "|" + System.identityHashCode(
                        CastNotify.artwork);
        if (signature.equals(lastSignature) && foreground)
            return;
        lastSignature = signature;
        Notification n = buildNotification();
        if (foreground) {
            NotificationManager nm = (NotificationManager)
                    getSystemService(
                            Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, n);
        } else {
            goForeground(n);
        }
    }

    private String displayTitle() {
        return title == null || title.isEmpty()
                ? "Cast" : title;
    }

    private PendingIntent serviceAction(String action,
                                        int requestCode) {
        Intent i = new Intent(this, CastPlaybackService.class);
        i.setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
            flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getService(
                this, requestCode, i, flags);
    }

    private PendingIntent contentIntent() {
        // Reopen the portrait cast screen without reloading
        // the file (PlayerActivity cast-reopen extra).
        Intent i = new Intent(this, PlayerActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        i.putExtra(PlayerActivity.EXTRA_CAST_REOPEN, true);
        i.putExtra(PlayerActivity.EXTRA_URI, CastNotify.uri);
        i.putExtra(PlayerActivity.EXTRA_TITLE, displayTitle());
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
            flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(this, 4718, i, flags);
    }

    private PendingIntent outputIntent() {
        Intent i = new Intent(this, CastDisplaysActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
            flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(this, 4719, i, flags);
    }

    private Notification buildNotification() {
        boolean playing = playing();
        NotificationCompat.Builder b =
                new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_cast_outline)
                .setContentTitle(displayTitle())
                .setContentText(stateLine())
                .setLargeIcon(artwork())
                .setContentIntent(contentIntent())
                .setDeleteIntent(
                        serviceAction(ACTION_STOP, 4720))
                .setOngoing(playing)
                .setShowWhen(false)
                .setCategory(
                        NotificationCompat.CATEGORY_TRANSPORT)
                .setVisibility(
                        NotificationCompat.VISIBILITY_PUBLIC)
                .addAction(R.drawable.ic_rewind, "Back 10 seconds",
                        serviceAction(ACTION_REWIND, 4721))
                .addAction(playing ? R.drawable.ic_pause
                                : R.drawable.ic_play,
                        CastLiveState.notificationLabel(
                                state == null ? ""
                                        : state.stage),
                        serviceAction(ACTION_TOGGLE, 4722))
                .addAction(R.drawable.ic_forward,
                        "Forward 10 seconds",
                        serviceAction(ACTION_FORWARD, 4723))
                .addAction(R.drawable.ic_cast_outline, "Output",
                        outputIntent())
                .setStyle(new MediaStyle()
                        .setMediaSession(session == null ? null
                                : session.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2));
        return b.build();
    }

    private void goForeground(Notification n) {
        if (foreground) return;
        try {
            if (Build.VERSION.SDK_INT
                    >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(this, NOTIF_ID, n,
                    android.content.pm.ServiceInfo
                        .FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIF_ID, n);
            }
            foreground = true;
        } catch (Exception ignored) {
            // Promotion refused: casting continues; controls
            // stay on the cast screen / Displays.
        }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT
                >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Cast playback",
                    NotificationManager.IMPORTANCE_LOW);
            ch.setDescription(
                    "Controls while a file plays on the TV");
            ch.setShowBadge(false);
            NotificationManager nm = (NotificationManager)
                    getSystemService(
                            Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }
}
