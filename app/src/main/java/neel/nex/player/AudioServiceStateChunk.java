package neel.nex.player;

import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaExtractor;
import android.media.MediaMetadataRetriever;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.support.v4.media.session.MediaSessionCompat;

import androidx.core.content.ContextCompat;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;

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
/** Chunk of AudioPlaybackService — split for size only; behavior identical to the
 *  original single file. See AudioPlaybackService for the assembled class. */
abstract class AudioServiceStateChunk extends Service {
    protected abstract AudioPlaybackService selfAudioPlaybackService();
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void postSleepTimerChanged();
    protected abstract void savePosition();
    protected abstract void stopPlayback();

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
    protected static final String CUSTOM_ACTION_STOP = "neel.nex.player.action.STOP_CUSTOM";

    protected static final int NOTIF_ID = 1001;
    protected static final String CHANNEL_ID = "nexplayer_audio";
    protected static final String WAKE_TAG = "NexPlayer:audio";

    protected static final int REQ_CONTENT = 1;
    protected static final int REQ_TOGGLE = 2;
    protected static final int REQ_NEXT = 3;
    protected static final int REQ_PREV = 4;
    protected static final int REQ_STOP = 5;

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
        public AudioPlaybackService getService() { return selfAudioPlaybackService(); }
    }

    protected final IBinder binder = new LocalBinder();
    protected final Handler mainHandler = new Handler(Looper.getMainLooper());

    /** v2.5.5: 30 s history auto-save, ported from TV 2.5.3 —
     *  savePosition() used to run only on events (pause, stop,
     *  destroy, track end) — a crash mid-play lost everything
     *  since the last event. This re-posts itself every 30 s and
     *  saves only while actually playing (never while paused).
     *  Reuses savePosition(), so saving always happens
     *  (4.5.6) and the watched rule is unchanged. Removed in onDestroy. */
    protected static final long AUTO_SAVE_INTERVAL_MS = 30_000L;
    protected final Runnable autoSaveRunnable = new Runnable() {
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
    protected long sleepDeadlineElapsedMs = 0L;
    protected final Runnable sleepRunnable = new Runnable() {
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

    protected LibVLC libVLC;
    protected MediaPlayer player;
    protected Prefs prefs;
    protected HistoryStore history;
    protected AudioManager audioManager;
    protected PowerManager.WakeLock wakeLock;
    protected MediaSessionCompat mediaSession;
    protected NotificationManager notificationManager;

    protected String playUri;
    protected String folderUri;
    protected String smbUser = "";
    protected String smbPass = "";
    protected String smbDomain = "";
    protected boolean forceSmb1 = false;
    protected boolean smbRetryDone = false;
    protected String historyKey;
    protected String libVlcError;

    /** Live service instance, for forget-wipe. */
    protected static volatile AudioPlaybackService liveInstance;

    /** Forget-wipe: if the live queue/current track belongs to a
     *  forgotten host, clear queue + login and stop (notification
     *  included). Posted to the main thread. */
    static void purgeHostFromQueue(java.util.Set<String> normalizedHosts) {
        AudioPlaybackService s = liveInstance;
        if (s == null || normalizedHosts == null) return;
        boolean hit = DataWipe.keyMatchesHosts(s.playUri, normalizedHosts)
                || DataWipe.keyMatchesHosts(s.folderUri, normalizedHosts);
        if (!hit && s.queueUris != null) {
            for (String u : s.queueUris) {
                if (DataWipe.keyMatchesHosts(u, normalizedHosts)) { hit = true; break; }
            }
        }
        if (!hit) return;
        s.mainHandler.post(new Runnable() {
            @Override public void run() {
                s.queueUris = new ArrayList<>();
                s.queueTitles = new ArrayList<>();
                s.smbUser = "";
                s.smbPass = "";
                s.playUri = null;
                s.folderUri = null;
                s.stopPlayback();
            }
        });
    }

    protected ArrayList<String> queueUris = new ArrayList<>();
    protected ArrayList<String> queueTitles = new ArrayList<>();
    protected int currentIndex = 0;

    // Current track metadata (from the background parse; filename
    // until the parse lands).
    protected String metaTitle;
    protected String metaArtist;
    protected String metaAlbum;
    protected Bitmap metaArt;
    protected int parseGen = 0;
    /** 4.1.4 atomic track switch: every playTrack() bumps this.
     *  Async results (parse, quality capture, length) carry the
     *  generation they belong to and are dropped if it has moved
     *  on, and the activity renders one immutable snapshot per
     *  generation — title/artist/badges/cover/times can never mix
     *  two tracks in one frame. metadataReady flips only when the
     *  parse for THIS generation has landed (art or no art), which
     *  is the activity's cue to swap the whole card at once. */
    protected int trackGen = 0;
    protected boolean metadataReady = false;
    /** Duration reported for the current generation only; 0 until
     *  libVLC (LengthChanged) or the parse reports it. getLength()
     *  alone can still describe the outgoing track right after a
     *  switch, which is how the old total time leaked into the new
     *  track's card. */
    protected long knownLengthMs = 0;

    // 4.1.3: REAL quality of the current track (badges in the UI).
    // Every field stays 0/null until a real source reports it —
    // libVLC's parsed/playing track (codec, sample rate, bitrate;
    // the only source that works over SMB), MediaExtractor /
    // MediaMetadataRetriever for local + content:// files (bit
    // depth lives only there). Cleared on every track change so a
    // badge can never describe the previous track.
    protected String qualityFormat;
    protected boolean qualityLossless = false;
    protected int qualityBitDepth = 0;
    protected int qualitySampleRate = 0;
    protected int qualityBitrateBps = 0;
    protected int qualityChannels = 0;
    /** 4.1.3: resume point handed to libVLC as :start-time before
     *  play, so the track starts AT the resume point instead of
     *  audibly starting at 0 and then seeking (the start blip).
     *  Kept until the first Playing event, which only seeks if a
     *  demuxer ignored start-time and playback is far behind it. */
    protected long pendingResumeMs = 0;
    /** Last notification content signature — identical rebuilds
     *  (Playing after playInternal, etc.) are skipped. */
    protected String lastNotifSignature;

    protected boolean userPaused = false;
    protected boolean seekedToResume = false;
    protected boolean resumeOnFocusGain = false;
    protected boolean isForeground = false;
    protected boolean stopped = false;

    protected PlaybackListener listener;
    protected AudioFocusRequest focusRequest;
    protected AudioManager.OnAudioFocusChangeListener focusListener;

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
}
