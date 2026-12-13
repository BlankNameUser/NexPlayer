package neel.nex.player;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;


import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.interfaces.IMedia;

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
abstract class AudioQualityChunk extends AudioEngineChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void postMetadataChanged();
    protected abstract Uri toUri(String uri);
    protected boolean mergeQuality(Quality q) {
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

    protected static IMedia.Track[] tracksOf(IMedia media) {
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

    protected void qualityFromVlcTracks(IMedia.Track[] tracks, int preferredId,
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
    protected void captureQualityFromPlayer() {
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
    protected void probeLocalQuality(String uri, Quality q) {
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

    protected static int bitDepthForPcmEncoding(int encoding) {
        switch (encoding) {
            case AudioFormat.ENCODING_PCM_8BIT: return 8;
            case AudioFormat.ENCODING_PCM_16BIT: return 16;
            case AudioFormat.ENCODING_PCM_FLOAT: return 32;
            case 21: return 24; // ENCODING_PCM_24BIT_PACKED (API 31)
            case 22: return 32; // ENCODING_PCM_32BIT (API 31)
            default: return 0;
        }
    }

    protected static Integer parseIntOrNull(String v) {
        if (v == null) return null;
        try { return Integer.parseInt(v.trim()); } catch (Exception e) { return null; }
    }

    protected static String extensionOf(String uri) {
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
    protected static void normalizeFormat(String codec, String mime, String ext, Quality q) {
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

    protected static void setFormat(Quality q, String format, boolean lossless) {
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

    protected static String formatKhz(int hz) {
        if (hz % 1000 == 0) return String.valueOf(hz / 1000);
        String s = String.format(Locale.US, "%.3f", hz / 1000.0);
        while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s;
    }

    // ------------------------------------------------------------ wake lock / focus
}
