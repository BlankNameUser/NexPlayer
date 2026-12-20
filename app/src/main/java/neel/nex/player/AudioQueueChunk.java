package neel.nex.player;

import android.app.Notification;
import android.content.Intent;
import android.media.AudioManager;
import android.net.Uri;
import android.os.SystemClock;
import android.support.v4.media.session.PlaybackStateCompat;


import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;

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
/** Chunk of AudioPlaybackService — split for size only; behavior identical to the
 *  original single file. See AudioPlaybackService for the assembled class. */
abstract class AudioQueueChunk extends AudioServiceStateChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void abandonFocus();
    protected abstract void acquireWakeLock();
    protected abstract void ensureEngine();
    protected abstract long getLength();
    protected abstract long getTime();
    protected abstract void goForeground();
    protected abstract boolean isPlaying();
    protected abstract void parseMetadataAsync(final String uri);
    protected abstract void postError(final String msg);
    protected abstract void postPlayState();
    protected abstract void postStopped();
    protected abstract void postTrackChanged();
    protected abstract void releaseWakeLock();
    protected abstract void requestFocus();
    protected abstract void savePosition();
    protected abstract Uri toUri(String uri);
    protected abstract void updateNotification();
    protected abstract void updateSessionMetadata();
    protected abstract void updateSessionState();
    protected abstract void updateSessionState(int forcedState, long forcedPos);
    protected void applyQueueIntent(Intent intent) {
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
            forceSmb1 = intent.getBooleanExtra(AudioPlayerActivity.EXTRA_SMB_FORCE_V1, false);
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
        Media media = new Media(libVLC, toUri(SmbHostResolver.toVlc(playUri)));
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

    protected void playInternal() {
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

    protected void pauseInternal() {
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

    protected void cancelSleepTimerInternal(boolean notify) {
        boolean wasArmed = sleepDeadlineElapsedMs > 0L;
        sleepDeadlineElapsedMs = 0L;
        mainHandler.removeCallbacks(sleepRunnable);
        if (notify && wasArmed) postSleepTimerChanged();
    }


    /** Milliseconds until the sleep stop, 0 when no timer is
     *  armed (or it has just expired). */
    public long getSleepRemainingMs() {
        if (sleepDeadlineElapsedMs <= 0L) return 0L;
        long remaining = sleepDeadlineElapsedMs
                - SystemClock.elapsedRealtime();
        return remaining > 0L ? remaining : 0L;
    }

    protected void postSleepTimerChanged() {
        mainHandler.post(new Runnable() {
            @Override public void run() {
                if (listener != null) listener.onSleepTimerChanged();
            }
        });
    }

    // ------------------------------------------------------------ engine
}
