package neel.nex.player;

import android.graphics.Bitmap;
import android.os.ParcelFileDescriptor;
import android.net.Uri;
import android.os.Handler;
import android.view.PixelCopy;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.util.VLCVideoLayout;

import java.util.ArrayList;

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
abstract class PlayerStateChunk extends AppCompatActivity {
    protected abstract Runnable redrawAfterReturnRunnable();
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void showErrorDialog(String message);
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void clearReturnFrame();
    protected abstract void resetUserZoom();
    protected abstract void hideControls();
    protected abstract void issueSeek(long targetMs, boolean pausedPreview);
    protected abstract void maybeStartPlayback();
    protected abstract void savePosition();
    protected abstract void applyOrientation();
    public static final String EXTRA_URI = "uri";
    /** 5.4.17: reopen the portrait cast screen from the
     *  media notification without reloading the file. */
    public static final String EXTRA_CAST_REOPEN = "cast_reopen";
    public static final String EXTRA_FILE_SIZE = "file_size";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_SUBTITLES = "subtitles";
    public static final String EXTRA_SMB_USER = "smb_user";
    public static final String EXTRA_SMB_PASS = "smb_pass";
    /** v8: true when the folder was browsed successfully over SMB1
     *  (libdsm) — playback must use the same engine that browsed it. */
    public static final String EXTRA_SMB_FORCE_V1 = "smb_force_v1";
    /** v9: the SMB domain that browsed the folder successfully
     *  ("WORKGROUP" or the server hostname), or "" — playback must
     *  use the same domain (via --smb-domain). */
    public static final String EXTRA_SMB_DOMAIN = "smb_domain";
    /** v1.3: the URI of the folder the video was opened
     *  from — the per-folder subtitle preference is keyed by this.
     *  Passed by BrowserActivity (currentUri); null when the player
     *  was opened without a folder (then no preference applies). */
    public static final String EXTRA_FOLDER_URI = "folder_uri";
    /** 4.1: ⋮ › Play from start — ignore the saved resume position
     *  for this open (history is then overwritten as it plays). */
    public static final String EXTRA_FROM_START = "from_start";
    /** 4.1: line under the title ("Severance · 1080p"). */
    public static final String EXTRA_SUB_LINE = "sub_line";
    /** 4.1: label of the next video in the folder; shows the pill. */
    public static final String EXTRA_NEXT_TITLE = "next_title";
    public static final String EXTRA_VAULT = "vault_playback";

    protected LibVLC libVLC;
    protected MediaPlayer player;
    /** 5.4.9 VLC-style cast routing: non-null while this
     *  player is showing cast state/controls instead of local
     *  playback (renderer selected via the generic cast
     *  bridge). Local engine fields stay null meanwhile. */
    protected PlayerCastMode castMode;
    /** 6.0.3: cast target was already known/connected
     *  when this item opened, so the player must stay
     *  portrait and open the controller directly — never
     *  request landscape first, then rotate back. Latched
     *  at open (onCreate/onNewIntent/cast route), cleared
     *  only by an explicit return to local playback. */
    protected boolean castPortraitLatch;
    protected long fileSizeBytes;
    /** Notification reopen: cast screen only, no load. */
    protected boolean castReopen;
    /** Open-with (ACTION_VIEW) content:// playback: libVLC's
     *  Media(Uri) only passes the URI to the core as a location and
     *  the core has no content:// access module, so the file is
     *  opened through the ContentResolver (the VIEW intent carries
     *  the read grant) and handed to libVLC as a file descriptor.
     *  The descriptor stays open for the whole playback and is
     *  closed when the player is rebuilt or destroyed. */
    protected ParcelFileDescriptor externalPfd;
    /** True between onPause and onResume — background callbacks
     *  (track-switch resume, seek preview, Playing) must never
     *  restart playback while the user is away. */
    protected boolean backgrounded = false;
    protected String playUri;
    protected String title;
    protected HistoryStore history;
    protected Prefs prefs;
    /** v1.3: per-folder subtitle track memory. */
    protected FolderSubtitlePrefs folderSubs;
    /** v4.0.3: per-folder audio track memory (mirror of folderSubs). */
    protected FolderAudioPrefs folderAudio;
    /** v4.0.2: per-file audio + subtitle track memory. */
    protected TrackPrefs trackPrefs;
    /** v1.3: folder this video was opened from (EXTRA_FOLDER_URI). */
    protected String folderUri;
    protected String smbUser = "";
    protected String smbPass = "";
    /** v9: SMB domain that browsed this folder ("" = none). */
    protected String smbDomain = "";
    /** v9: URI key for HistoryStore — credentials STRIPPED, so the
     *  encoded password is never stored in the history JSON, and so
     *  resume/watched lookups match the clean URIs the browser uses. */
    protected String historyKey;
    protected boolean vaultPlayback;
    /** 4.5.6: finishing save already flushed; onDestroy must not
     *  re-save this episode over a newer episode's chip. */
    protected boolean finalSaveDone;
    /** v9: message from the LibVLC creation failure (full set, then
     *  minimal set) — shown verbatim in the error dialog. */
    protected String libVlcError = null;
    protected ArrayList<String> subtitleUris;
    /** SMB1 (libdsm, --smb-force-v1) for this playback. From the
     *  browser's lastEngine when present, else Prefs.preferSmb1(). */
    protected boolean forceSmb1 = false;
    /** One-retry-on-playback-error: the engine has already been rebuilt
     *  once with the OTHER SMB mode. */
    protected boolean smbRetryDone = false;
    /** Preferred audio/subtitle tracks applied once per playback. */
    protected boolean prefTracksApplied = false;
    /** 4.1.3: resume position handed to libVLC as :start-time before
     *  play, kept only so the first Playing event can verify the core
     *  honoured it (fallback seek if playback clearly started at 0).
     *  0 = start from the beginning / already verified. */
    protected long pendingResumeMs = 0;
    /** 4.1.3: playback started muted because a remembered audio pick
     *  could not be preselected EXACTLY before play (see
     *  addTrackPreselectOptions) — the default track must not blip
     *  before the post-start exact-name check runs. Volume is
     *  restored in the same Playing event, right after that check. */
    protected boolean startupMuted = false;
    protected int startupVolume = 100;
    /** True once the in-app landscape rotation fallback has run. */
    protected boolean landscapeFallbackApplied = false;
    /** v13: true once startPlayback() has run for this activity.
     *  Playback is DEFERRED until the window is actually landscape
     *  (see maybeStartPlayback) — the surface used to attach while
     *  the window was still portrait, so the first second of video
     *  played as a small centred box before the system rotation
     *  landed. */
    protected boolean playbackStarted = false;
    protected final Runnable deferredPlaybackStart = new Runnable() {
        @Override public void run() { maybeStartPlayback(); }
    };
    /** Root view of activity_player.xml (rotated by the fallback). */
    protected View playerRoot;
    /** v15: opaque black cover over the whole player while the window
     *  is still portrait at launch — hides the portrait layout (small
     *  centred video box, vertical filename) until the window is
     *  actually landscape. See maybeStartPlayback. */
    protected View portraitCover;
    protected final Handler handler = new Handler();
    protected SeekBar seekBar;
    protected TextView tvTimeCurrent;
    protected TextView tvTimeTotal;
    protected TextView tvAspectLabel;
    protected TextView tvCenterChip;
    protected ImageButton btnPlayPause;
    protected View btnAspect;
    /** 4.1: tools-row Speed / Sleep labels, centre row, Next episode. */
    protected TextView btnSpeed, btnSleep;
    protected View centerControls;
    protected ImageButton btnLock;
    protected View topBar;
    protected View controlsBar;
    protected View tapOverlay;
    protected VLCVideoLayout videoLayout;
    protected boolean seekedToResume = false;
    protected boolean userSeeking = false;
    protected boolean controlsVisible = true;
    /** True while the user pressed pause themselves (not a track switch). */
    protected boolean userPaused = false;
    /** 4.1: skip forward / back step from Settings (default 10 s). */
    protected long seekStepMs = 10_000L;
    /** 4.1: while paused, where the last skip went — libVLC's
     *  getTime() can lag behind a paused seek, so repeated taps add up
     *  from here instead. -1 = none (playing). */
    protected long pausedSeekTarget = -1;
    /** 4.1: a muted 0.2 s play to make libVLC draw the new frame after
     *  a seek while paused; ends paused again (endSeekPreview). */
    protected boolean seekPreview = false;
    protected int previewVolume = 100;
    /** Seek coalescing: rapid repeated seeks (double-tap mashing,
     *  D-pad repeat) over SMB used to queue a setTime per tap in
     *  libVLC — slow, inconsistent, occasionally crashing. The
     *  first seek goes out at once; repeats inside the window
     *  collapse into ONE seek to the final target. */
    protected long pendingSeekTarget = -1;
    protected boolean pendingSeekPreview = false;
    protected long lastSeekIssuedAt = 0;
    protected final Runnable coalescedSeek = new Runnable() {
        @Override public void run() {
            if (pendingSeekTarget < 0) return;
            if (backgrounded) {
                // Never seek (or preview-play) in the background:
                // fold the target into the return position instead.
                returnPositionMs = pendingSeekTarget;
                pausedSeekTarget = pendingSeekTarget;
                pendingSeekTarget = -1;
                pendingSeekPreview = false;
                return;
            }
            long t = pendingSeekTarget;
            boolean preview = pendingSeekPreview;
            pendingSeekTarget = -1;
            pendingSeekPreview = false;
            issueSeek(t, preview);
        }
    };
    /** 4.1.2 Fix 4: true from onPause (Home/lock/recents/app switch)
     *  until the user presses Play themselves. While set, NOTHING may
     *  restart playback — not onResume, not a track-switch resume,
     *  not repeat-one, not a stray Playing event. Returning shows
     *  the paused frame at returnPositionMs immediately. */
    protected boolean backgroundPaused = false;
    /** Exact position captured in onPause, before pausing (a pending
     *  coalesced seek or paused-seek target wins over getTime(),
     *  which lags both). -1 = none. */
    protected long returnPositionMs = -1;
    /** Retained frozen frame (PixelCopy of the video surface, taken
     *  in onPause after pausing) shown over the recreated surface on
     *  return so there is no black gap while the muted preview
     *  redraws the real frame underneath. Null when capture was
     *  unavailable (API < 26, surface already gone, all-black/
     *  transparent capture) — the preview redraw is the fallback. */
    protected ImageView returnFrameView;
    protected Bitmap returnFrame = null;
    /** Bumped whenever the retained frame is invalidated (seek,
     *  aspect, new item, error, end, manual play, destroy) so a late
     *  PixelCopy callback can never resurrect a stale frame. */
    protected int returnFrameGeneration = 0;
    /** The muted preview for this return has been issued once. */
    protected boolean returnRedrawDone = false;
    protected int returnRedrawAttempts = 0;
    /** The running seek preview is the return redraw (its end hides
     *  the retained-frame overlay, once the real frame is up). */
    protected boolean returnPreviewActive = false;
    /** startPlayback was asked for while backgrounded for a NEW item
     *  (onNewIntent / deferred first start): run it on return. An
     *  error retry is NOT deferred this way (see pendingErrorRetry)
     *  — that would be a surprise auto-resume. */
    protected boolean pendingStart = false;
    /** Playback errored while backgrounded: no dialog, no retry
     *  until the user presses Play, which then retries once. */
    protected boolean pendingErrorRetry = false;
    protected String pendingErrorMessage = null;
    /** Video surface we already observe for surfaceCreated retries. */
    protected SurfaceView observedSurface = null;
    protected final SurfaceHolder.Callback surfaceCallback = new SurfaceHolder.Callback() {
        @Override public void surfaceCreated(SurfaceHolder holder) {
            // 5.4.13: never in cast mode (disarmed there too).
            if (castMode != null) return;
            // The recreated surface exists NOW — redraw at once
            // instead of waiting for a timed retry.
            if (!backgrounded && backgroundPaused) {
                returnRedrawAttempts = 0;
                handler.post(redrawAfterReturnRunnable());
            }
        }
        @Override public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {
            if (castMode != null) return;
            if (!backgrounded && backgroundPaused && !returnRedrawDone && w > 0 && h > 0) {
                handler.post(redrawAfterReturnRunnable());
            }
        }
        @Override public void surfaceDestroyed(SurfaceHolder holder) {
            // Views stay attached; the retained frame (if any) is
            // already over the surface, so destruction is not black.
        }
    };
    /** Track-switch transient-Paused resume (300 ms). Named so
     *  onPause can cancel it — a quick Home-and-return must not let
     *  it fire and restart playback. */
    protected final Runnable trackSwitchResume = new Runnable() {
        @Override public void run() {
            if (trackSwitching && player != null && !player.isPlaying()
                    && !userPaused && !backgroundPaused && !backgrounded
                    && !isFinishing() && !isDestroyed()) {
                try { player.play(); } catch (Exception ignored) {}
            }
            trackSwitching = false;
        }
    };
    protected int hideReturnFrameGeneration = -1;
    protected final Runnable hideReturnFrameRunnable = new Runnable() {
        @Override public void run() {
            // Only the frame generation the preview was for may hide.
            if (hideReturnFrameGeneration == returnFrameGeneration) clearReturnFrame();
        }
    };
    /** True in the seconds after an audio/subtitle track change — the
     *  window in which libVLC may briefly report Paused. */
    protected boolean trackSwitching = false;
    /** Controls locked from the "..." menu (Lock). */
    protected boolean locked = false;
    /** Repeat-one mode from the "..." menu. */
    protected boolean repeatOne = false;
    /** Playback speed, 1.0 = normal. */
    protected float playbackRate = 1.0f;
    /** Sleep-timer stop callback, if one is armed. */
    protected Runnable sleepRunnable = null;
    /** Aspect cycle: Fit (best fit, no stretch) -> Fill -> 16:9. Default Fit. */
    protected static final MediaPlayer.ScaleType[] ASPECTS = {
            MediaPlayer.ScaleType.SURFACE_BEST_FIT,
            MediaPlayer.ScaleType.SURFACE_FIT_SCREEN,
            MediaPlayer.ScaleType.SURFACE_16_9
    };
    protected static final int[] ASPECT_LABELS = {
            R.string.player_aspect_fit, R.string.player_aspect_fill, R.string.player_aspect_16_9};
    protected int aspectIndex = 0;

    /** Apply the current aspect mode.
     *
     *  Root cause of "16:9 does nothing": libVLC 3.6.5's
     *  VideoHelper.setVideoScale only records the mode and resizes
     *  the surface view; the native aspect-ratio override
     *  (setAspectRatio("16:9")) lives in changeMediaPlayerLayout,
     *  which updateVideoSurfaces calls ONLY while the video size is
     *  still unknown (width*height == 0). Cycling to 16:9 during
     *  playback therefore never reached the native core — the
     *  picture kept its source aspect inside a resized surface and
     *  looked unchanged. So apply the native override explicitly
     *  here, mirroring changeMediaPlayerLayout: "16:9" in 16:9
     *  mode (forced display aspect, VLC semantics), cleared (null)
     *  for Fit/Fill so no stale override survives a cycle. Never
     *  setScale — that flips libVLC into custom-scale mode. */
    protected void applyAspectMode() {
        if (player == null) return;
        player.setVideoScale(ASPECTS[aspectIndex]);
        player.setAspectRatio(aspectIndex == AspectMath.MODE_16_9
                ? "16:9" : null);
    }
    /** User pinch/step zoom on top of the aspect mode (1 = none),
     *  uniform both axes; pan offsets in px, clamped. Reset on
     *  aspect change and new video. */
    protected float userZoom = 1f;
    protected float userPanX = 0f;
    protected float userPanY = 0f;

    protected final Runnable hideControlsRunnable = new Runnable() {
        @Override public void run() { hideControls(); }
    };

    /** Locked-state lock icon auto-hide: the icon shows briefly on
     *  lock and on tap (so it can be tapped to unlock), then fades
     *  away — it must never sit on the video permanently. */
    protected final Runnable hideLockRunnable = new Runnable() {
        @Override public void run() {
            if (locked && btnLock != null) btnLock.setVisibility(View.GONE);
        }
    };

    protected final Runnable hideChipRunnable = new Runnable() {
        @Override public void run() {
            if (tvCenterChip != null) tvCenterChip.setVisibility(View.GONE);
        }
    };

    /** Progress updater. It used to run only while isPlaying(), so
     *  the bar froze during SMB seek buffering, after returning
     *  from the background, and after a paused seek. Now it drives
     *  the bar whenever the player is in the foreground (started in
     *  onResume, stopped in onPause — no background wakeups), and
     *  libVLC TimeChanged events update it in between ticks. */
    protected final Runnable updater = new Runnable() {
        @Override public void run() {
            updateProgressUi();
            handler.postDelayed(this, 500);
        }
    };

    protected long lastShownSecond = -1;
    protected long lastShownLength = -1;

    /** Drive seek bar + time labels from the player's real position
     *  (or the pending/paused-seek target, which libVLC's getTime
     *  lags behind). Never fights the user's thumb. */
    protected void updateProgressUi() {
        if (player == null || seekBar == null || userSeeking) return;
        try {
            long len = player.getLength();
            if (len <= 0) return;
            long t;
            if (pendingSeekTarget >= 0) t = pendingSeekTarget;
            else if (backgroundPaused && returnPositionMs >= 0) t = returnPositionMs;
            else if (seekPreview && pausedSeekTarget >= 0) t = pausedSeekTarget;
            else t = player.getTime();
            if (t < 0) t = 0;
            if (t > len) t = len;
            seekBar.setMax((int) Math.min(len, Integer.MAX_VALUE));
            seekBar.setProgress((int) Math.min(t, Integer.MAX_VALUE));
            long sec = t / 1000;
            if (sec != lastShownSecond || len != lastShownLength) {
                lastShownSecond = sec;
                lastShownLength = len;
                if (tvTimeCurrent != null) tvTimeCurrent.setText(PlayerReturnChunk.fmt(t));
                // 4.1: time LEFT, like the design ("-16:52").
                if (tvTimeTotal != null) tvTimeTotal.setText("-" + PlayerReturnChunk.fmt(Math.max(0, len - t)));
            }
        } catch (Exception ignored) {}
    }

    /** v2.5.5: 30 s history auto-save, ported from TV 2.5.3 —
     *  savePosition() used to run only on events (pause, leave,
     *  finish, sleep timer, destroy) — a crash mid-play lost
     *  everything since the last event. This re-posts itself
     *  every 30 s and saves only while actually playing (never
     *  while paused). Reuses savePosition(), so saving always
     *  happens (4.5.6) and the watched rule is unchanged. No TV gate
     *  here: this IS the phone tree (TV 2.5.3 gated on
     *  TvUtil.isTelevision). Removed in onDestroy. */
    protected static final long AUTO_SAVE_INTERVAL_MS = 30_000L;
    protected final Runnable autoSaveRunnable = new Runnable() {
        @Override public void run() {
            if (!backgrounded && player != null && player.isPlaying()) savePosition();
            handler.postDelayed(this, AUTO_SAVE_INTERVAL_MS);
        }
    };
}
