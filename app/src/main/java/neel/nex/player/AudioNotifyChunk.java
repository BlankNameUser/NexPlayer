package neel.nex.player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;
import androidx.media.app.NotificationCompat.MediaStyle;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.MediaPlayer;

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
/** Chunk of AudioPlaybackService — split for size only; behavior identical to the
 *  original single file. See AudioPlaybackService for the assembled class. */
abstract class AudioNotifyChunk extends AudioQualityChunk {
    protected void acquireWakeLock() {
        try {
            if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire();
        } catch (Exception ignored) {}
    }

    protected void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Exception ignored) {}
    }

    protected void requestFocus() {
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

    protected void abandonFocus() {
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
    protected final BroadcastReceiver noisyReceiver = new BroadcastReceiver() {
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

    protected void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                    getString(R.string.audio_notif_channel),
                    NotificationManager.IMPORTANCE_LOW);
            ch.setDescription(getString(R.string.audio_notif_channel_desc));
            ch.setShowBadge(false);
            notificationManager.createNotificationChannel(ch);
        }
    }

    protected PendingIntent serviceAction(String action, int requestCode) {
        Intent i = actionIntent(this, action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getService(this, requestCode, i, flags);
    }

    protected PendingIntent contentIntent() {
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
    protected int accentColor() {
        return ContextCompat.getColor(this,
                prefs != null && prefs.isDimm()
                        ? R.color.dimm_deep_coral : R.color.nex_blue);
    }

    /** Artwork for system surfaces: the real cover when the track
     *  has one, otherwise the designed 🎵 tile — never the old
     *  notes placeholder. */
    protected Bitmap artworkOrTile() {
        return metaArt != null ? metaArt
                : AudioEmojiIcon.tileBitmap(this, accentColor());
    }

    /** (Re)build the media notification from the current track +
     *  play state. Called on track change, play/pause and metadata
     *  arrival — never on a timer, so it cannot churn. */
    protected void updateNotification() {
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
    protected void goForeground() { goForeground(null); }

    protected void goForeground(Notification ready) {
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

    protected Notification buildLoadingNotification() {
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

    protected void initMediaSession() {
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

    protected void updateSessionMetadata() {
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

    protected void updateSessionState() { updateSessionState(-1, -1L); }

    /**
     * Publish playback state for the lock screen / media
     * notification. Position + speed let the system extrapolate the
     * progress bar between updates (no timer needed); duration rides
     * along via updateSessionMetadata(). {@code forcedState} /
     * {@code forcedPos} override the live clock where it is known to
     * lag (track start, seek target, resume point); -1 = read live.
     */
    protected void updateSessionState(int forcedState, long forcedPos) {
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

    protected String displayTitle() {
        if (metaTitle != null && !metaTitle.trim().isEmpty()) return metaTitle.trim();
        if (queueTitles != null && currentIndex < queueTitles.size()) return queueTitles.get(currentIndex);
        return playUri == null ? "" : playUri;
    }

    protected void savePosition() {
        // 4.5.6: saving always happens; toggle only hides the card.
        if (player != null && historyKey != null) {
            try {
                history.savePosition(historyKey, player.getTime(), player.getLength());
            } catch (Exception ignored) {}
        }
    }

    protected void postTrackChanged() {
        mainHandler.post(new Runnable() {
            @Override public void run() {
                if (listener != null) listener.onTrackChanged();
            }
        });
    }

    protected void postPlayState() {
        final boolean playing = isPlaying();
        mainHandler.post(new Runnable() {
            @Override public void run() {
                if (listener != null) listener.onPlayStateChanged(playing);
            }
        });
    }

    protected void postMetadataChanged() {
        mainHandler.post(new Runnable() {
            @Override public void run() {
                if (listener != null) listener.onMetadataChanged();
            }
        });
    }

    protected void postError(final String msg) {
        mainHandler.post(new Runnable() {
            @Override public void run() {
                if (listener != null) listener.onError(msg);
            }
        });
    }

    protected void postStopped() {
        mainHandler.post(new Runnable() {
            @Override public void run() {
                if (listener != null) listener.onStopped();
            }
        });
    }

    protected void postQueueEnded() {
        mainHandler.post(new Runnable() {
            @Override public void run() {
                if (listener != null) listener.onQueueEnded();
            }
        });
    }

    protected Uri toUri(String uri) {
        if (uri == null) return Uri.EMPTY;
        if (uri.contains("://")) return Uri.parse(uri);
        return Uri.fromFile(new File(uri));
    }
}
