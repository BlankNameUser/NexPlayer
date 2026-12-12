package neel.nex.player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;
import androidx.media.app.NotificationCompat.MediaStyle;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.interfaces.IMedia;

import java.io.File;
import java.util.ArrayList;
import java.util.Locale;

/**
 * v2.3-phone: the AUDIO playback service — ported from original VLC.
 *
 * The bug it fixes (v2.2): AudioPlayerActivity owned the libVLC
 * MediaPlayer directly and paused it in onPause, so the music stopped
 * the moment the screen turned off OR the app was minimised — and
 * only resumed (from the stale paused position) when the user came
 * back. Original VLC never does that: audio keeps playing with the
 * screen off and the app in the background.
 *
 * VLC's answer (cloned vlc-android source, PlaybackService.kt +
 * MediaSessionCallback.kt): playback lives in a FOREGROUND SERVICE,
 * not in the activity. The service holds the player, a partial wake
 * lock ("Make sure the audio player will acquire a wake-lock while
 * playing. If we don't do that, the CPU might go to sleep while the
 * song is playing, causing playback to stop."), a media notification
 * and a MediaSession — the activity is only a remote control for it.
 * This is that pattern, rebuilt in Java on NexPlayer's own engine:
 *
 *   - The service owns the LibVLC engine + MediaPlayer + queue, the
 *     metadata parse (title/artist/album/art, VLC's parse + ArtworkURL
 *     approach), the SMB retry, and the HistoryStore resume — all the
 *     logic that used to live in AudioPlayerActivity, moved here
 *     unchanged in behaviour.
 *   - Foreground + notification: the service runs in the foreground
 *     (FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, like VLC's
 *     forceForeground/startForegroundCompat) with a media notification
 *     — previous / play-pause / next / stop, track title + artist, and
 *     the cover art as the large icon. The notification is how the
 *     user stops playback when the app is not open.
 *   - Partial wake lock: held ONLY while actually playing, released
 *     on pause and on stop — so the CPU stays alive with the screen
 *     off while music plays, and there is no drain when it does not.
 *   - Audio focus (VLC: AudioManager + MediaSession): a call or
 *     another app taking focus pauses us; a transient loss resumes
 *     when focus comes back; a permanent loss pauses for good.
 *     Headset unplug (ACTION_AUDIO_BECOMING_NOISY) pauses, like VLC.
 *   - MediaSession: lock-screen + headset buttons (play/pause,
 *     next/previous, seek) work through the session, with live
 *     metadata and playback state — VLC's MediaSessionCallback
 *     pattern, same callbacks.
 *
 * Lifecycle — when playback keeps going, when it stops:
 *   - Keeps playing: screen off, app minimised/backgrounded, user
 *     presses Back out of the audio screen (the screen closes, the
 *     music does not), app swiped away from recents (the service is
 *     foreground, like VLC).
 *   - Stops: the Stop action in the notification, the queue ending
 *     (last track finishes), or an unrecoverable playback error. Any
 *     stop releases the wake lock, abandons audio focus, deactivates
 *     the session, removes the notification and stops the service —
 *     no orphan service, no silent battery drain, no notification
 *     left behind.
 *   - Pausing (notification, activity, headset, focus loss) pauses
 *     only: the service and notification stay, ready to resume.
 *   - The activity re-syncs: when it binds (or rebinds after the app
 *     was minimised) it reads the service's LIVE track, position and
 *     play state — it never restarts the track and never resumes from
 *     a stale paused position.
 *
 * PlayerActivity (video) is untouched — video still pauses on
 * background, exactly as before. This service is AUDIO ONLY and
 * video is never routed through it.
 */
public class AudioPlaybackService extends Service {

    public static final String ACTION_PLAY_QUEUE = "neel.nex.player.action.PLAY_QUEUE";
    public static final String ACTION_TOGGLE = "neel.nex.player.action.TOGGLE";
    public static final String ACTION_NEXT = "neel.nex.player.action.NEXT";
    public static final String ACTION_PREV = "neel.nex.player.action.PREV";
    public static final String ACTION_STOP = "neel.nex.player.action.STOP";
    /** Media-session custom action for Stop. The standard
     *  ACTION_STOP is declared too, but AOSP's QS media card only
     *  renders prev/play/next from the standard set — custom
     *  actions are what it draws as extra buttons beside them, so
     *  this is what puts a tappable Stop on the lock-screen / QS
     *  card itself instead of only in the expanded notification. */
    private static final String CUSTOM_ACTION_STOP = "neel.nex.player.action.STOP_CUSTOM";

    private static final int NOTIF_ID = 1001;
    private static final String CHANNEL_ID = "nexplayer_audio";
    private static final String WAKE_TAG = "NexPlayer:audio";

    private static final int REQ_CONTENT = 1;
    private static final int REQ_TOGGLE = 2;
    private static final int REQ_NEXT = 3;
    private static final int REQ_PREV = 4;
    private static final int REQ_STOP = 5;

    /** The activity's view of the service. All callbacks are posted
     *  to the main thread. */
    public interface PlaybackListener {
        void onTrackChanged();
        void onPlayStateChanged(boolean playing);
        void onMetadataChanged();
        void onError(String message);
        void onQueueEnded();
        /** Explicit stop (notification / lock screen / in-app Stop):
         *  playback is over and the service is going away. */
        void onStopped();
        /** Sleep timer set / changed / cancelled / expired (4.5.0).
         *  The activity re-reads getSleepRemainingMs() for its pill. */
        void onSleepTimerChanged();
    }

    public class LocalBinder extends Binder {
        public AudioPlaybackService getService() { return AudioPlaybackService.this; }
    }

    private final IBinder binder = new LocalBinder();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    /** v2.5.5: 30 s history auto-save, ported from TV 2.5.3 —
     *  savePosition() used to run only on events (pause, stop,
     *  destroy, track end) — a crash mid-play lost everything
     *  since the last event. This re-posts itself every 30 s and
     *  saves only while actually playing (never while paused).
     *  Reuses savePosition(), so the history-enabled setting and
     *  the watched rule are unchanged. Removed in onDestroy. */
    private static final long AUTO_SAVE_INTERVAL_MS = 30_000L;
    private final Runnable autoSaveRunnable = new Runnable() {
        @Override public void run() {
            if (player != null && player.isPlaying()) savePosition();
            mainHandler.postDelayed(this, AUTO_SAVE_INTERVAL_MS);
        }
    };

    /** 4.5.0 sleep timer. Service-owned, so it keeps counting
     *  with the UI closed/backgrounded and the screen off (the
     *  partial wake lock held while playing keeps the main-looper
     *  handler able to fire on time). Deadline is on the monotonic
     *  elapsed-realtime clock (includes deep sleep, immune to wall
     *  clock changes); one handler callback, re-armed only when
     *  the timer is set/replaced. Track changes never touch it.
     *  Expiry is exactly the manual Stop: stopPlayback() saves the
     *  position and releases wake lock / focus / session /
     *  notification, and any manual stop cancels the timer first,
     *  so it can never fire twice or resurrect a stopped session.
     *  Upper bound 24 h — beyond that it is a typo, not a timer. */
    public static final int SLEEP_MAX_MINUTES = 24 * 60;
    private long sleepDeadlineElapsedMs = 0L;
    private final Runnable sleepRunnable = new Runnable() {
        @Override public void run() {
            if (sleepDeadlineElapsedMs <= 0L) return; // cancelled
            long remaining = sleepDeadlineElapsedMs
                    - SystemClock.elapsedRealtime();
            if (remaining > 0L) {
                // Fired early (handler clock vs elapsed clock skew
                // after deep sleep): wait out the real remainder
                // instead of stopping early.
                mainHandler.postDelayed(this, remaining);
                return;
            }
            // Clear BEFORE stopping: exactly-once even if
            // stopPlayback() re-enters the cancel path.
            sleepDeadlineElapsedMs = 0L;
            postSleepTimerChanged();
            stopPlayback();
        }
    };

    private LibVLC libVLC;
    private MediaPlayer player;
    private Prefs prefs;
    private HistoryStore history;
    private AudioManager audioManager;
    private PowerManager.WakeLock wakeLock;
    private MediaSessionCompat mediaSession;
    private NotificationManager notificationManager;

    private String playUri;
    private String folderUri;
    private String smbUser = "";
    private String smbPass = "";
    private String smbDomain = "";
    private boolean forceSmb1 = true;
    private boolean smbRetryDone = false;
    private String historyKey;
    private String libVlcError;

    private ArrayList<String> queueUris = new ArrayList<>();
    private ArrayList<String> queueTitles = new ArrayList<>();
    private int currentIndex = 0;

    // Current track metadata (from the background parse; filename
    // until the parse lands).
    private String metaTitle;
    private String metaArtist;
    private String metaAlbum;
    private Bitmap metaArt;
    private int parseGen = 0;
    /** 4.1.4 atomic track switch: every playTrack() bumps this.
     *  Async results (parse, quality capture, length) carry the
     *  generation they belong to and are dropped if it has moved
     *  on, and the activity renders one immutable snapshot per
     *  generation — title/artist/badges/cover/times can never mix
     *  two tracks in one frame. metadataReady flips only when the
     *  parse for THIS generation has landed (art or no art), which
     *  is the activity's cue to swap the whole card at once. */
    private int trackGen = 0;
    private boolean metadataReady = false;
    /** Duration reported for the current generation only; 0 until
     *  libVLC (LengthChanged) or the parse reports it. getLength()
     *  alone can still describe the outgoing track right after a
     *  switch, which is how the old total time leaked into the new
     *  track's card. */
    private long knownLengthMs = 0;

    // 4.1.3: REAL quality of the current track (badges in the UI).
    // Every field stays 0/null until a real source reports it —
    // libVLC's parsed/playing track (codec, sample rate, bitrate;
    // the only source that works over SMB), MediaExtractor /
    // MediaMetadataRetriever for local + content:// files (bit
    // depth lives only there). Cleared on every track change so a
    // badge can never describe the previous track.
    private String qualityFormat;
    private boolean qualityLossless = false;
    private int qualityBitDepth = 0;
    private int qualitySampleRate = 0;
    private int qualityBitrateBps = 0;
    private int qualityChannels = 0;
    /** 4.1.3: resume point handed to libVLC as :start-time before
     *  play, so the track starts AT the resume point instead of
     *  audibly starting at 0 and then seeking (the start blip).
     *  Kept until the first Playing event, which only seeks if a
     *  demuxer ignored start-time and playback is far behind it. */
    private long pendingResumeMs = 0;
    /** Last notification content signature — identical rebuilds
     *  (Playing after playInternal, etc.) are skipped. */
    private String lastNotifSignature;

    private boolean userPaused = false;
    private boolean seekedToResume = false;
    private boolean resumeOnFocusGain = false;
    private boolean isForeground = false;
    private boolean stopped = false;

    private PlaybackListener listener;
    private AudioFocusRequest focusRequest;
    private AudioManager.OnAudioFocusChangeListener focusListener;

    /** Build the "play this queue" intent — BrowserActivity uses this
     *  (and AudioPlayerActivity's onNewIntent forwards through it). */
    public static Intent newQueueIntent(Context ctx, String uri, String title,
            ArrayList<String> uris, ArrayList<String> titles, String folderUri,
            String user, String pass, boolean forceV1, String domain) {
        Intent i = new Intent(ctx, AudioPlaybackService.class);
        i.setAction(ACTION_PLAY_QUEUE);
        i.putExtra(AudioPlayerActivity.EXTRA_URI, uri);
        i.putExtra(AudioPlayerActivity.EXTRA_TITLE, title);
        i.putStringArrayListExtra(AudioPlayerActivity.EXTRA_QUEUE_URIS, uris);
        i.putStringArrayListExtra(AudioPlayerActivity.EXTRA_QUEUE_TITLES, titles);
        i.putExtra(AudioPlayerActivity.EXTRA_FOLDER_URI, folderUri);
        i.putExtra(AudioPlayerActivity.EXTRA_SMB_USER, user);
        i.putExtra(AudioPlayerActivity.EXTRA_SMB_PASS, pass);
        i.putExtra(AudioPlayerActivity.EXTRA_SMB_FORCE_V1, forceV1);
        i.putExtra(AudioPlayerActivity.EXTRA_SMB_DOMAIN, domain);
        return i;
    }

    /** Start the service for a new queue (foreground — safe to call
     *  from a foreground activity, which is the only caller). */
    public static void startQueue(Context ctx, Intent queueIntent) {
        ContextCompat.startForegroundService(ctx, queueIntent);
    }

    public static Intent actionIntent(Context ctx, String action) {
        Intent i = new Intent(ctx, AudioPlaybackService.class);
        i.setAction(action);
        return i;
    }

    @Override public void onCreate() {
        super.onCreate();
        prefs = new Prefs(this);
        history = new HistoryStore(this);
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        notificationManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_TAG);
        createNotificationChannel();
        initMediaSession();
        registerReceiver(noisyReceiver,
                new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        focusListener = new AudioManager.OnAudioFocusChangeListener() {
            @Override public void onAudioFocusChange(int focusChange) {
                switch (focusChange) {
                    case AudioManager.AUDIOFOCUS_LOSS:
                        // Permanent loss (a call, another player):
                        // pause and do NOT auto-resume.
                        resumeOnFocusGain = false;
                        if (isPlaying()) pauseInternal();
                        break;
                    case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                        // Short interruption: pause, resume when
                        // focus comes back (only if we were playing).
                        if (isPlaying()) {
                            resumeOnFocusGain = true;
                            pauseInternal();
                        }
                        break;
                    case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                        if (player != null) {
                            try { player.setVolume(30); } catch (Exception ignored) {}
                        }
                        break;
                    case AudioManager.AUDIOFOCUS_GAIN:
                        if (player != null) {
                            try { player.setVolume(100); } catch (Exception ignored) {}
                        }
                        if (resumeOnFocusGain && !userPaused) {
                            resumeOnFocusGain = false;
                            playInternal();
                        }
                        break;
                }
            }
        };
        // v2.5.5: 30 s history auto-save, ported from TV 2.5.3 —
        // see autoSaveRunnable. Only saves while playing.
        mainHandler.postDelayed(autoSaveRunnable, AUTO_SAVE_INTERVAL_MS);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || intent.getAction() == null) return START_NOT_STICKY;
        String action = intent.getAction();
        if (ACTION_PLAY_QUEUE.equals(action)) {
            stopped = false;
            lastNotifSignature = null;
            applyQueueIntent(intent);
        } else if (stopped || queueUris == null || queueUris.isEmpty()) {
            // A stale notification/session action after an explicit
            // stop must never resurrect playback or the service.
            stopSelf();
        } else if (ACTION_TOGGLE.equals(action)) {
            togglePlayPause();
        } else if (ACTION_NEXT.equals(action)) {
            playNext();
        } else if (ACTION_PREV.equals(action)) {
            playPrev();
        } else if (ACTION_STOP.equals(action)) {
            stopPlayback();
        }
        // Killed under memory pressure: do NOT resurrect with no
        // state — the user restarts playback by tapping a track.
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    /** Swiped from recents: while PLAYING, keep playing (foreground
     *  service, like VLC — closing the UI never kills the music).
     *  While PAUSED, the swipe is the user dismissing us: stop
     *  cleanly instead of leaving a paused service + notification
     *  behind forever. */
    @Override public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        if (!isPlaying()) stopPlayback();
    }

    @Override public void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacks(autoSaveRunnable);
        cancelSleepTimerInternal(false);
        try { unregisterReceiver(noisyReceiver); } catch (Exception ignored) {}
        savePosition();
        releasePlayer();
        releaseWakeLock();
        abandonFocus();
        if (mediaSession != null) {
            try { mediaSession.setActive(false); } catch (Exception ignored) {}
            try { mediaSession.release(); } catch (Exception ignored) {}
            mediaSession = null;
        }
        stopForeground(true);
        isForeground = false;
    }

    // ------------------------------------------------------------ queue

    private void applyQueueIntent(Intent intent) {
        String uri = intent.getStringExtra(AudioPlayerActivity.EXTRA_URI);
        String title = intent.getStringExtra(AudioPlayerActivity.EXTRA_TITLE);
        folderUri = intent.getStringExtra(AudioPlayerActivity.EXTRA_FOLDER_URI);
        smbUser = intent.getStringExtra(AudioPlayerActivity.EXTRA_SMB_USER);
        smbPass = intent.getStringExtra(AudioPlayerActivity.EXTRA_SMB_PASS);
        smbDomain = intent.getStringExtra(AudioPlayerActivity.EXTRA_SMB_DOMAIN);
        if (smbUser == null) smbUser = "";
        if (smbPass == null) smbPass = "";
        if (smbDomain == null) smbDomain = "";
        if (folderUri == null) folderUri = "";
        if (intent.hasExtra(AudioPlayerActivity.EXTRA_SMB_FORCE_V1)) {
            forceSmb1 = intent.getBooleanExtra(AudioPlayerActivity.EXTRA_SMB_FORCE_V1, true);
        } else {
            forceSmb1 = prefs.preferSmb1();
        }
        ArrayList<String> uris = intent.getStringArrayListExtra(AudioPlayerActivity.EXTRA_QUEUE_URIS);
        ArrayList<String> titles = intent.getStringArrayListExtra(AudioPlayerActivity.EXTRA_QUEUE_TITLES);
        if (uris == null || uris.isEmpty()) {
            uris = new ArrayList<>();
            if (uri != null) uris.add(uri);
            titles = new ArrayList<>();
            if (title != null) titles.add(title);
        }
        queueUris = uris;
        queueTitles = titles == null ? new ArrayList<String>() : titles;
        int index = 0;
        if (uri != null) {
            for (int i = 0; i < queueUris.size(); i++) {
                if (SmbClient.stripCredentials(queueUris.get(i))
                        .equals(SmbClient.stripCredentials(uri))) {
                    index = i;
                    break;
                }
            }
        }
        // 4.1.3 start cleanliness: re-tapping the track that is
        // already loaded (browser tap, second intent) must not tear
        // the decoder down and restart it. Playing: adopt the new
        // queue/index and keep playing untouched. Paused with media
        // loaded: a plain resume. Only a genuinely new track (or a
        // stopped service) goes through playTrack().
        if (!stopped && player != null && uri != null && playUri != null
                && SmbClient.stripCredentials(playUri)
                        .equals(SmbClient.stripCredentials(uri))
                && (isPlaying() || getLength() > 0)) {
            currentIndex = index;
            postTrackChanged();
            updateSessionMetadata();
            if (isPlaying()) {
                updateNotification();
            } else {
                userPaused = false;
                playInternal();
            }
            return;
        }
        ensureEngine();
        if (libVLC == null) {
            postError(getString(R.string.audio_engine_failed,
                    libVlcError == null
                            ? getString(R.string.audio_engine_unknown) : libVlcError));
            return;
        }
        playTrack(index);
    }

    /** Play the queue track at index: new media on the same engine. */
    public void playTrack(int index) {
        if (queueUris == null || index < 0 || index >= queueUris.size()) return;
        // Save the OUTGOING track's place before switching (only a
        // real position — never overwrite a good resume with the
        // ~0 a just-started track reports).
        if (player != null && historyKey != null && getTime() > 1000) savePosition();
        stopped = false;
        trackGen++;
        metadataReady = false;
        knownLengthMs = 0;
        currentIndex = index;
        playUri = queueUris.get(index);
        historyKey = SmbClient.stripCredentials(playUri);
        smbRetryDone = false;
        seekedToResume = false;
        userPaused = false;
        resumeOnFocusGain = false;
        metaTitle = (queueTitles != null && index < queueTitles.size())
                ? queueTitles.get(index) : playUri;
        metaArtist = null;
        metaAlbum = null;
        metaArt = null;
        qualityFormat = null;
        qualityLossless = false;
        qualityBitDepth = 0;
        qualitySampleRate = 0;
        qualityBitrateBps = 0;
        qualityChannels = 0;
        lastNotifSignature = null;
        postTrackChanged();
        if (player == null || libVLC == null) return;
        // 4.1.3: no explicit player.stop() before setMedia — libVLC
        // replaces the input itself; the extra stop only added a
        // Stopped event + decoder teardown gap between tracks.
        // Resume is a media option BEFORE play (:start-time, the
        // same option VLC's PlaybackController uses), so the first
        // audible sample is already at the resume point — no
        // start-at-0-then-seek blip. History semantics unchanged:
        // resumePosition() still decides (finished = -1 = from 0).
        pendingResumeMs = history.resumePosition(historyKey);
        Media media = new Media(libVLC, toUri(playUri));
        if (pendingResumeMs > 0) {
            try {
                media.addOption(String.format(Locale.US,
                        ":start-time=%.3f", pendingResumeMs / 1000.0));
            } catch (Exception ignored) {}
        }
        player.setMedia(media);
        media.release();
        requestFocus();
        player.play();
        acquireWakeLock();
        goForeground();
        parseMetadataAsync(playUri);
        // Lock screen / media notification: new track, position 0,
        // buffering until the Playing event lands. Duration is
        // republished when libVLC reports the length (and with every
        // later state change), so the system seek bar appears.
        if (mediaSession != null) mediaSession.setActive(true);
        updateSessionMetadata();
        updateSessionState(PlaybackStateCompat.STATE_BUFFERING,
                Math.max(0L, pendingResumeMs));
        updateNotification();
    }

    public boolean playPrev() {
        if (stopped || currentIndex <= 0) return false;
        playTrack(currentIndex - 1);
        return true;
    }

    public boolean playNext() {
        if (stopped || queueUris == null || currentIndex + 1 >= queueUris.size()) return false;
        playTrack(currentIndex + 1);
        return true;
    }

    public void togglePlayPause() {
        if (stopped) {
            // Play pressed in the UI after an explicit stop:
            // restart the current track cleanly (the service may
            // still be bound by the open activity).
            if (queueUris != null && !queueUris.isEmpty()) {
                ensureEngine();
                if (player != null) playTrack(currentIndex);
            }
            return;
        }
        if (player == null) return;
        try {
            if (player.isPlaying()) {
                userPaused = true;
                pauseInternal();
            } else {
                userPaused = false;
                playInternal();
            }
        } catch (Exception ignored) {}
    }

    private void playInternal() {
        if (player == null || stopped) return;
        if (isPlaying()) { // redundant play = redundant restart risk
            if (!isForeground) { goForeground(); updateNotification(); }
            return;
        }
        requestFocus();
        try { player.play(); } catch (Exception ignored) {}
        acquireWakeLock();
        goForeground();
        postPlayState();
        updateNotification();
        updateSessionState();
    }

    private void pauseInternal() {
        if (player == null || stopped) return;
        if (isPlaying()) {
            try { player.pause(); } catch (Exception ignored) {}
        }
        savePosition();
        releaseWakeLock();
        postPlayState();
        updateNotification();
        updateSessionState();
    }

    /** The full stop: playback ends, everything is released, the
     *  service goes away. Notification Stop, queue end, or a fatal
     *  error — all come through here, so nothing is ever left behind. */
    public void stopPlayback() {
        // Any stop (manual, queue end, error, sleep expiry itself)
        // cancels the sleep timer: it must never outlive the
        // session it was set for.
        cancelSleepTimerInternal(true);
        if (stopped) { stopSelf(); return; }
        stopped = true;
        userPaused = false;
        resumeOnFocusGain = false;
        pendingResumeMs = 0;
        parseGen++; // in-flight metadata must not resurrect anything
        trackGen++;
        metadataReady = false;
        knownLengthMs = 0;
        savePosition();
        if (player != null) {
            try { player.stop(); } catch (Exception ignored) {}
        }
        releaseWakeLock();
        abandonFocus();
        if (mediaSession != null) {
            // Publish STOPPED before deactivating so lock-screen /
            // system media controls clear instead of freezing on
            // the last playing state.
            try {
                mediaSession.setPlaybackState(new PlaybackStateCompat.Builder()
                        .setActions(PlaybackStateCompat.ACTION_PLAY)
                        .setState(PlaybackStateCompat.STATE_STOPPED, 0, 0f)
                        .build());
            } catch (Exception ignored) {}
            try { mediaSession.setActive(false); } catch (Exception ignored) {}
        }
        stopForeground(true);
        isForeground = false;
        lastNotifSignature = null;
        // Belt and braces: the notification is gone even if the
        // foreground detach raced a metadata update.
        try { notificationManager.cancel(NOTIF_ID); } catch (Exception ignored) {}
        postPlayState();
        postStopped();
        // START_NOT_STICKY + stopped flag: nothing restarts us.
        // If the activity is still bound, the service object lives
        // until it unbinds (it finishes on onStopped), but playback,
        // wake lock, focus, foreground and notification are all
        // already released here.
        stopSelf();
    }

    public void seekTo(long ms) {
        if (player == null || stopped) return;
        if (ms < 0) ms = 0;
        // A seek to (almost) where we already are is a needless
        // decoder flush — skip it (start/resume cleanliness).
        if (Math.abs(ms - getTime()) < 500) return;
        pendingResumeMs = 0;
        try { player.setTime(ms); } catch (Exception ignored) {}
        // Publish the seek TARGET: player.getTime() still reports the
        // old position until the seek lands, and the lock-screen bar
        // would snap back.
        updateSessionState(-1, ms);
    }

    // ------------------------------------------------------------ sleep timer (4.5.0)

    /** Arm (or replace) the sleep timer: stop playback in
     *  {@code minutes} whole minutes, 1..{@link #SLEEP_MAX_MINUTES}.
     *  Counts in real time whether playing or paused (it is a
     *  wall-clock promise, not a played-time budget); a track
     *  change does not reset it. Returns false — changing nothing —
     *  for an out-of-range value or when no session is active. */
    public boolean setSleepTimerMinutes(int minutes) {
        if (minutes < 1 || minutes > SLEEP_MAX_MINUTES) return false;
        if (stopped || queueUris == null || queueUris.isEmpty()) return false;
        long delayMs = minutes * 60_000L;
        mainHandler.removeCallbacks(sleepRunnable);
        sleepDeadlineElapsedMs = SystemClock.elapsedRealtime() + delayMs;
        mainHandler.postDelayed(sleepRunnable, delayMs);
        postSleepTimerChanged();
        return true;
    }

    /** Cancel the sleep timer, if one is armed. Playback itself
     *  is untouched. */
    public void cancelSleepTimer() {
        cancelSleepTimerInternal(true);
    }

    private void cancelSleepTimerInternal(boolean notify) {
        boolean wasArmed = sleepDeadlineElapsedMs > 0L;
        sleepDeadlineElapsedMs = 0L;
        mainHandler.removeCallbacks(sleepRunnable);
        if (notify && wasArmed) postSleepTimerChanged();
    }

    public boolean isSleepTimerActive() {
        return sleepDeadlineElapsedMs > 0L;
    }

    /** Milliseconds until the sleep stop, 0 when no timer is
     *  armed (or it has just expired). */
    public long getSleepRemainingMs() {
        if (sleepDeadlineElapsedMs <= 0L) return 0L;
        long remaining = sleepDeadlineElapsedMs
                - SystemClock.elapsedRealtime();
        return remaining > 0L ? remaining : 0L;
    }

    private void postSleepTimerChanged() {
        mainHandler.post(new Runnable() {
            @Override public void run() {
                if (listener != null) listener.onSleepTimerChanged();
            }
        });
    }

    // ------------------------------------------------------------ engine

    private void ensureEngine() {
        if (libVLC != null && player != null) return;
        libVLC = createLibVLC(forceSmb1);
        if (libVLC == null) return;
        player = new MediaPlayer(libVLC);
        player.setEventListener(eventListener);
    }

    /** Minimal LibVLC option set — the v2.2 audio player's known-good
     *  set (PlayerActivity's minimal set, no video/subtitle options:
     *  this player has no video surface and no subtitles). Audio
     *  output follows the same Settings choice as video. */
    private ArrayList<String> buildOptions(boolean forceV1) {
        ArrayList<String> options = new ArrayList<>();
        options.add("--avcodec-hw=any");
        if ("opensles".equals(prefs.audioOut())) {
            options.add("--aout=opensles");
        } else {
            options.add("--aout=audiotrack");
        }
        options.add("--network-caching=5000");
        options.add("--file-caching=3000");
        options.add("--no-video-title-show");
        if (!smbUser.isEmpty()) {
            options.add("--smb-user=" + smbUser);
            options.add("--smb-pwd=" + smbPass);
        }
        if (forceV1) options.add("--smb-force-v1");
        if (smbDomain != null && !smbDomain.isEmpty()) {
            options.add("--smb-domain=" + smbDomain);
        }
        return options;
    }

    private LibVLC createLibVLC(boolean forceV1) {
        libVlcError = null;
        try {
            return new LibVLC(this, buildOptions(forceV1));
        } catch (Exception e) {
            libVlcError = e.getMessage();
            return null;
        }
    }

    /** Rebuild the engine with the other SMB mode (EncounteredError
     *  retry) and restart the current track from its saved position. */
    private void restartCurrentTrack() {
        if (player != null && getTime() > 1000) savePosition();
        if (player != null) {
            try { player.setEventListener(null); } catch (Exception ignored) {}
            try { player.stop(); } catch (Exception ignored) {}
            try { player.release(); } catch (Exception ignored) {}
            player = null;
        }
        if (libVLC != null) {
            try { libVLC.release(); } catch (Exception ignored) {}
            libVLC = null;
        }
        libVLC = createLibVLC(forceSmb1);
        if (libVLC == null) {
            postError(getString(R.string.audio_engine_failed,
                    libVlcError == null
                            ? getString(R.string.audio_engine_unknown) : libVlcError));
            return;
        }
        player = new MediaPlayer(libVLC);
        player.setEventListener(eventListener);
        playTrack(currentIndex);
    }

    private void releasePlayer() {
        if (player != null) {
            try { player.setEventListener(null); } catch (Exception ignored) {}
            try { player.stop(); } catch (Exception ignored) {}
            try { player.release(); } catch (Exception ignored) {}
            player = null;
        }
        if (libVLC != null) {
            try { libVLC.release(); } catch (Exception ignored) {}
            libVLC = null;
        }
    }

    /** EndReached moves to the next queue track (VLC's audio player
     *  behaviour); the last track ends the session (service stops). */
    private final MediaPlayer.EventListener eventListener = new MediaPlayer.EventListener() {
        @Override public void onEvent(MediaPlayer.Event event) {
            // Late events after an explicit stop must not rebuild
            // the notification / session (resurrection).
            if (stopped) return;
            switch (event.type) {
                case MediaPlayer.Event.Playing:
                    postPlayState();
                    updateNotification();
                    captureQualityFromPlayer();
                    if (!seekedToResume) {
                        seekedToResume = true;
                        // :start-time normally lands us AT the resume
                        // point before the first sample. Only if a
                        // demuxer ignored it (position far behind
                        // the target) do we seek — once.
                        long resume = pendingResumeMs;
                        pendingResumeMs = 0;
                        if (resume > 0 && player != null
                                && player.getTime() < resume - 2000) {
                            player.setTime(resume);
                            updateSessionState(
                                    PlaybackStateCompat.STATE_PLAYING, resume);
                            break;
                        }
                    }
                    updateSessionState();
                    break;
                case MediaPlayer.Event.LengthChanged:
                    // Duration known now — this is what lets the
                    // system draw the lock-screen seek bar. Record
                    // it against this generation (the activity's
                    // total time comes from here, never from a
                    // stale getLength()) and tell the UI the first
                    // time it lands so the total swaps in with the
                    // rest of the track state.
                    long len = getLength();
                    boolean firstLength = knownLengthMs <= 0 && len > 0;
                    if (len > 0) knownLengthMs = len;
                    updateSessionMetadata();
                    updateSessionState();
                    if (firstLength) postMetadataChanged();
                    break;
                case MediaPlayer.Event.Paused:
                    postPlayState();
                    updateNotification();
                    updateSessionState();
                    break;
                case MediaPlayer.Event.Stopped:
                    postPlayState();
                    break;
                case MediaPlayer.Event.EndReached:
                    savePosition();
                    if (!playNext()) {
                        postQueueEnded();
                        stopPlayback();
                    }
                    break;
                case MediaPlayer.Event.EncounteredError:
                    if (!smbRetryDone && playUri != null && playUri.startsWith("smb://")) {
                        smbRetryDone = true;
                        forceSmb1 = !forceSmb1;
                        seekedToResume = false;
                        restartCurrentTrack();
                    } else {
                        postError(getString(R.string.audio_playback_error));
                    }
                    break;
            }
        }
    };

    // ------------------------------------------------------------ metadata

    /** VLC's parsing approach (MediaParsingService: media.parse(),
     *  then the ArtworkURL meta; BitmapUtil.readCoverBitmap decodes
     *  that path with downsampling): parse on a background thread —
     *  NEVER on the UI thread, an SMB parse is network I/O — then
     *  apply title / artist / album / art to the activity, the
     *  notification and the session. A parse that finds nothing
     *  leaves the filename + placeholder in place — never blank. */
    private void parseMetadataAsync(final String uri) {
        final int gen = ++parseGen;
        final int genAtStart = trackGen;
        new Thread(new Runnable() {
            @Override public void run() {
                if (libVLC == null) return;
                String metaTitle = null, metaArtist = null, metaAlbum = null;
                Bitmap art = null;
                long parsedDurationMs = 0;
                final Quality quality = new Quality();
                Media media = null;
                try {
                    media = new Media(libVLC, toUri(uri));
                    int flags = uri != null && uri.startsWith("smb://")
                            ? (IMedia.Parse.ParseNetwork | IMedia.Parse.FetchNetwork)
                            : IMedia.Parse.FetchLocal;
                    media.parse(flags);
                    metaTitle = media.getMeta(IMedia.Meta.Title);
                    metaArtist = media.getMeta(IMedia.Meta.Artist);
                    metaAlbum = media.getMeta(IMedia.Meta.Album);
                    String artUrl = media.getMeta(IMedia.Meta.ArtworkURL);
                    art = decodeArt(artUrl);
                    try { parsedDurationMs = media.getDuration(); }
                    catch (Exception ignored) {}
                    // Quality from the parsed track — codec, sample
                    // rate, bitrate. This is the source that also
                    // works over SMB (libVLC already authenticated;
                    // no URI/credentials leave this process or get
                    // logged).
                    try {
                        qualityFromVlcTracks(
                                tracksOf(media), -1,
                                extensionOf(uri), quality);
                    } catch (Exception ignored) {}
                } catch (Exception ignored) {
                } finally {
                    if (media != null) {
                        try { media.release(); } catch (Exception ignored) {}
                    }
                }
                // Bit depth (and a second opinion on rate/bitrate)
                // for local + content:// files. SMB/network URIs
                // are skipped here — extractor/retriever cannot
                // authenticate, and credentials are never handed
                // to them. Runs on this parse thread, never the UI.
                probeLocalQuality(uri, quality);
                if (quality.format == null) {
                    normalizeFormat(null, null, extensionOf(uri), quality);
                }
                final String fTitle = metaTitle;
                final String fArtist = metaArtist;
                final String fAlbum = metaAlbum;
                final Bitmap fArt = art;
                final long fDurationMs = parsedDurationMs;
                mainHandler.post(new Runnable() {
                    @Override public void run() {
                        // A newer track started while this parse was
                        // running — its results belong to the old one.
                        if (gen != parseGen || genAtStart != trackGen) return;
                        if (fTitle != null && !fTitle.trim().isEmpty()) {
                            AudioPlaybackService.this.metaTitle = fTitle.trim();
                        }
                        AudioPlaybackService.this.metaArtist = fArtist;
                        AudioPlaybackService.this.metaAlbum = fAlbum;
                        AudioPlaybackService.this.metaArt = fArt;
                        mergeQuality(quality);
                        if (knownLengthMs <= 0 && fDurationMs > 0) {
                            knownLengthMs = fDurationMs;
                        }
                        // One flip, after every field above is set:
                        // the activity swaps the whole card on this.
                        metadataReady = true;
                        postMetadataChanged();
                        updateNotification();
                        updateSessionMetadata();
                    }
                });
            }
        }).start();
    }

    /** VLC's BitmapUtil.readCoverBitmap, same idea: decode the art
     *  path libVLC extracted, bounds first, downsampled so a huge
     *  embedded cover never blows up memory. Returns null for
     *  anything that is not a decodable local image file. */
    private Bitmap decodeArt(String artUrl) {
        if (artUrl == null || artUrl.isEmpty()) return null;
        try {
            String path = artUrl;
            if (path.startsWith("file://")) path = Uri.parse(path).getPath();
            if (path == null || path.startsWith("attachment://")) return null;
            File f = new File(path);
            if (!f.exists() || !f.isFile()) return null;
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int sample = 1;
            while (bounds.outWidth / sample > 1024 || bounds.outHeight / sample > 1024) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            return BitmapFactory.decodeFile(path, opts);
        } catch (Exception ignored) {
            return null;
        }
    }


    // ------------------------------------------------------------ quality badges (4.1.3)

    /** One probe's findings; 0/null = not reported by that source. */
    private static class Quality {
        String format;
        boolean lossless;
        int bitDepth;
        int sampleRate;
        int bitrateBps;
        int channels;
    }

    /** Fill still-missing quality fields; returns true if anything
     *  changed. Bit depth is dropped for lossy formats — a decoder
     *  reporting "16-bit" for an MP3 describes its output, not the
     *  file, and showing it would be a fake badge. */
    private boolean mergeQuality(Quality q) {
        if (q == null) return false;
        boolean changed = false;
        if (qualityFormat == null && q.format != null) {
            qualityFormat = q.format;
            qualityLossless = q.lossless;
            changed = true;
        }
        if (qualityBitDepth == 0 && q.bitDepth > 0) {
            qualityBitDepth = q.bitDepth; changed = true;
        }
        if (qualitySampleRate == 0 && q.sampleRate > 0) {
            qualitySampleRate = q.sampleRate; changed = true;
        }
        if (qualityBitrateBps == 0 && q.bitrateBps > 0) {
            qualityBitrateBps = q.bitrateBps; changed = true;
        }
        if (qualityChannels == 0 && q.channels > 0) {
            qualityChannels = q.channels; changed = true;
        }
        if (!qualityLossless && qualityBitDepth != 0) {
            qualityBitDepth = 0; changed = true;
        }
        // Exact PCM bitrate (rate x depth x channels) when the
        // container reported none — arithmetic on real values,
        // not an estimate. Compressed lossless (FLAC etc.) never
        // gets this: its bitrate is not derivable that way.
        if (qualityBitrateBps == 0 && qualityBitDepth > 0
                && qualitySampleRate > 0 && qualityChannels > 0
                && ("WAV".equals(qualityFormat) || "AIFF".equals(qualityFormat)
                        || "PCM".equals(qualityFormat))) {
            qualityBitrateBps = qualitySampleRate * qualityBitDepth * qualityChannels;
            changed = true;
        }
        return changed;
    }

    private static IMedia.Track[] tracksOf(IMedia media) {
        if (media == null) return null;
        int count;
        try { count = media.getTrackCount(); } catch (Exception e) { return null; }
        if (count <= 0) return null;
        IMedia.Track[] tracks = new IMedia.Track[count];
        for (int i = 0; i < count; i++) {
            try { tracks[i] = media.getTrack(i); } catch (Exception ignored) {}
        }
        return tracks;
    }

    private void qualityFromVlcTracks(IMedia.Track[] tracks, int preferredId,
                                      String ext, Quality q) {
        if (tracks == null) return;
        IMedia.Track pick = null;
        for (IMedia.Track t : tracks) {
            if (t == null || t.type != IMedia.Track.Type.Audio) continue;
            if (pick == null) pick = t;
            if (preferredId >= 0 && t.id == preferredId) { pick = t; break; }
        }
        if (pick == null) return;
        normalizeFormat(pick.codec, null, ext, q);
        if (pick instanceof IMedia.AudioTrack) {
            IMedia.AudioTrack a = (IMedia.AudioTrack) pick;
            if (a.rate >= 4000 && a.rate <= 768000) q.sampleRate = a.rate;
            if (a.channels > 0 && a.channels <= 32) q.channels = a.channels;
        }
        int br = pick.bitrate; // libVLC reports bits/second
        if (br >= 1000 && br <= 100_000_000) q.bitrateBps = br;
        else if (br >= 8 && br < 1000) q.bitrateBps = br * 1000; // kbps-reporting demuxer
    }

    /** The playing track itself as a fallback source (SMB parse
     *  sometimes returns no tracks; the decoder always knows its
     *  codec/rate). Fills only missing fields, once per track. */
    private void captureQualityFromPlayer() {
        if (player == null || stopped) return;
        if (qualityFormat != null && qualitySampleRate > 0 && qualityBitrateBps > 0) return;
        final int genAtCapture = trackGen;
        final Quality q = new Quality();
        try {
            IMedia playingMedia = player.getMedia();
            if (playingMedia == null) return;
            qualityFromVlcTracks(tracksOf(playingMedia), player.getAudioTrack(),
                    extensionOf(playUri), q);
        } catch (Exception ignored) { return; }
        if (q.format == null && q.sampleRate == 0 && q.bitrateBps == 0) return;
        mainHandler.post(new Runnable() {
            @Override public void run() {
                // Generation, not URI: the same file queued twice
                // is two track instances, and badges must land on
                // the instance they were measured from.
                if (stopped || genAtCapture != trackGen) return;
                // Before the parse lands, merge silently — the
                // badges then swap in WITH the title/art in one
                // frame instead of popping in ahead of them. After
                // it, this is a same-track refinement: publish.
                if (mergeQuality(q) && metadataReady) postMetadataChanged();
            }
        });
    }

    /** Local file / file:// / content:// only. Never called with
     *  an SMB or network URI (no credentials to leak, no auth the
     *  extractor could not do anyway). */
    private void probeLocalQuality(String uri, Quality q) {
        if (uri == null || uri.contains("://")
                && !uri.startsWith("file://") && !uri.startsWith("content://")) {
            return;
        }
        Uri u = toUri(uri);
        boolean content = "content".equals(u.getScheme());
        String path = content ? null : u.getPath();
        if (!content && (path == null || path.isEmpty())) return;

        MediaExtractor extractor = null;
        try {
            extractor = new MediaExtractor();
            if (content) extractor.setDataSource(this, u, null);
            else extractor.setDataSource(path);
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat f = extractor.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime == null || !mime.startsWith("audio/")) continue;
                normalizeFormat(null, mime, extensionOf(uri), q);
                if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    int rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    if (rate >= 4000 && rate <= 768000) q.sampleRate = rate;
                }
                if (f.containsKey(MediaFormat.KEY_BIT_RATE)) {
                    int br = f.getInteger(MediaFormat.KEY_BIT_RATE);
                    if (br >= 1000 && br <= 100_000_000) q.bitrateBps = br;
                }
                if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    int ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if (ch > 0 && ch <= 32) q.channels = ch;
                }
                // Bit depth: PCM encoding (API 24+) and the
                // bits-per-sample key some extractors set.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
                        && f.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                    q.bitDepth = bitDepthForPcmEncoding(
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING));
                }
                if (q.bitDepth == 0) {
                    try {
                        int bits = f.getInteger("bits-per-sample");
                        if (bits >= 4 && bits <= 32) q.bitDepth = bits;
                    } catch (Exception ignored) {}
                }
                break;
            }
        } catch (Exception ignored) {
        } finally {
            if (extractor != null) {
                try { extractor.release(); } catch (Exception ignored) {}
            }
        }

        MediaMetadataRetriever retriever = null;
        try {
            retriever = new MediaMetadataRetriever();
            if (content || uri.startsWith("file://")) retriever.setDataSource(this, u);
            else retriever.setDataSource(path);
            if (q.format == null) {
                normalizeFormat(null,
                        retriever.extractMetadata(
                                MediaMetadataRetriever.METADATA_KEY_MIMETYPE),
                        extensionOf(uri), q);
            }
            if (q.bitrateBps == 0) {
                Integer br = parseIntOrNull(retriever.extractMetadata(
                        MediaMetadataRetriever.METADATA_KEY_BITRATE));
                if (br != null && br >= 1000 && br <= 100_000_000) q.bitrateBps = br;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (q.bitDepth == 0) {
                    Integer bits = parseIntOrNull(retriever.extractMetadata(
                            MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE));
                    if (bits != null && bits >= 4 && bits <= 32) q.bitDepth = bits;
                }
                if (q.sampleRate == 0) {
                    Integer rate = parseIntOrNull(retriever.extractMetadata(
                            MediaMetadataRetriever.METADATA_KEY_SAMPLERATE));
                    if (rate != null && rate >= 4000 && rate <= 768000) {
                        q.sampleRate = rate;
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (retriever != null) {
                try { retriever.release(); } catch (Exception ignored) {}
            }
        }
        if (!q.lossless) q.bitDepth = 0;
    }

    private static int bitDepthForPcmEncoding(int encoding) {
        switch (encoding) {
            case AudioFormat.ENCODING_PCM_8BIT: return 8;
            case AudioFormat.ENCODING_PCM_16BIT: return 16;
            case AudioFormat.ENCODING_PCM_FLOAT: return 32;
            case 21: return 24; // ENCODING_PCM_24BIT_PACKED (API 31)
            case 22: return 32; // ENCODING_PCM_32BIT (API 31)
            default: return 0;
        }
    }

    private static Integer parseIntOrNull(String v) {
        if (v == null) return null;
        try { return Integer.parseInt(v.trim()); } catch (Exception e) { return null; }
    }

    private static String extensionOf(String uri) {
        if (uri == null) return null;
        String s = uri;
        int q = s.indexOf('?');
        if (q >= 0) s = s.substring(0, q);
        int slash = s.lastIndexOf('/');
        int dot = s.lastIndexOf('.');
        if (dot <= slash || dot == s.length() - 1) return null;
        String ext = s.substring(dot + 1).toLowerCase(Locale.US);
        return ext.length() <= 5 ? ext : null;
    }

    /** Map a codec description / mime / extension to a display
     *  format + lossless flag. Order matters (E-AC-3 before AC-3,
     *  WavPack before WAV, ALAC before AAC). Unknown stays null —
     *  the badge is omitted, never guessed. The extension alone
     *  only names unambiguous containers (never .m4a, which may
     *  hold AAC or ALAC). */
    private static void normalizeFormat(String codec, String mime, String ext, Quality q) {
        if (q.format != null) return;
        String c = codec == null ? "" : codec.toLowerCase(Locale.US);
        String m = mime == null ? "" : mime.toLowerCase(Locale.US);
        String e = ext == null ? "" : ext;
        String all = c + " " + m;
        if (all.contains("flac") || e.equals("flac")) setFormat(q, "FLAC", true);
        else if (all.contains("alac") || all.contains("apple lossless")) setFormat(q, "ALAC", true);
        else if (all.contains("wavpack") || e.equals("wv")) setFormat(q, "WavPack", true);
        else if (all.contains("monkey") || e.equals("ape")) setFormat(q, "APE", true);
        else if (all.contains("truehd") || all.contains("true hd")) setFormat(q, "TrueHD", true);
        else if (all.contains("dts-hd") && all.contains("master")) setFormat(q, "DTS-HD MA", true);
        else if (all.contains("dsd") || e.equals("dsf") || e.equals("dff")) setFormat(q, "DSD", true);
        else if (all.contains("aiff") || e.equals("aif") || e.equals("aiff")) setFormat(q, "AIFF", true);
        else if (all.contains("wav") || e.equals("wav")) setFormat(q, "WAV", true);
        else if (all.contains("pcm")) setFormat(q, "PCM", true);
        else if (all.contains("mpeg audio layer 3") || all.contains("mp3")
                || m.equals("audio/mpeg") || e.equals("mp3")) setFormat(q, "MP3", false);
        else if (all.contains("eac3") || all.contains("e-ac-3")
                || all.contains("eac-3")) setFormat(q, "E-AC-3", false);
        else if (all.contains("ac-3") || all.contains("ac3")
                || all.contains("a52")) setFormat(q, "AC-3", false);
        else if (all.contains("dts")) setFormat(q, "DTS", false);
        else if (all.contains("opus") || e.equals("opus")) setFormat(q, "Opus", false);
        else if (all.contains("vorbis")) setFormat(q, "Vorbis", false);
        else if (all.contains("aac") || all.contains("mp4a")
                || m.equals("audio/mp4") || m.equals("audio/aac")
                || e.equals("aac")) setFormat(q, "AAC", false);
        else if (all.contains("windows media audio") || all.contains("wma")
                || e.equals("wma")) {
            setFormat(q, "WMA", all.contains("lossless"));
        } else if (all.contains("amr") || e.equals("amr")) setFormat(q, "AMR", false);
        else if (e.equals("ogg") || e.equals("oga")) setFormat(q, "OGG", false);
    }

    private static void setFormat(Quality q, String format, boolean lossless) {
        q.format = format;
        q.lossless = lossless;
    }

    /** Badge labels for the UI, real values only, in display
     *  order: format (+ Lossless), bit depth, sample rate,
     *  bitrate. Empty while probing / when nothing is known. */
    public ArrayList<String> getQualityBadges() {
        ArrayList<String> badges = new ArrayList<>();
        if (qualityFormat != null) {
            badges.add(qualityLossless
                    ? qualityFormat + " \u00b7 " + getString(R.string.audio_quality_lossless)
                    : qualityFormat);
        }
        if (qualityLossless && qualityBitDepth > 0) {
            badges.add(getString(R.string.audio_quality_bit_depth, qualityBitDepth));
        }
        if (qualitySampleRate > 0) {
            badges.add(getString(R.string.audio_quality_sample_rate,
                    formatKhz(qualitySampleRate)));
        }
        if (qualityBitrateBps >= 1000) {
            badges.add(getString(R.string.audio_quality_bitrate,
                    Math.round(qualityBitrateBps / 1000f)));
        }
        return badges;
    }

    private static String formatKhz(int hz) {
        if (hz % 1000 == 0) return String.valueOf(hz / 1000);
        String s = String.format(Locale.US, "%.3f", hz / 1000.0);
        while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s;
    }

    // ------------------------------------------------------------ wake lock / focus

    private void acquireWakeLock() {
        try {
            if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire();
        } catch (Exception ignored) {}
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Exception ignored) {}
    }

    private void requestFocus() {
        if (audioManager == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (focusRequest == null) {
                    AudioAttributes attrs = new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build();
                    focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                            .setAudioAttributes(attrs)
                            .setOnAudioFocusChangeListener(focusListener)
                            .build();
                }
                audioManager.requestAudioFocus(focusRequest);
            } else {
                audioManager.requestAudioFocus(focusListener,
                        AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
            }
        } catch (Exception ignored) {}
    }

    private void abandonFocus() {
        if (audioManager == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focusRequest != null) {
                audioManager.abandonAudioFocusRequest(focusRequest);
            } else {
                audioManager.abandonAudioFocus(focusListener);
            }
        } catch (Exception ignored) {}
    }

    /** Headset unplug (or Bluetooth disconnect): pause, like VLC —
     *  the music must never suddenly blast from the phone speaker. */
    private final BroadcastReceiver noisyReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) {
                if (isPlaying()) {
                    userPaused = true;
                    pauseInternal();
                }
            }
        }
    };

    // ------------------------------------------------------------ foreground + notification

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                    getString(R.string.audio_notif_channel),
                    NotificationManager.IMPORTANCE_LOW);
            ch.setDescription(getString(R.string.audio_notif_channel_desc));
            ch.setShowBadge(false);
            notificationManager.createNotificationChannel(ch);
        }
    }

    private PendingIntent serviceAction(String action, int requestCode) {
        Intent i = actionIntent(this, action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getService(this, requestCode, i, flags);
    }

    private PendingIntent contentIntent() {
        Intent i = new Intent(this, AudioPlayerActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(this, REQ_CONTENT, i, flags);
    }

    /** Theme accent for the notification colour + 🎵 tile: deep
     *  coral in Dimm (the palette's focus/foreground role), the
     *  app blue otherwise. Resolved from the saved theme because a
     *  service context does not carry the activity's theme overlay. */
    private int accentColor() {
        return ContextCompat.getColor(this,
                prefs != null && prefs.isDimm()
                        ? R.color.dimm_deep_coral : R.color.nex_blue);
    }

    /** Artwork for system surfaces: the real cover when the track
     *  has one, otherwise the designed 🎵 tile — never the old
     *  notes placeholder. */
    private Bitmap artworkOrTile() {
        return metaArt != null ? metaArt
                : AudioEmojiIcon.tileBitmap(this, accentColor());
    }

    /** (Re)build the media notification from the current track +
     *  play state. Called on track change, play/pause and metadata
     *  arrival — never on a timer, so it cannot churn. */
    private void updateNotification() {
        if (stopped) return; // never resurrect after an explicit stop
        if (libVLC == null && player == null && queueUris.isEmpty()) return;
        String title = displayTitle();
        String artist = (metaArtist == null || metaArtist.trim().isEmpty())
                ? getString(R.string.audio_unknown_artist) : metaArtist.trim();
        boolean playing = isPlaying();
        // Skip identical rebuilds (playInternal + the Playing event
        // both land here for one transition). Paused keeps
        // setOngoing(false) + the deleteIntent below, so the
        // notification is swipe-dismissible where the platform
        // allows it, and the swipe stops playback cleanly.
        String signature = trackGen + "|" + currentIndex + "|" + playing + "|" + title
                + "|" + artist + "|" + System.identityHashCode(metaArt);
        if (signature.equals(lastNotifSignature) && isForeground) return;
        lastNotifSignature = signature;
        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL_ID)
                // 4.1.4: 🎵 itself as the small icon (rendered
                // emoji bitmap; 🎵-silhouette vector only where the
                // device has no colour emoji font). The old
                // double-note vector is gone from every surface.
                // setColor gives skins that tint the small icon /
                // its badge the theme accent instead of their
                // default (the yellow notes banner).
                .setSmallIcon(AudioEmojiIcon.smallIcon(this))
                .setColor(accentColor())
                .setContentTitle(title)
                .setContentText(artist)
                .setLargeIcon(artworkOrTile())
                .setContentIntent(contentIntent())
                // Swipe-dismiss (when paused / where the skin
                // allows it) is a full stop, same as the action.
                .setDeleteIntent(serviceAction(ACTION_STOP, REQ_STOP))
                .setOngoing(playing)
                .setShowWhen(false)
                .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .addAction(R.drawable.ic_skip_previous, getString(R.string.audio_previous_track),
                        serviceAction(ACTION_PREV, REQ_PREV))
                .addAction(playing ? R.drawable.ic_pause : R.drawable.ic_play,
                        getString(playing ? R.string.audio_pause : R.string.audio_play),
                        serviceAction(ACTION_TOGGLE, REQ_TOGGLE))
                .addAction(R.drawable.ic_skip_next, getString(R.string.audio_next_track),
                        serviceAction(ACTION_NEXT, REQ_NEXT))
                .addAction(R.drawable.ic_stop, getString(R.string.audio_stop),
                        serviceAction(ACTION_STOP, REQ_STOP))
                .setStyle(new MediaStyle()
                        .setMediaSession(mediaSession == null ? null : mediaSession.getSessionToken())
                        // 4.1.4 Stop visibility: all four actions
                        // are declared compact, in transport order.
                        // AOSP caps the compact row at three, so it
                        // shows prev/play/next there and Stop in the
                        // expanded view + QS custom action (below);
                        // skins with a four-slot compact row (the
                        // ones where Stop was expansion-only) now
                        // show Stop without expanding. Declaring a
                        // fourth index is ignored where unsupported
                        // — it never crowds out prev/play/next.
                        .setShowActionsInCompactView(0, 1, 2, 3));
        Notification n = b.build();
        if (isForeground) {
            notificationManager.notify(NOTIF_ID, n);
        } else {
            goForeground(n);
        }
    }

    /** Promote to a foreground service (VLC's forceForeground). The
     *  media-playback type is what lets the system keep the service
     *  alive with the screen off. */
    private void goForeground() { goForeground(null); }

    private void goForeground(Notification ready) {
        if (isForeground) return;
        Notification n = ready != null ? ready : buildLoadingNotification();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(this, NOTIF_ID, n,
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIF_ID, n);
            }
            isForeground = true;
        } catch (Exception ignored) {
            // Foreground promotion failed (rare — e.g. started from
            // the background on Android 12+): playback still runs in
            // this process, but the system may kill it; the activity
            // keeps working and reports the real state.
        }
    }

    private Notification buildLoadingNotification() {
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(AudioEmojiIcon.smallIcon(this))
                .setColor(accentColor())
                .setLargeIcon(artworkOrTile())
                .setContentTitle(getString(R.string.audio_now_playing))
                .setContentText(displayTitle())
                .setContentIntent(contentIntent())
                .setDeleteIntent(serviceAction(ACTION_STOP, REQ_STOP))
                .setShowWhen(false)
                .build();
    }

    // ------------------------------------------------------------ media session

    private void initMediaSession() {
        mediaSession = new MediaSessionCompat(this, "NexPlayer");
        mediaSession.setFlags(MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS
                | MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS);
        mediaSession.setCallback(new MediaSessionCompat.Callback() {
            @Override public void onPlay() { userPaused = false; playInternal(); }
            @Override public void onPause() { userPaused = true; pauseInternal(); }
            @Override public void onSkipToNext() { playNext(); }
            @Override public void onSkipToPrevious() { playPrev(); }
            @Override public void onSeekTo(long pos) { seekTo(pos); }
            @Override public void onStop() { stopPlayback(); }
            @Override public void onCustomAction(String action, android.os.Bundle extras) {
                if (CUSTOM_ACTION_STOP.equals(action)) stopPlayback();
            }
        });
        mediaSession.setPlaybackState(new PlaybackStateCompat.Builder()
                .setActions(PlaybackStateCompat.ACTION_PLAY
                        | PlaybackStateCompat.ACTION_PAUSE
                        | PlaybackStateCompat.ACTION_PLAY_PAUSE
                        | PlaybackStateCompat.ACTION_SKIP_TO_NEXT
                        | PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
                        | PlaybackStateCompat.ACTION_SEEK_TO
                        | PlaybackStateCompat.ACTION_STOP)
                .setState(PlaybackStateCompat.STATE_NONE, 0, 0f)
                .build());
        mediaSession.setActive(true);
    }

    private void updateSessionMetadata() {
        if (mediaSession == null) return;
        MediaMetadataCompat.Builder b = new MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, displayTitle())
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, displayTitle())
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST,
                        metaArtist == null ? "" : metaArtist)
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM,
                        metaAlbum == null ? "" : metaAlbum)
                // Duration is REQUIRED for the system media controls
                // to show a progress/seek bar; without it the lock
                // screen shows transport buttons only. -1/0 while
                // libVLC has not reported the length yet; republished
                // on LengthChanged and on every state change.
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, knownLengthMs);
        if (queueUris != null && !queueUris.isEmpty()) {
            b.putLong(MediaMetadataCompat.METADATA_KEY_TRACK_NUMBER, currentIndex + 1L);
            b.putLong(MediaMetadataCompat.METADATA_KEY_NUM_TRACKS, queueUris.size());
        }
        if (metaArt != null) {
            b.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, metaArt);
            b.putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, metaArt);
        } else {
            // No cover: the 🎵 tile as display icon, so lock-screen
            // / QS surfaces show 🎵 instead of falling back to a
            // generic notes glyph. ALBUM_ART stays unset — the tile
            // is an icon, not fake album art.
            Bitmap tile = AudioEmojiIcon.tileBitmap(this, accentColor());
            if (tile != null) {
                b.putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, tile);
            }
        }
        try { mediaSession.setMetadata(b.build()); } catch (Exception ignored) {}
    }

    private void updateSessionState() { updateSessionState(-1, -1L); }

    /**
     * Publish playback state for the lock screen / media
     * notification. Position + speed let the system extrapolate the
     * progress bar between updates (no timer needed); duration rides
     * along via updateSessionMetadata(). {@code forcedState} /
     * {@code forcedPos} override the live clock where it is known to
     * lag (track start, seek target, resume point); -1 = read live.
     */
    private void updateSessionState(int forcedState, long forcedPos) {
        if (mediaSession == null) return;
        updateSessionMetadata();
        boolean playing = isPlaying()
                || forcedState == PlaybackStateCompat.STATE_PLAYING
                || forcedState == PlaybackStateCompat.STATE_BUFFERING;
        int state = forcedState >= 0 ? forcedState
                : (isPlaying() ? PlaybackStateCompat.STATE_PLAYING
                        : (player != null ? PlaybackStateCompat.STATE_PAUSED
                                : PlaybackStateCompat.STATE_STOPPED));
        long pos = forcedPos >= 0 ? forcedPos : getTime();
        if (pos < 0) pos = 0;
        try {
            mediaSession.setPlaybackState(new PlaybackStateCompat.Builder()
                    .setActions(PlaybackStateCompat.ACTION_PLAY
                            | PlaybackStateCompat.ACTION_PAUSE
                            | PlaybackStateCompat.ACTION_PLAY_PAUSE
                            | PlaybackStateCompat.ACTION_SKIP_TO_NEXT
                            | PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
                            | PlaybackStateCompat.ACTION_SEEK_TO
                            | PlaybackStateCompat.ACTION_STOP)
                    // Stop on the QS / lock-screen card itself (see
                    // CUSTOM_ACTION_STOP). Same stopPlayback() as
                    // every other Stop: dismisses the notification
                    // and stops the service.
                    .addCustomAction(new PlaybackStateCompat.CustomAction.Builder(
                            CUSTOM_ACTION_STOP,
                            getString(R.string.audio_stop),
                            R.drawable.ic_stop).build())
                    .setState(state, pos, playing ? 1.0f : 0f)
                    .build());
        } catch (Exception ignored) {}
    }

    // ------------------------------------------------------------ state for the activity

    public void setListener(PlaybackListener l) { listener = l; }
    public void clearListener() { listener = null; }

    public boolean isPlaying() {
        try { return player != null && player.isPlaying(); } catch (Exception e) { return false; }
    }

    public long getTime() {
        try { return player == null ? 0 : player.getTime(); } catch (Exception e) { return 0; }
    }

    public long getLength() {
        try { return player == null ? 0 : player.getLength(); } catch (Exception e) { return 0; }
    }

    public int getCurrentIndex() { return currentIndex; }
    public ArrayList<String> getQueueUris() { return queueUris; }
    public ArrayList<String> getQueueTitles() { return queueTitles; }
    public String getDisplayTitle() { return displayTitle(); }
    public String getArtist() { return metaArtist; }
    public String getAlbum() { return metaAlbum; }
    public Bitmap getArt() { return metaArt; }
    public boolean isStopped() { return stopped; }
    public int getTrackGeneration() { return trackGen; }

    /** Position to DISPLAY for the current generation: the resume
     *  point until playback confirms it (the clock can still read
     *  ~0, or the outgoing track, in the first frames), then the
     *  live clock. */
    public long getDisplayPosition() {
        if (pendingResumeMs > 0) return pendingResumeMs;
        long t = getTime();
        return t < 0 ? 0 : t;
    }

    /** Duration of the CURRENT generation, 0 while unknown — never
     *  the outgoing track's length. */
    public long getKnownLength() { return knownLengthMs; }

    /**
     * 4.1.4: one immutable, internally-consistent view of the
     * current track for the activity to render in a single frame.
     * All service fields it reads are mutated only on the main
     * thread, and the activity reads snapshots on the main thread,
     * so a snapshot can never straddle two tracks. {@code ready}
     * means the parse for this generation has landed: title,
     * artist, album, art and badges are final for the track (a
     * later quality capture may still refine badges, same track).
     */
    public static class TrackSnapshot {
        public final int generation;
        public final boolean ready;
        public final String title;
        public final String artist;
        public final String album;
        public final Bitmap art;
        public final ArrayList<String> badges;
        public final int index;
        public final int queueSize;
        public final long positionMs;
        public final long durationMs;
        public final boolean playing;

        TrackSnapshot(int generation, boolean ready, String title, String artist,
                      String album, Bitmap art, ArrayList<String> badges,
                      int index, int queueSize, long positionMs,
                      long durationMs, boolean playing) {
            this.generation = generation;
            this.ready = ready;
            this.title = title;
            this.artist = artist;
            this.album = album;
            this.art = art;
            this.badges = badges;
            this.index = index;
            this.queueSize = queueSize;
            this.positionMs = positionMs;
            this.durationMs = durationMs;
            this.playing = playing;
        }
    }

    public TrackSnapshot getSnapshot() {
        return new TrackSnapshot(trackGen, metadataReady, displayTitle(),
                metaArtist, metaAlbum, metaArt, getQualityBadges(),
                currentIndex,
                queueUris == null ? 0 : queueUris.size(),
                getDisplayPosition(), knownLengthMs, isPlaying());
    }

    private String displayTitle() {
        if (metaTitle != null && !metaTitle.trim().isEmpty()) return metaTitle.trim();
        if (queueTitles != null && currentIndex < queueTitles.size()) return queueTitles.get(currentIndex);
        return playUri == null ? "" : playUri;
    }

    private void savePosition() {
        if (prefs != null && !prefs.historyEnabled()) return;
        if (player != null && historyKey != null) {
            try {
                history.savePosition(historyKey, player.getTime(), player.getLength());
            } catch (Exception ignored) {}
        }
    }

    private void postTrackChanged() {
        mainHandler.post(new Runnable() {
            @Override public void run() {
                if (listener != null) listener.onTrackChanged();
            }
        });
    }

    private void postPlayState() {
        final boolean playing = isPlaying();
        mainHandler.post(new Runnable() {
            @Override public void run() {
                if (listener != null) listener.onPlayStateChanged(playing);
            }
        });
    }

    private void postMetadataChanged() {
        mainHandler.post(new Runnable() {
            @Override public void run() {
                if (listener != null) listener.onMetadataChanged();
            }
        });
    }

    private void postError(final String msg) {
        mainHandler.post(new Runnable() {
            @Override public void run() {
                if (listener != null) listener.onError(msg);
            }
        });
    }

    private void postStopped() {
        mainHandler.post(new Runnable() {
            @Override public void run() {
                if (listener != null) listener.onStopped();
            }
        });
    }

    private void postQueueEnded() {
        mainHandler.post(new Runnable() {
            @Override public void run() {
                if (listener != null) listener.onQueueEnded();
            }
        });
    }

    private Uri toUri(String uri) {
        if (uri == null) return Uri.EMPTY;
        if (uri.contains("://")) return Uri.parse(uri);
        return Uri.fromFile(new File(uri));
    }
}
