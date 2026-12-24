package neel.nex.player;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioManager;
import android.net.Uri;
import android.support.v4.media.session.PlaybackStateCompat;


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
/** Chunk of AudioPlaybackService — split for size only; behavior identical to the
 *  original single file. See AudioPlaybackService for the assembled class. */
abstract class AudioEngineChunk extends AudioQueueChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void qualityFromVlcTracks(IMedia.Track[] tracks, int preferredId,
                                      String ext, Quality q);
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void captureQualityFromPlayer();
    protected abstract long getLength();
    protected abstract long getTime();
    protected abstract boolean mergeQuality(Quality q);
    protected abstract void postError(final String msg);
    protected abstract void postMetadataChanged();
    protected abstract void postPlayState();
    protected abstract void postQueueEnded();
    protected abstract void probeLocalQuality(String uri, Quality q);
    protected abstract void savePosition();
    protected abstract Uri toUri(String uri);
    protected abstract void updateNotification();
    protected abstract void updateSessionMetadata();
    protected abstract void updateSessionState();
    protected abstract void updateSessionState(int forcedState, long forcedPos);
    protected void ensureEngine() {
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
    protected ArrayList<String> buildOptions(boolean forceV1) {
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
        // Same verbose set as the video player: --file-logging is
        // the switch, --logfile only names the file, and
        // --verbose=-1 makes the higher-ranked Android logcat
        // logger refuse so the file logger is selected
        // (--log-verbose=3 sets the file log's verbosity).
        // Without this no vlc.log is ever written.
        if (prefs.verboseLogs()) {
            DebugLog.ensureSeed(this);
            options.add("--verbose=-1");
            options.add("--file-logging");
            options.add("--logmode=text");
            options.add("--log-verbose=3");
            options.add("--logfile=" + new File(getCacheDir(), "vlc.log").getAbsolutePath());
        }
        return options;
    }

    protected LibVLC createLibVLC(boolean forceV1) {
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
    protected void restartCurrentTrack() {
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

    protected void releasePlayer() {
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
    protected final MediaPlayer.EventListener eventListener = new MediaPlayer.EventListener() {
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
                    // Upward SMB1->SMB2/3 retry always; downward to SMB1
                    // only when Prefer SMB 1 is ON (no silent downgrade).
                    if (!smbRetryDone && playUri != null && playUri.startsWith("smb://")
                            && (forceSmb1 || (prefs != null && prefs.preferSmb1()))) {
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
    protected void parseMetadataAsync(final String uri) {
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
                    media = new Media(libVLC, toUri(SmbHostResolver.toVlc(uri)));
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
                                AudioQualityChunk.tracksOf(media), -1,
                                AudioQualityChunk.extensionOf(uri), quality);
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
                    AudioQualityChunk.normalizeFormat(null, null, AudioQualityChunk.extensionOf(uri), quality);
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
                            selfAudioPlaybackService().metaTitle = fTitle.trim();
                        }
                        selfAudioPlaybackService().metaArtist = fArtist;
                        selfAudioPlaybackService().metaAlbum = fAlbum;
                        selfAudioPlaybackService().metaArt = fArt;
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
    protected Bitmap decodeArt(String artUrl) {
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
    protected static class Quality {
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
}
