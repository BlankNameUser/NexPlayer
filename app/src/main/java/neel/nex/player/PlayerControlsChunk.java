package neel.nex.player;

import android.os.SystemClock;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.widget.TextView;


import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.util.VLCVideoLayout;


/**
 * Video player powered by prebuilt libVLC (VLC 3.6.x).
 * Defaults from spec: Hardware Acceleration = Full, Audio Output =
 * AudioTrack since v7 (was OpenSL ES — see Prefs.audioOut).
 * Subtitles work exactly like VLC: embedded tracks + external .srt/.ass/.vtt
 * next to the video, passed in by BrowserActivity (EXTRA_SUBTITLES).
 *
 * v7 PLAYBACK-QUALITY FIXES (root causes, from the v6 test recording +
 * the libVLC 3.6.5 AAR, verified by decompiling it):
 *  1. REDUNDANT SUBTITLE SURFACE — v6 added its own full-screen
 *     translucent subtitle SurfaceView AND called
 *     getVLCVout().setSubtitlesView() on it. But MediaPlayer.attachViews
 *     takes a DisplayManager as its 2nd argument, not a subtitle view:
 *     VideoHelper (bytecode-verified) creates its OWN video AND subtitle
 *     SurfaceViews inside the VLCVideoLayout and calls
 *     IVLCVout.setVideoView + setSubtitlesView itself. Two full-screen
 *     translucent SurfaceViews forced SurfaceFlinger into GPU composition
 *     instead of the hardware overlay plane for the video -> dropped /
 *     stuck frames and a softer picture than stock VLC on the same file.
 *     FIX: the standalone subtitleView is DELETED (layout + code) and
 *     the setSubtitlesView call is gone; attachViews(..., true, false)
 *     lets VideoHelper own both surfaces inside VLCVideoLayout, exactly
 *     like stock VLC. (Bytecode check, VideoHelper.init: attachViews'
 *     3rd boolean (A) gates the subtitle-surface inflation; its 4th
 *     boolean (B) is NEGATED on the way into init, and init inflates a
 *     video SurfaceView when !B is true and a TextureView when !B is
 *     false — so B=false means SurfaceView (hardware overlay plane),
 *     B=true would mean TextureView (GPU composition). v6 already
 *     passed (true, false), i.e. SurfaceView + VideoHelper subtitle
 *     surface; the v6 bug was ONLY the extra standalone subtitleView
 *     and the setSubtitlesView call on top of it. A first v7 draft
 *     wrongly "fixed" this to (true, true) — TextureView — and was
 *     corrected back to (true, false) before delivery.) No other
 *     surface/view sits over the video.
 *  2. PLAY/PAUSE BACK TO BOTTOM CENTRE — small circle in the middle of
 *     the bottom icon row, like vlc_85. The centre placement was a
 *     workaround for the subtitle overlap; VideoHelper's own subtitle
 *     surface renders subtitles at the bottom of the video frame above
 *     the seek bar, as in VLC, so nothing collides any more.
 *  3. UI-THREAD BLOCK AT PLAYBACK START — v6's attachExternalSubtitles
 *     did a full SMB folder listing synchronously on the UI thread in
 *     onCreate before play() — seconds of network I/O blocking the main
 *     thread at the exact moment playback should start (the black 0:00
 *     screen in the v6 recording). FIX: BrowserActivity already lists
 *     the folder before opening the player, so it passes matching
 *     subtitle file URIs via EXTRA_SUBTITLES and the player attaches
 *     ONLY those as slaves before play. No extras -> no external
 *     subtitles (embedded tracks still work). PlayerActivity NEVER does
 *     a network folder listing any more.
 *  4. CACHING — was --network-caching=1500; router USB-disk SMB reads
 *     are bursty and 1500 ms underruns -> stalls/skips. Now
 *     --network-caching=5000 and --file-caching=3000. VlcSmb browsing
 *     is raised to 3000 ms too.
 *  5. AUDIO OUTPUT — was --aout=opensles (spec default), but stock VLC
 *     Android's default is AudioTrack and OpenSL ES is deprecated on
 *     modern Android; its clock jitter can make libVLC drop video
 *     frames to stay in sync. Prefs.audioOut() now defaults to
 *     "audiotrack" (fresh installs only; a saved choice is untouched),
 *     and Settings shows AudioTrack checked by default. OpenSL ES stays
 *     selectable. Deliberate deviation from spec point 7, recorded here.
 *  6. VIDEO STOPS ON INTERRUPT — onPause() pauses promptly and
 *     NOTHING auto-resumes it (4.1.2 Fix 4): backgroundPaused is set,
 *     the exact position is captured and the frozen frame is retained
 *     (PixelCopy overlay) so returning from Home/lock/recents shows
 *     the paused scene immediately, with a muted same-position
 *     preview redraw underneath. Playback restarts only when the
 *     user presses Play. (This supersedes the old autoPaused
 *     auto-resume.)
 *  7. TRACK-SWITCH WATCHDOG REMOVED — the v6 +150 ms seek nudge caused
 *     a visible frame skip. Only the transient-Paused auto-resume
 *     within the 300 ms switch window remains, and only when the user
 *     did not pause deliberately. No watchdog or seek runs during
 *     normal playback.
 *  8. KEPT: --avcodec-hw=any (Full acceleration), setVideoScale() only
 *     for aspect (never updateVideoSurfaces), 3 s auto-hide, tap to
 *     toggle, immersive fullscreen, no toasts.
 *  9. 4.1.3 START/RESUME JITTER — playback used to start the default
 *     track at 0:00, then switch tracks (unconditionally, even to
 *     the already-current track: decoder restart) and seek to the
 *     resume point on the first Playing event. Now :start-time and
 *     :audio-language/:sub-language media options preselect the
 *     resume point and preferred tracks before play; the post-start
 *     check switches only a track that is not already current
 *     (exact remembered name still wins), and a remembered audio
 *     pick starts muted until that check unmutes it, so no
 *     wrong-track blip is audible. See addTrackPreselectOptions
 *     for why exact-name preselection is not possible pre-play.
 *
 * v7 PLAYER UI — stock VLC faithfully (vlc_85.jpg), NexPlayer blue seek
 * bar instead of VLC orange: filename centred at top (2 lines); bottom
 * row [CC] [audio] [aspect + live Fit/Fill/16:9 label] ... centre small
 * play/pause circle ... [fullscreen-exit] [...] menu. "..." menu is a
 * dark scrollable popup with ONLY working entries (no dead Equalizer /
 * Play as audio / Pop-Up / Bookmarks / A-B repeat / chapter entries —
 * not feasible with the libVLC Java API, so they are omitted, not
 * faked). Audio & Subtitles is ONE panel with TWO COLUMNS, like VLC.
 * Double-tap seek shows "-10s (16:14)" / "+10s (16:34)" — target time
 * included. Video never moves, controls overlay with gradient scrims,
 * auto-hide after 3 s, tap to toggle, immersive fullscreen, no toasts.
 */
/** Chunk of PlayerActivity — split for size only; behavior identical to the
 *  original single file. See PlayerActivity for the assembled class. */
abstract class PlayerControlsChunk extends PlayerTrackMatchChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void showCenterChip(String text, int iconRes, long millis);
    protected void setPlayIcon(boolean playing) {
        if (btnPlayPause != null) {
            btnPlayPause.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        }
    }

    /** Toggle play/pause, remembering whether the USER paused — the
     *  track-switch auto-resume and the interrupt auto-resume must not
     *  undo a deliberate pause. */
    protected void togglePlayPause() {
        if (player == null || backgrounded) return;
        if (seekPreview) {
            // Manual Play during a preview (incl. the return redraw):
            // keep playing, volume restored, overlay gone.
            userPaused = false;
            backgroundPaused = false;
            returnPositionMs = -1;
            endSeekPreviewPlaying();
            return;
        }
        try {
            if (player.isPlaying()) {
                userPaused = true;
                backgroundPaused = false;
                returnPositionMs = -1;
                clearReturnFrame();
                player.pause();
                setPlayIcon(false);
            } else if (pendingErrorRetry) {
                // Errored while backgrounded: this Play press is the
                // retry trigger (startPlayback clears the state).
                userPaused = false;
                startPlayback(forceSmb1, false);
                setPlayIcon(true);
            } else {
                // THE manual resume after Home/lock: clear the
                // background pause first so the Playing-event guard
                // lets it through, drop the retained frame.
                userPaused = false;
                backgroundPaused = false;
                returnPositionMs = -1;
                clearReturnFrame();
                pausedSeekTarget = -1;
                // Volume must be back BEFORE play, not after: a
                // startup mute whose Playing event was consumed
                // elsewhere would otherwise leave this manual
                // resume silent until some later event. (When the
                // exact-track check has not run yet, the Playing
                // event from this play() restores it instead, so
                // no wrong-track blip slips out.)
                if (prefTracksApplied) {
                    restoreStartupVolume();
                    // Belt-and-braces (5.0.4): in-app volume is
                    // always 100 (no user volume control), so a
                    // manual resume re-asserts it — a paused-seek
                    // preview race must never leave resume silent.
                    try { player.setVolume(100); } catch (Exception ignored) {}
                    reassertAudioTrackIfDeselected();
                }
                player.play();
                setPlayIcon(true);
            }
        } catch (Exception e) { NexLog.survived("toggle play pause", e); }
    }

    /** 5.0.4: if a seek flush silently deselected the audio
     *  track, re-assert the remembered pick on manual resume.
     *  Only when deselected (-1) and a remembered non-off pick
     *  exists — never a same-track set (decoder restart), and
     *  a remembered VALUE_OFF stays off. */
    private void reassertAudioTrackIfDeselected() {
        try {
            if (player == null || player.getAudioTrack() != -1) return;
            String pref = rememberedAudioPref();
            if (pref == null || TrackPrefs.VALUE_OFF.equals(pref)
                    || FolderAudioPrefs.VALUE_OFF.equals(pref)) return;
            int id = PlayerTrackMatchChunk.findTrackByName(
                    player.getAudioTracks(), pref);
            if (id >= 0) setAudioTrackIfDifferent(id,
                    "re-assert remembered audio track");
        } catch (Exception ignored) {}
    }

    /** Seek by a relative amount (double-tap seek / D-pad seek), clamped
     *  to the video. The chip shows the step and the target time, like
     *  VLC: "-10s (16:14)" / "+3m (5:50)". Rapid repeats accumulate
     *  from the pending target and coalesce (see requestSeek). */
    protected void seekBy(long deltaMs) {
        if (player == null) return;
        boolean paused = !player.isPlaying() || seekPreview;
        long len = 0;
        try { len = player.getLength(); } catch (Exception ignored) {}
        long base;
        if (pendingSeekTarget >= 0) base = pendingSeekTarget;
        else if (paused && pausedSeekTarget >= 0) base = pausedSeekTarget;
        else {
            try { base = player.getTime(); } catch (Exception ignored) { base = 0; }
        }
        long t = base + deltaMs;
        if (t < 0) t = 0;
        if (len > 0 && t > len) t = len;
        requestSeek(t, paused);
        long abs = Math.abs(deltaMs);
        String step = abs >= 60000 ? (abs / 60000) + "m" : (abs / 1000) + "s";
        String label = (deltaMs > 0 ? "+" : "-") + step + " (" + PlayerReturnChunk.fmt(t) + ")";
        showCenterChip(label, deltaMs > 0 ? R.drawable.ic_forward : R.drawable.ic_rewind, 1200);
    }

    /** The one user-seek entry point (skip buttons, double-tap,
     *  D-pad, scrub bar, jump-to-time). Clamps the target, moves
     *  the bar/labels at once, and coalesces rapid repeats into a
     *  single libVLC seek — the first seek is immediate, repeats
     *  inside 180 ms collapse to the final target. A paused seek
     *  remembers its target and redraws the frame (preview), except
     *  in the last moment of the file, where it just seeks (see
     *  clampPausedTarget / refreshPausedFrame). Never throws. */
    protected void requestSeek(long targetMs, boolean paused) {
        if (player == null) return;
        if (backgrounded) {
            // No seek/preview in the background; remember the target
            // as the exact return position instead.
            long t = clampPausedTarget(targetMs);
            pausedSeekTarget = t;
            returnPositionMs = t;
            backgroundPaused = true;
            return;
        }
        // A seek makes any retained return frame stale. The paused
        // preview below redraws the new frame; still background-
        // paused (manual Play required) if we were.
        clearReturnFrame();
        handler.removeCallbacks(hideReturnFrameRunnable);
        long len = 0;
        try { len = player.getLength(); } catch (Exception ignored) {}
        long t = Math.max(0, targetMs);
        if (len > 0 && t > len) t = len;
        if (paused) {
            t = clampPausedTarget(t);
            pausedSeekTarget = t;
            if (backgroundPaused) returnPositionMs = t;
        }
        // Move the bar and the times now — libVLC's getTime lags a
        // seek, especially over SMB.
        if (len > 0 && seekBar != null) {
            seekBar.setMax((int) Math.min(len, Integer.MAX_VALUE));
            seekBar.setProgress((int) Math.min(t, Integer.MAX_VALUE));
            if (tvTimeCurrent != null) tvTimeCurrent.setText(PlayerReturnChunk.fmt(t));
            if (tvTimeTotal != null) tvTimeTotal.setText("-" + PlayerReturnChunk.fmt(Math.max(0, len - t)));
            lastShownSecond = t / 1000;
            lastShownLength = len;
        }
        long now = SystemClock.uptimeMillis();
        if (pendingSeekTarget >= 0 || now - lastSeekIssuedAt < 180) {
            pendingSeekTarget = t;
            pendingSeekPreview = paused;
            // Keep a running preview alive until the final seek.
            handler.removeCallbacks(endSeekPreview);
            handler.removeCallbacks(coalescedSeek);
            handler.postDelayed(coalescedSeek, 180);
            return;
        }
        issueSeek(t, paused);
    }

    protected void issueSeek(long targetMs, boolean pausedPreview) {
        if (player == null) return;
        if (backgrounded) {
            returnPositionMs = targetMs;
            pausedSeekTarget = targetMs;
            backgroundPaused = true;
            return;
        }
        lastSeekIssuedAt = SystemClock.uptimeMillis();
        safeSetTime(targetMs);
        if (pausedPreview) refreshPausedFrame(false);
    }

    /** Guarded libVLC seek: null/released player and native
     *  failures are swallowed (logged), never a crash. */
    protected void safeSetTime(long targetMs) {
        if (player == null) return;
        try {
            long len = player.getLength();
            long t = Math.max(0, targetMs);
            if (len > 0 && t > len) t = len;
            alarms.seeked(t); // 5.2: a seek never fires a module alarm
            player.setTime(t);
        } catch (Exception e) { NexLog.survived("seek", e); }
    }

    /** A paused seek may not land on the very end: seeking there
     *  (or preview-playing into it) fires EndReached and finishes
     *  the player / restarts repeat-one unasked. Park a quarter
     *  second before the end; pressing Play then ends naturally. */
    protected long clampPausedTarget(long targetMs) {
        if (player == null) return Math.max(0, targetMs);
        long len = 0;
        try { len = player.getLength(); } catch (Exception ignored) {}
        long t = Math.max(0, targetMs);
        if (len > 250 && t > len - 250) t = len - 250;
        return t;
    }

    /** 4.1: read the skip step from Settings and show it on the centre
     *  buttons ("10" inside the arrows) and in their descriptions. */
    protected void applySeekStep() {
        int sec = prefs == null ? 10 : prefs.seekStepSec();
        seekStepMs = sec * 1000L;
        TextView back = findViewById(R.id.tvRewindSec), fwd = findViewById(R.id.tvForwardSec);
        if (back != null) back.setText(String.valueOf(sec));
        if (fwd != null) fwd.setText(String.valueOf(sec));
        View b = findViewById(R.id.btnRewind10), f = findViewById(R.id.btnForward10);
        if (b != null) b.setContentDescription(getString(R.string.player_back_seconds, sec));
        if (f != null) f.setContentDescription(getString(R.string.player_forward_seconds, sec));
    }

    /** 4.1: after a seek while paused libVLC doesn't always draw the new
     *  frame. Play muted for 0.2 s, then pause again on the exact spot.
     *  Taps in a row keep extending the same preview. */
    protected void refreshPausedFrame(boolean forReturn) {
        if (player == null || backgrounded || isFinishing() || isDestroyed()) return;
        if (forReturn) returnPreviewActive = true;
        // Last moment of the file: no play-preview — 0.2 s of play
        // there reaches the end and fires EndReached. The seek
        // alone (already clamped by clampPausedTarget) is enough.
        try {
            long len = player.getLength();
            if (len > 0 && pausedSeekTarget >= len - 1000) {
                // No preview at the very end: the retained frame (if
                // any) stays up until manual Play — never EndReached.
                returnPreviewActive = false;
                return;
            }
        } catch (Exception ignored) {}
        handler.removeCallbacks(endSeekPreview);
        if (!seekPreview) {
            try {
                int v = player.getVolume();
                // Never capture 0 (5.0.4): a rapid second paused
                // seek can read the previous preview's mute before
                // its restore lands, then restore 0 permanently —
                // total silence until replay. In-app volume is
                // always 100; only the startup mute legitimately
                // holds 0, and restoreStartupVolume owns that.
                previewVolume = startupMuted ? 0 : (v > 0 ? v : 100);
                player.setVolume(0);
                seekPreview = true;
                player.play();
            } catch (Exception e) {
                seekPreview = false;
                returnPreviewActive = false;
                // Volume was muted for the preview before play()
                // threw — restore it now, or the next manual Play
                // would resume silent (a volume gap with no owner).
                // While startup-muted the correct restore is 0,
                // which previewVolume already holds.
                try { player.setVolume(previewVolume); } catch (Exception ignored) {}
                return;
            }
        }
        handler.postDelayed(endSeekPreview, 200);
    }

    protected final Runnable endSeekPreview = new Runnable() {
        @Override public void run() {
            if (!seekPreview) return;
            boolean wasReturn = returnPreviewActive;
            cancelSeekPreview(true);
            if (pausedSeekTarget >= 0) safeSetTime(clampPausedTarget(pausedSeekTarget));
            setPlayIcon(false);
            updateProgressUi();
            if (wasReturn && !backgrounded) {
                // The preview presented the real frame underneath;
                // give the final paused seek a beat (SMB seeks can
                // lag), then drop the retained-frame overlay
                // (subtitles show again). The overlay is the exact
                // frame, so keeping it a little longer costs nothing.
                hideReturnFrameGeneration = returnFrameGeneration;
                handler.removeCallbacks(hideReturnFrameRunnable);
                handler.postDelayed(hideReturnFrameRunnable, 700);
            }
        }
    };

    /** End a paused-seek preview in every exit path (timer, Home,
     *  new item, destroy, EndReached): pause if asked, ALWAYS
     *  restore the pre-preview volume. No-op when no preview runs,
     *  so the volume is never touched twice. */
    protected void cancelSeekPreview(boolean pausePlayer) {
        handler.removeCallbacks(endSeekPreview);
        returnPreviewActive = false;
        if (!seekPreview) return;
        seekPreview = false;
        if (player == null) return;
        try {
            if (pausePlayer) player.pause();
        } catch (Exception ignored) {}
        try { player.setVolume(previewVolume); } catch (Exception ignored) {}
    }

    /** Play pressed during a paused-seek preview: just keep playing. */
    protected boolean endSeekPreviewPlaying() {
        if (!seekPreview) return false;
        handler.removeCallbacks(endSeekPreview);
        seekPreview = false;
        returnPreviewActive = false;
        pausedSeekTarget = -1;
        clearReturnFrame();
        // The preview consumed the first Playing event, so the
        // preferred-track check may not have run yet — run it now,
        // while still muted, before volume comes back. (It also
        // used to be skipped for the whole playback in this path.)
        if (!prefTracksApplied) applyPreferredTracks();
        pendingResumeMs = 0;
        if (startupMuted) {
            // previewVolume was captured as the startup mute (0);
            // the real pre-start volume is startupVolume.
            restoreStartupVolume();
        } else {
            try { player.setVolume(previewVolume); } catch (Exception ignored) {}
        }
        setPlayIcon(true);
        return true;
    }

    /** Second SurfaceView DFS = subtitles (first is video). */
    protected android.view.SurfaceView findSubtitleSurface(
            android.view.View v) { return findSubtitleSurface(v, new int[]{0}); }

    private android.view.SurfaceView findSubtitleSurface(
            android.view.View v, int[] seen) {
        if (v instanceof android.view.SurfaceView) {
            seen[0]++;
            return seen[0] == 2 ? (android.view.SurfaceView) v : null;
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                android.view.SurfaceView r =
                        findSubtitleSurface(g.getChildAt(i), seen);
                if (r != null) return r;
            }
        }
        return null;
    }

    /** Briefly show the small centre feedback chip ("-10s (16:14)",
     *  "+10s (16:34)", "Aspect: Fill"). Small and non-intrusive —
     *  never a toast over the controls. */
}
