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
import android.media.AudioManager;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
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
            applyQueueIntent(intent);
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

    @Override public void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacks(autoSaveRunnable);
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
        ensureEngine();
        if (libVLC == null) {
            postError("Could not start VLC engine: "
                    + (libVlcError == null ? "unknown error" : libVlcError));
            return;
        }
        playTrack(index);
    }

    /** Play the queue track at index: new media on the same engine. */
    public void playTrack(int index) {
        if (queueUris == null || index < 0 || index >= queueUris.size()) return;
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
        postTrackChanged();
        if (player == null || libVLC == null) return;
        try { player.stop(); } catch (Exception ignored) {}
        Media media = new Media(libVLC, toUri(playUri));
        player.setMedia(media);
        media.release();
        requestFocus();
        player.play();
        acquireWakeLock();
        goForeground();
        parseMetadataAsync(playUri);
        updateNotification();
    }

    public boolean playPrev() {
        if (currentIndex <= 0) return false;
        playTrack(currentIndex - 1);
        return true;
    }

    public boolean playNext() {
        if (queueUris == null || currentIndex + 1 >= queueUris.size()) return false;
        playTrack(currentIndex + 1);
        return true;
    }

    public void togglePlayPause() {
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
        if (player == null) return;
        requestFocus();
        try { player.play(); } catch (Exception ignored) {}
        acquireWakeLock();
        goForeground();
        postPlayState();
        updateNotification();
        updateSessionState();
    }

    private void pauseInternal() {
        if (player == null) return;
        try { player.pause(); } catch (Exception ignored) {}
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
        stopped = true;
        userPaused = false;
        savePosition();
        if (player != null) {
            try { player.stop(); } catch (Exception ignored) {}
        }
        releaseWakeLock();
        abandonFocus();
        if (mediaSession != null) {
            try { mediaSession.setActive(false); } catch (Exception ignored) {}
        }
        stopForeground(true);
        isForeground = false;
        postPlayState();
        stopSelf();
    }

    public void seekTo(long ms) {
        if (player == null) return;
        try { player.setTime(ms); } catch (Exception ignored) {}
        updateSessionState();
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
            postError("Could not start VLC engine: "
                    + (libVlcError == null ? "unknown error" : libVlcError));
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
            switch (event.type) {
                case MediaPlayer.Event.Playing:
                    postPlayState();
                    updateNotification();
                    updateSessionState();
                    if (!seekedToResume) {
                        seekedToResume = true;
                        long resume = history.resumePosition(historyKey);
                        if (resume > 0 && player != null) player.setTime(resume);
                    }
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
        new Thread(new Runnable() {
            @Override public void run() {
                if (libVLC == null) return;
                String metaTitle = null, metaArtist = null, metaAlbum = null;
                Bitmap art = null;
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
                } catch (Exception ignored) {
                } finally {
                    if (media != null) {
                        try { media.release(); } catch (Exception ignored) {}
                    }
                }
                final String fTitle = metaTitle;
                final String fArtist = metaArtist;
                final String fAlbum = metaAlbum;
                final Bitmap fArt = art;
                mainHandler.post(new Runnable() {
                    @Override public void run() {
                        // A newer track started while this parse was
                        // running — its results belong to the old one.
                        if (gen != parseGen) return;
                        if (fTitle != null && !fTitle.trim().isEmpty()) {
                            AudioPlaybackService.this.metaTitle = fTitle.trim();
                        }
                        AudioPlaybackService.this.metaArtist = fArtist;
                        AudioPlaybackService.this.metaAlbum = fAlbum;
                        AudioPlaybackService.this.metaArt = fArt;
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

    /** (Re)build the media notification from the current track +
     *  play state. Called on track change, play/pause and metadata
     *  arrival — never on a timer, so it cannot churn. */
    private void updateNotification() {
        if (libVLC == null && player == null && queueUris.isEmpty()) return;
        String title = displayTitle();
        String artist = (metaArtist == null || metaArtist.trim().isEmpty())
                ? getString(R.string.audio_unknown_artist) : metaArtist.trim();
        boolean playing = isPlaying();
        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_audio)
                .setContentTitle(title)
                .setContentText(artist)
                .setLargeIcon(metaArt)
                .setContentIntent(contentIntent())
                .setDeleteIntent(serviceAction(ACTION_STOP, REQ_STOP))
                .setOngoing(playing)
                .setShowWhen(false)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .addAction(R.drawable.ic_skip_previous, "Previous",
                        serviceAction(ACTION_PREV, REQ_PREV))
                .addAction(playing ? R.drawable.ic_pause : R.drawable.ic_play,
                        playing ? "Pause" : "Play",
                        serviceAction(ACTION_TOGGLE, REQ_TOGGLE))
                .addAction(R.drawable.ic_skip_next, "Next",
                        serviceAction(ACTION_NEXT, REQ_NEXT))
                .addAction(R.drawable.ic_stop, "Stop",
                        serviceAction(ACTION_STOP, REQ_STOP))
                .setStyle(new MediaStyle()
                        .setMediaSession(mediaSession == null ? null : mediaSession.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2));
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
                .setSmallIcon(R.drawable.ic_audio)
                .setContentTitle(getString(R.string.audio_now_playing))
                .setContentText(displayTitle())
                .setContentIntent(contentIntent())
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
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST,
                        metaArtist == null ? "" : metaArtist)
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM,
                        metaAlbum == null ? "" : metaAlbum);
        if (metaArt != null) b.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, metaArt);
        try { mediaSession.setMetadata(b.build()); } catch (Exception ignored) {}
    }

    private void updateSessionState() {
        if (mediaSession == null) return;
        int state = isPlaying() ? PlaybackStateCompat.STATE_PLAYING
                : (player != null ? PlaybackStateCompat.STATE_PAUSED
                        : PlaybackStateCompat.STATE_STOPPED);
        long pos = getTime();
        try {
            mediaSession.setPlaybackState(new PlaybackStateCompat.Builder()
                    .setActions(PlaybackStateCompat.ACTION_PLAY
                            | PlaybackStateCompat.ACTION_PAUSE
                            | PlaybackStateCompat.ACTION_PLAY_PAUSE
                            | PlaybackStateCompat.ACTION_SKIP_TO_NEXT
                            | PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
                            | PlaybackStateCompat.ACTION_SEEK_TO
                            | PlaybackStateCompat.ACTION_STOP)
                    .setState(state, pos, isPlaying() ? 1.0f : 0f)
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
