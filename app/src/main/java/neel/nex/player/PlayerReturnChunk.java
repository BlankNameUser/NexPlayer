package neel.nex.player;

import android.graphics.Bitmap;
import android.os.Build;
import android.net.Uri;
import android.view.KeyEvent;
import android.view.PixelCopy;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.ViewGroup;
import android.view.View;
import android.widget.SeekBar;

import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.interfaces.IMedia;
import org.videolan.libvlc.util.VLCVideoLayout;

import java.io.File;
import java.util.List;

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
abstract class PlayerReturnChunk extends PlayerPanelChunk {
    @Override protected Runnable redrawAfterReturnRunnable() { return redrawAfterReturn; }
    protected void hideSystemUi() {
        try {
            WindowInsetsControllerCompat c = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
            if (c != null) {
                c.hide(WindowInsetsCompat.Type.statusBars() | WindowInsetsCompat.Type.navigationBars());
                c.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } catch (Exception ignored) {}
    }

    protected void showControls() {
        controlsVisible = true;
        if (controlsBar != null) controlsBar.setVisibility(View.VISIBLE);
        if (topBar != null) topBar.setVisibility(View.VISIBLE);
        if (centerControls != null) centerControls.setVisibility(View.VISIBLE);
        hideSystemUi(); // system bars stay hidden even with controls up
        pokeControls();
        // TV: when the controls appear, focus must land somewhere — if no
        // view has focus, the remote's arrows do nothing. Land on play/pause.
        if (TvUtil.isTelevision(this) && getCurrentFocus() == null && btnPlayPause != null) {
            btnPlayPause.requestFocus();
        }
    }

    protected void hideControls() {
        controlsVisible = false;
        handler.removeCallbacks(hideControlsRunnable);
        if (controlsBar != null) controlsBar.setVisibility(View.GONE);
        if (topBar != null) topBar.setVisibility(View.GONE);
        if (centerControls != null) centerControls.setVisibility(View.GONE);
        hideSystemUi();
    }

    protected void toggleControls() {
        if (controlsVisible) hideControls(); else showControls();
    }

    /** Restart the 3-second auto-hide countdown (controls hide themselves when idle). */
    protected void pokeControls() {
        handler.removeCallbacks(hideControlsRunnable);
        if (controlsVisible) handler.postDelayed(hideControlsRunnable, 3000);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    // ---- TV (D-pad) controls — v1-tv1 -------------------------------------
    // On a TV there is no touch: the remote must drive the player.
    // Phone behaviour is unchanged (every branch is TV-gated).
    // Pattern (same as stock VLC TV): while the controls are HIDDEN the
    // remote drives playback directly — OK = play/pause, Left/Right = seek
    // 10 s (same step + same target-time chip as double-tap seek),
    // Up/Down = show controls, Menu = the "..." menu. While the controls
    // are VISIBLE the keys fall through to normal focus navigation, so
    // arrows move between the buttons and OK clicks the focused one; the
    // SeekBar scrubs with Left/Right when it has focus.
    // dispatchKeyEvent (not onKeyDown) so a focused view can never steal
    // Left/Right/Center before the player sees them.
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (TvUtil.isTelevision(this) && event.getAction() == KeyEvent.ACTION_DOWN) {
            if (!controlsVisible) {
                switch (event.getKeyCode()) {
                    case KeyEvent.KEYCODE_DPAD_CENTER:
                    case KeyEvent.KEYCODE_ENTER:
                    case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                        if (locked) unlock();
                        togglePlayPause();
                        return true;
                    case KeyEvent.KEYCODE_DPAD_LEFT:
                    case KeyEvent.KEYCODE_MEDIA_REWIND:
                        if (locked) unlock();
                        seekBy(-seekStepMs);
                        return true;
                    case KeyEvent.KEYCODE_DPAD_RIGHT:
                    case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                        if (locked) unlock();
                        seekBy(seekStepMs);
                        return true;
                    case KeyEvent.KEYCODE_DPAD_UP:
                    case KeyEvent.KEYCODE_DPAD_DOWN:
                        showControls();
                        return true;
                    case KeyEvent.KEYCODE_MENU:
                        if (locked) unlock();
                        showMoreMenu(findViewById(R.id.btnMore));
                        return true;
                }
            } else if (getCurrentFocus() == seekBar) {
                // v1-tv3: the timer bar is FOCUSED — Left/Right jump
                // ±3 minutes (bigger jumps than the ±10 s seek used
                // while the controls are hidden). The SeekBar's own
                // key handling would only nudge the thumb without ever
                // seeking (onStopTrackingTouch never fires for keys),
                // so the event is consumed here, before it reaches
                // the bar. Up/Down fall through to normal focus
                // navigation (back to the icon row).
                switch (event.getKeyCode()) {
                    case KeyEvent.KEYCODE_DPAD_LEFT:
                        seekBy(-180000);
                        pokeControls();
                        return true;
                    case KeyEvent.KEYCODE_DPAD_RIGHT:
                        seekBy(180000);
                        pokeControls();
                        return true;
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public void onBackPressed() {
        // TV: first Back hides the controls so the video is visible again,
        // second Back exits. Phone Back behaviour is unchanged.
        if (TvUtil.isTelevision(this) && controlsVisible) {
            hideControls();
            return;
        }
        super.onBackPressed();
    }

    protected Uri toUri(String uri) {
        if (uri == null) return Uri.EMPTY;
        if (uri.contains("://")) return Uri.parse(uri);
        return Uri.fromFile(new File(uri));
    }

    /** Attach external subtitle files passed in by BrowserActivity
     *  (EXTRA_SUBTITLES). The browser already listed the folder, so
     *  this is just wiring URIs — no network call, no UI-thread block.
     *  No extras -> skip entirely; embedded tracks still work. */
    protected void attachPassedSubtitles(Media media, List<String> subtitles) {
        if (media == null || subtitles == null) return;
        for (String sub : subtitles) {
            if (sub == null || sub.isEmpty()) continue;
            try {
                media.addSlave(new IMedia.Slave(IMedia.Slave.Type.Subtitle, 2, sub));
            } catch (Exception e) { NexLog.survived("attach external subtitle", e); }
        }
    }

    /** Subtitle Downloader module: attach this path's downloaded
     *  subtitles from private storage before play. Selected one
     *  gets top slave priority so it auto-selects on replay.
     *  Modules toggle off = nothing attaches (effect removed). */
    protected void attachModuleSubtitles(Media media) {
        if (media == null || prefs == null || !prefs.modulesTabShown()) return;
        try {
            String key = SubtitleModuleStore.pathKey(folderUri, historyKey);
            for (SubtitleModuleStore.Entry e : new SubtitleModuleStore(this).forPath(key)) {
                int prio = e.selected ? 4 : 2;
                media.addSlave(new IMedia.Slave(IMedia.Slave.Type.Subtitle, prio,
                        Uri.fromFile(new File(e.localPath)).toString()));
            }
        } catch (Exception e) { NexLog.survived("attach module subtitles", e); }
    }

    /** Download finished mid-playback: add as slave and select it
     *  at once (libVLC addSlave with select=true). */
    protected void applyDownloadedSubtitle(File file) {
        if (player == null || file == null) return;
        try {
            player.addSlave(IMedia.Slave.Type.Subtitle,
                    Uri.fromFile(file).toString(), true);
        } catch (Exception e) { NexLog.survived("apply downloaded subtitle", e); }
    }

    protected void savePosition() {
        // 4.5.6: background saving always happens; the Playback
        // history toggle only shows/hides the Continue watching card.
        if (player != null && historyKey != null) {
            try {
                long t = (backgroundPaused && returnPositionMs >= 0)
                        ? returnPositionMs : player.getTime();
                history.savePosition(historyKey, t, player.getLength());
                if (isFinishing()) {
                    finalSaveDone = true;
                    history.flush();
                }
            } catch (Exception e) { NexLog.survived("save resume position", e); }
        }
    }

    protected static String fmt(long ms) {
        long s = ms / 1000;
        if (s >= 3600) return String.format("%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60);
        return String.format("%d:%02d", s / 60, s % 60);
    }


    // ------------------------------------------------ 4.1.2 Fix 4: return frame

    /** The video SurfaceView inside VLCVideoLayout. VideoHelper's
     *  layout places the video surface (inside player_surface_frame)
     *  before its translucent subtitle surface, so the first
     *  SurfaceView in depth-first order is the video one. (There is
     *  no SurfaceHolder format getter to distinguish them directly.) */
    protected SurfaceView findVideoSurface() {
        if (videoLayout == null) return null;
        return findVideoSurface(videoLayout);
    }

    protected SurfaceView findVideoSurface(View v) {
        if (v instanceof SurfaceView) return (SurfaceView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                SurfaceView r = findVideoSurface(g.getChildAt(i));
                if (r != null) return r;
            }
        }
        return null;
    }

    /** Observe the (possibly recreated) video surface so the return
     *  redraw fires the moment it exists, not on a fixed delay. */
    protected void observeVideoSurface() {
        try {
            SurfaceView sv = findVideoSurface();
            if (sv != null && sv != observedSurface) {
                if (observedSurface != null) {
                    try { observedSurface.getHolder().removeCallback(surfaceCallback); }
                    catch (Exception ignored) {}
                }
                observedSurface = sv;
                sv.getHolder().addCallback(surfaceCallback);
            }
        } catch (Exception ignored) {}
    }

    /** Drop the retained frame and invalidate any in-flight capture. */
    protected void clearReturnFrame() {
        returnFrameGeneration++;
        handler.removeCallbacks(hideReturnFrameRunnable);
        if (returnFrameView != null) {
            returnFrameView.setVisibility(View.GONE);
            returnFrameView.setImageBitmap(null);
        }
        if (returnFrame != null) {
            try { returnFrame.recycle(); } catch (Exception ignored) {}
            returnFrame = null;
        }
    }

    protected void showReturnFrame() {
        if (returnFrameView != null && returnFrame != null && !returnFrame.isRecycled()) {
            returnFrameView.setImageBitmap(returnFrame);
            returnFrameView.setVisibility(View.VISIBLE);
        }
    }

    /** Capture the frozen frame in onPause (after pausing, surface
     *  still valid) so return is instant and black-free. Bounded to
     *  1920 px on the long side (a 4K surface bitmap would be
     *  ~33 MB). All-black / transparent captures (hardware-overlay
     *  capture failure on some devices; a truly black scene looks
     *  the same) are discarded — the muted preview redraw then
     *  carries the return on its own. API 26+; older devices rely
     *  on the preview redraw only. */
    protected void captureReturnFrame() {
        clearReturnFrame();
        if (Build.VERSION.SDK_INT < 26 || isFinishing() || isDestroyed()) return;
        final SurfaceView sv = findVideoSurface();
        if (sv == null) return;
        int w = sv.getWidth(), h = sv.getHeight();
        if (w <= 0 || h <= 0) return;
        try {
            if (!sv.getHolder().getSurface().isValid()) return;
        } catch (Exception e) { return; }
        int max = 1920;
        if (w > max || h > max) {
            float scale = Math.min((float) max / w, (float) max / h);
            w = Math.max(1, Math.round(w * scale));
            h = Math.max(1, Math.round(h * scale));
        }
        final Bitmap bmp;
        try {
            bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        } catch (Exception e) { return; }
        final int gen = returnFrameGeneration;
        try {
            PixelCopy.request(sv, bmp, result -> {
                if (result != PixelCopy.SUCCESS || gen != returnFrameGeneration
                        || isFinishing() || isDestroyed() || !backgroundPaused) {
                    try { bmp.recycle(); } catch (Exception ignored) {}
                    return;
                }
                // Sample a grid: transparent or uniformly black means
                // the capture failed (or the scene is black — the
                // preview redraw shows that correctly anyway).
                boolean anyPixel = false;
                try {
                    for (int i = 1; i <= 4 && !anyPixel; i++) {
                        for (int j = 1; j <= 4; j++) {
                            int px = bmp.getPixel(bmp.getWidth() * i / 5,
                                    bmp.getHeight() * j / 5);
                            if ((px & 0x00FFFFFF) != 0) { anyPixel = true; break; }
                        }
                    }
                } catch (Exception ignored) {}
                if (!anyPixel) {
                    try { bmp.recycle(); } catch (Exception ignored) {}
                    return;
                }
                if (returnFrame != null) {
                    try { returnFrame.recycle(); } catch (Exception ignored) {}
                }
                returnFrame = bmp;
                // Already back (very quick return) or still away:
                // either way the overlay is up before the next frame
                // the user can see. It sits below tapOverlay/controls.
                showReturnFrame();
            }, handler);
        } catch (Exception e) {
            try { bmp.recycle(); } catch (Exception ignored) {}
        }
    }

    protected void scheduleReturnRedraw(long delayMs) {
        handler.removeCallbacks(redrawAfterReturn);
        if (delayMs <= 0) handler.post(redrawAfterReturn);
        else handler.postDelayed(redrawAfterReturn, delayMs);
    }

    /** Redraw after returning from Home/lock, or after a rotate.
     *  The views are KEPT attached the whole time (the old onStop
     *  detach / onStart reattach + video-track off/on toggle is
     *  deleted — it was the long black screen and the hiccups).
     *
     *  Playing (rotate while playing): reattach-if-needed + aspect
     *  ONLY — never pause, seek or restart; frames keep flowing.
     *
     *  Paused (background-paused return, or rotate while paused):
     *  the retained frame is already showing (instant, no black);
     *  underneath, seek to the EXACT captured position and run the
     *  existing muted preview so libVLC presents the real paused
     *  frame on the recreated surface, then pause again on the same
     *  spot. Near the end there is no preview (EndReached guard in
     *  refreshPausedFrame) and the retained frame stays until Play.
     *  If the surface is not valid yet, retry on surfaceCreated /
     *  surfaceChanged plus a bounded timed retry — a seek into a
     *  dead surface would decode nowhere. Playback is NEVER
     *  restarted here; only the user's Play press does that. */
    protected final Runnable redrawAfterReturn = new Runnable() {
        @Override public void run() {
            if (player == null || backgrounded || isFinishing() || isDestroyed()) return;
            if (seekPreview) return; // a preview already owns the frame
            try {
                if (videoLayout != null && !player.getVLCVout().areViewsAttached()) {
                    player.attachViews(videoLayout, null, true, false);
                }
                applyAspectMode();
            } catch (Exception e) { NexLog.survived("restore video surface", e); }
            observeVideoSurface();
            boolean pausedReturn = backgroundPaused || userPaused || pausedSeekTarget >= 0;
            boolean playing;
            try { playing = player.isPlaying(); } catch (Exception e) { playing = false; }
            if (!pausedReturn || playing) {
                updateProgressUi();
                return;
            }
            // Paused: icon + progress forced to the exact spot now.
            setPlayIcon(false);
            showReturnFrame();
            updateProgressUi();
            if (returnRedrawDone) return;
            SurfaceView sv = findVideoSurface();
            boolean surfaceReady = false;
            if (sv != null && sv.getWidth() > 0 && sv.getHeight() > 0) {
                try { surfaceReady = sv.getHolder().getSurface().isValid(); }
                catch (Exception ignored) {}
            }
            if (!surfaceReady) {
                if (returnRedrawAttempts < 16) {
                    returnRedrawAttempts++;
                    scheduleReturnRedraw(90);
                }
                // Attempts exhausted: surfaceCreated still re-triggers
                // (it resets the counter), and the retained frame
                // covers the wait. No black, no late visible seek
                // beyond the muted preview under the overlay.
                return;
            }
            long t = returnPositionMs >= 0 ? returnPositionMs
                    : (pausedSeekTarget >= 0 ? pausedSeekTarget : -1);
            if (t < 0) {
                try { t = player.getTime(); } catch (Exception ignored) { t = 0; }
            }
            if (t < 0) t = 0;
            // Exact position, except parked 250 ms before the very
            // end so the preview/seek cannot fire EndReached.
            pausedSeekTarget = clampPausedTarget(t);
            if (backgroundPaused) returnPositionMs = pausedSeekTarget;
            returnRedrawDone = true;
            safeSetTime(pausedSeekTarget);
            refreshPausedFrame(true);
            updateProgressUi();
        }
    };
}
