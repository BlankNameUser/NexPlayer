package neel.nex.player;

import android.content.res.Configuration;
import android.view.PixelCopy;
import android.view.SurfaceView;

import androidx.core.view.ViewCompat;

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
abstract class PlayerLifecycleChunk extends PlayerReturnChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void applyCutoutMode();
    @Override protected void onResume() {
        super.onResume();
        ThemeEngine.tintPlayer(this);
        backgrounded = false;
        applySeekStep();
        // v8: re-assert the Settings orientation every time the player
        // comes back, so the player genuinely stays landscape fullscreen.
        applyOrientation();
        applyCutoutMode();
        hideSystemUi();
        // Progress updater runs only in the foreground.
        handler.removeCallbacks(updater);
        handler.post(updater);
        // v15: the old 500 ms onResume trigger for
        // checkLandscapeFallback is DELETED — it raced the system
        // rotation and could rotate the root in-app while the rotation
        // was still in flight (the vertical-filename flash). The
        // fallback now runs only from maybeStartPlayback's safety net,
        // after the system has had 2 s to rotate on its own.
        //
        // 4.1.2 Fix 4: NEVER auto-resume. Home/lock/recents paused
        // playback in onPause; returning shows the retained paused
        // frame at the exact position immediately (overlay up NOW,
        // synchronously, before the first visible frame), paused
        // icon + progress, controls up so Play is one tap away
        // (unless locked). The muted preview redraw underneath is
        // triggered at once and retried on surfaceCreated — no
        // fixed 150 ms delay, no black gap, no surprise audio.
        if (!playbackStarted) {
            // First start was deferred (landscape wait) and Home
            // interrupted it before anything played: this is the
            // initial start the user asked for, not a resume.
            maybeStartPlayback();
        } else if (pendingStart) {
            // A new item opened while backgrounded (onNewIntent).
            pendingStart = false;
            startPlayback(forceSmb1, true);
        } else if (castMode != null) {
            // Cast playback kept playing on the TV while away;
            // no return frame, no paused preview, no
            // auto-resume games. Load the engine snapshot
            // and render it (6.0.2): a pause/resume from the
            // notification while away animates the icon to
            // the truth on return, never a static stale one.
            castMode.resync();
        } else if (backgroundPaused) {
            setPlayIcon(false);
            showReturnFrame();
            updateProgressUi();
            if (!locked) showControls();
            returnRedrawAttempts = 0;
            scheduleReturnRedraw(0);
        } else {
            // Plain foreground return with nothing paused by us
            // (e.g. a dialog): surface restore only, no seek/pause.
            scheduleReturnRedraw(0);
        }
        if (castMode == null) observeVideoSurface();
        if (pendingErrorMessage != null && !isFinishing() && !isDestroyed()) {
            String msg = pendingErrorMessage;
            pendingErrorMessage = null;
            showErrorDialog(msg);
        }
    }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        layoutForScreen();
        if (playerRoot != null) ViewCompat.requestApplyInsets(playerRoot);
        if (newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            // System finally went landscape — undo any in-app rotation.
            clearLandscapeFallback();
            // v13: the window is landscape now — start playback if it
            // was deferred waiting for exactly this.
            maybeStartPlayback();
        } else if (prefs != null && !"automatic".equals(videoOrientation())) {
            // Setting is landscape/portrait and the system left it:
            // re-assert the request.
            applyOrientation();
        }
        hideSystemUi();
        // Rotate: redrawAfterReturn decides by state — playing means
        // attach/aspect only (no pause/seek/resume), paused means
        // same-position muted preview. Immediate, with the surface
        // callback + bounded retry if the surface is mid-recreate.
        if (playbackStarted && !backgrounded && castMode == null) {
            returnRedrawDone = false;
            returnRedrawAttempts = 0;
            scheduleReturnRedraw(0);
        }
    }

    @Override protected void onPause() {
        // Pause FIRST, promptly: Home/lock/recents/app-switch stops
        // whatever is playing NOW, captures the exact position and
        // the frozen frame, and arms the manual-Play-only return.
        // Nothing here may leave audio playing or a timer able to
        // restart playback in the background.
        backgrounded = true;
        // Cast mode: save position, keep casting (VLC-style);
        // local pause logic below is inert (no local player).
        if (castMode != null) castMode.saveNow();
        handler.removeCallbacks(updater);
        handler.removeCallbacks(redrawAfterReturn);
        handler.removeCallbacks(trackSwitchResume);
        handler.removeCallbacks(coalescedSeek);
        handler.removeCallbacks(deferredPlaybackStart);
        handler.removeCallbacks(hideReturnFrameRunnable);
        trackSwitching = false;
        boolean finishing = isFinishing() || isDestroyed();
        if (player != null && playbackStarted && !finishing) {
            // Exact position BEFORE pausing: a pending coalesced
            // seek or paused-seek target is where the user is,
            // getTime() lags both.
            long pos = -1;
            if (pendingSeekTarget >= 0) pos = pendingSeekTarget;
            else if (seekPreview && pausedSeekTarget >= 0) pos = pausedSeekTarget;
            else {
                try { pos = player.getTime(); } catch (Exception ignored) {}
            }
            if (pos >= 0) returnPositionMs = pos;
            pendingSeekTarget = -1;
            pendingSeekPreview = false;
            // A paused-seek preview interrupted by Home ends paused
            // with its volume restored.
            if (seekPreview) cancelSeekPreview(true);
            backgroundPaused = true;
            returnRedrawDone = false;
            returnRedrawAttempts = 0;
            try {
                if (player.isPlaying()) player.pause();
            } catch (Exception e) { NexLog.survived("pause on background", e); }
            setPlayIcon(false);
            savePosition();
            // Frozen frame for the instant return (surface still
            // valid here; failure just means preview-only return).
            captureReturnFrame();
        } else {
            // Finishing (Back/Next/error OK) or playback never
            // started: no return state, just stop cleanly.
            if (seekPreview) cancelSeekPreview(true);
            backgroundPaused = false;
            clearReturnFrame();
            savePosition();
            if (player != null && finishing) {
                try { if (player.isPlaying()) player.pause(); }
                catch (Exception ignored) {}
            }
        }
        super.onPause();
    }

    @Override protected void onStop() {
        super.onStop();
        // Belt and braces: if anything is still playing by the time
        // the activity is fully hidden (pause raced a track switch
        // or a seek), stop it here. The video views are NOT
        // detached — keeping them attached is what makes the
        // return fast and black-free (see redrawAfterReturn).
        handler.removeCallbacks(trackSwitchResume);
        handler.removeCallbacks(coalescedSeek);
        trackSwitching = false;
        if (player != null) {
            try {
                if (seekPreview) cancelSeekPreview(true);
                if (player.isPlaying()) {
                    if (!isFinishing() && !isDestroyed()) {
                        backgroundPaused = true;
                        if (returnPositionMs < 0) {
                            try { returnPositionMs = player.getTime(); }
                            catch (Exception ignored) {}
                        }
                    }
                    player.pause();
                    savePosition();
                }
            } catch (Exception ignored) {}
        }
    }

    @Override protected void onDestroy() {
        // Save + stop audio promptly, restore preview volume, then
        // release exactly once (fields nulled as we go). All pending
        // handler work is dropped so nothing can touch the released
        // player afterwards.
        trackSwitching = false;
        clearAlarms();
        if (!finalSaveDone) savePosition();
        cancelSeekPreview(true);
        backgroundPaused = false;
        returnPositionMs = -1;
        pendingStart = false;
        pendingErrorRetry = false;
        pendingErrorMessage = null;
        clearReturnFrame();
        if (observedSurface != null) {
            try { observedSurface.getHolder().removeCallback(surfaceCallback); }
            catch (Exception ignored) {}
            observedSurface = null;
        }
        handler.removeCallbacksAndMessages(null);
        sleepRunnable = null;
        // Leaving the player never stops the cast; only the
        // panel/listener go away. Renderer stays selected.
        if (castMode != null) {
            castMode.saveNow();
            castMode.close();
            castMode = null;
        }
        moduleEventsStop(false); // 5.1: before release, while time is readable
        if (player != null) {
            try { player.setEventListener(null); } catch (Exception ignored) {}
            try { player.stop(); } catch (Exception ignored) {}
            try { player.detachViews(); } catch (Exception ignored) {}
            try { player.release(); } catch (Exception ignored) {}
            player = null;
        }
        closeExternalPfd();
        if (libVLC != null) {
            try { libVLC.release(); } catch (Exception ignored) {}
            libVLC = null;
        }
        super.onDestroy();
    }
}
