package neel.nex.player;

import android.app.NotificationManager;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.os.IBinder;
import android.os.PowerManager;


import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.MediaPlayer;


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
public class AudioPlaybackService extends AudioNotifyChunk {
    @Override protected AudioPlaybackService selfAudioPlaybackService() { return this; }
    @Override public void onCreate() {
        super.onCreate();
        liveInstance = this;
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
        if (liveInstance == this) liveInstance = null;
        super.onDestroy();
        mainHandler.removeCallbacks(autoSaveRunnable);
        cancelSleepTimerInternal(false);
        try { unregisterReceiver(noisyReceiver); } catch (Exception ignored) {}
        savePosition();
        if (history != null) history.flush();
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
}
