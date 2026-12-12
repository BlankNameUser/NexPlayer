package neel.nex.player;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.view.ContextThemeWrapper;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.MenuItem;
import android.view.WindowManager;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.ViewGroup;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.PopupMenu;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.interfaces.IMedia;
import org.videolan.libvlc.util.VLCVideoLayout;

import java.io.File;
import java.util.ArrayList;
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
public class PlayerActivity extends AppCompatActivity {
    public static final String EXTRA_URI = "uri";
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

    private LibVLC libVLC;
    private MediaPlayer player;
    /** Open-with (ACTION_VIEW) content:// playback: libVLC's
     *  Media(Uri) only passes the URI to the core as a location and
     *  the core has no content:// access module, so the file is
     *  opened through the ContentResolver (the VIEW intent carries
     *  the read grant) and handed to libVLC as a file descriptor.
     *  The descriptor stays open for the whole playback and is
     *  closed when the player is rebuilt or destroyed. */
    private ParcelFileDescriptor externalPfd;
    /** True between onPause and onResume — background callbacks
     *  (track-switch resume, seek preview, Playing) must never
     *  restart playback while the user is away. */
    private boolean backgrounded = false;
    private String playUri;
    private String title;
    private HistoryStore history;
    private Prefs prefs;
    /** v1.3: per-folder subtitle track memory. */
    private FolderSubtitlePrefs folderSubs;
    /** v4.0.3: per-folder audio track memory (mirror of folderSubs). */
    private FolderAudioPrefs folderAudio;
    /** v4.0.2: per-file audio + subtitle track memory. */
    private TrackPrefs trackPrefs;
    /** v1.3: folder this video was opened from (EXTRA_FOLDER_URI). */
    private String folderUri;
    private String smbUser = "";
    private String smbPass = "";
    /** v9: SMB domain that browsed this folder ("" = none). */
    private String smbDomain = "";
    /** v9: URI key for HistoryStore — credentials STRIPPED, so the
     *  encoded password is never stored in the history JSON, and so
     *  resume/watched lookups match the clean URIs the browser uses. */
    private String historyKey;
    /** v9: message from the LibVLC creation failure (full set, then
     *  minimal set) — shown verbatim in the error dialog. */
    private String libVlcError = null;
    private ArrayList<String> subtitleUris;
    /** SMB1 (libdsm, --smb-force-v1) for this playback. From the
     *  browser's lastEngine when present, else Prefs.preferSmb1(). */
    private boolean forceSmb1 = false;
    /** One-retry-on-playback-error: the engine has already been rebuilt
     *  once with the OTHER SMB mode. */
    private boolean smbRetryDone = false;
    /** Preferred audio/subtitle tracks applied once per playback. */
    private boolean prefTracksApplied = false;
    /** 4.1.3: resume position handed to libVLC as :start-time before
     *  play, kept only so the first Playing event can verify the core
     *  honoured it (fallback seek if playback clearly started at 0).
     *  0 = start from the beginning / already verified. */
    private long pendingResumeMs = 0;
    /** 4.1.3: playback started muted because a remembered audio pick
     *  could not be preselected EXACTLY before play (see
     *  addTrackPreselectOptions) — the default track must not blip
     *  before the post-start exact-name check runs. Volume is
     *  restored in the same Playing event, right after that check. */
    private boolean startupMuted = false;
    private int startupVolume = 100;
    /** True once the in-app landscape rotation fallback has run. */
    private boolean landscapeFallbackApplied = false;
    /** v13: true once startPlayback() has run for this activity.
     *  Playback is DEFERRED until the window is actually landscape
     *  (see maybeStartPlayback) — the surface used to attach while
     *  the window was still portrait, so the first second of video
     *  played as a small centred box before the system rotation
     *  landed. */
    private boolean playbackStarted = false;
    private final Runnable deferredPlaybackStart = new Runnable() {
        @Override public void run() { maybeStartPlayback(); }
    };
    /** Root view of activity_player.xml (rotated by the fallback). */
    private View playerRoot;
    /** v15: opaque black cover over the whole player while the window
     *  is still portrait at launch — hides the portrait layout (small
     *  centred video box, vertical filename) until the window is
     *  actually landscape. See maybeStartPlayback. */
    private View portraitCover;
    private final Handler handler = new Handler();
    private SeekBar seekBar;
    private TextView tvTimeCurrent;
    private TextView tvTimeTotal;
    private TextView tvAspectLabel;
    private TextView tvCenterChip;
    private ImageButton btnPlayPause;
    private View btnAspect;
    /** 4.1: tools-row Speed / Sleep labels, centre row, Next episode. */
    private TextView btnSpeed, btnSleep;
    private View centerControls;
    private ImageButton btnLock;
    private View topBar;
    private View controlsBar;
    private View tapOverlay;
    private VLCVideoLayout videoLayout;
    private boolean seekedToResume = false;
    private boolean userSeeking = false;
    private boolean controlsVisible = true;
    /** True while the user pressed pause themselves (not a track switch). */
    private boolean userPaused = false;
    /** 4.1: skip forward / back step from Settings (default 10 s). */
    private long seekStepMs = 10_000L;
    /** 4.1: while paused, where the last skip went — libVLC's
     *  getTime() can lag behind a paused seek, so repeated taps add up
     *  from here instead. -1 = none (playing). */
    private long pausedSeekTarget = -1;
    /** 4.1: a muted 0.2 s play to make libVLC draw the new frame after
     *  a seek while paused; ends paused again (endSeekPreview). */
    private boolean seekPreview = false;
    private int previewVolume = 100;
    /** Seek coalescing: rapid repeated seeks (double-tap mashing,
     *  D-pad repeat) over SMB used to queue a setTime per tap in
     *  libVLC — slow, inconsistent, occasionally crashing. The
     *  first seek goes out at once; repeats inside the window
     *  collapse into ONE seek to the final target. */
    private long pendingSeekTarget = -1;
    private boolean pendingSeekPreview = false;
    private long lastSeekIssuedAt = 0;
    private final Runnable coalescedSeek = new Runnable() {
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
    private boolean backgroundPaused = false;
    /** Exact position captured in onPause, before pausing (a pending
     *  coalesced seek or paused-seek target wins over getTime(),
     *  which lags both). -1 = none. */
    private long returnPositionMs = -1;
    /** Retained frozen frame (PixelCopy of the video surface, taken
     *  in onPause after pausing) shown over the recreated surface on
     *  return so there is no black gap while the muted preview
     *  redraws the real frame underneath. Null when capture was
     *  unavailable (API < 26, surface already gone, all-black/
     *  transparent capture) — the preview redraw is the fallback. */
    private ImageView returnFrameView;
    private Bitmap returnFrame = null;
    /** Bumped whenever the retained frame is invalidated (seek,
     *  aspect, new item, error, end, manual play, destroy) so a late
     *  PixelCopy callback can never resurrect a stale frame. */
    private int returnFrameGeneration = 0;
    /** The muted preview for this return has been issued once. */
    private boolean returnRedrawDone = false;
    private int returnRedrawAttempts = 0;
    /** The running seek preview is the return redraw (its end hides
     *  the retained-frame overlay, once the real frame is up). */
    private boolean returnPreviewActive = false;
    /** startPlayback was asked for while backgrounded for a NEW item
     *  (onNewIntent / deferred first start): run it on return. An
     *  error retry is NOT deferred this way (see pendingErrorRetry)
     *  — that would be a surprise auto-resume. */
    private boolean pendingStart = false;
    /** Playback errored while backgrounded: no dialog, no retry
     *  until the user presses Play, which then retries once. */
    private boolean pendingErrorRetry = false;
    private String pendingErrorMessage = null;
    /** Video surface we already observe for surfaceCreated retries. */
    private SurfaceView observedSurface = null;
    private final SurfaceHolder.Callback surfaceCallback = new SurfaceHolder.Callback() {
        @Override public void surfaceCreated(SurfaceHolder holder) {
            // The recreated surface exists NOW — redraw at once
            // instead of waiting for a timed retry.
            if (!backgrounded && backgroundPaused) {
                returnRedrawAttempts = 0;
                handler.post(redrawAfterReturn);
            }
        }
        @Override public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {
            if (!backgrounded && backgroundPaused && !returnRedrawDone && w > 0 && h > 0) {
                handler.post(redrawAfterReturn);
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
    private final Runnable trackSwitchResume = new Runnable() {
        @Override public void run() {
            if (trackSwitching && player != null && !player.isPlaying()
                    && !userPaused && !backgroundPaused && !backgrounded
                    && !isFinishing() && !isDestroyed()) {
                try { player.play(); } catch (Exception ignored) {}
            }
            trackSwitching = false;
        }
    };
    private int hideReturnFrameGeneration = -1;
    private final Runnable hideReturnFrameRunnable = new Runnable() {
        @Override public void run() {
            // Only the frame generation the preview was for may hide.
            if (hideReturnFrameGeneration == returnFrameGeneration) clearReturnFrame();
        }
    };
    /** True in the seconds after an audio/subtitle track change — the
     *  window in which libVLC may briefly report Paused. */
    private boolean trackSwitching = false;
    /** Controls locked from the "..." menu (Lock). */
    private boolean locked = false;
    /** Repeat-one mode from the "..." menu. */
    private boolean repeatOne = false;
    /** Playback speed, 1.0 = normal. */
    private float playbackRate = 1.0f;
    /** Sleep-timer stop callback, if one is armed. */
    private Runnable sleepRunnable = null;
    /** Aspect cycle: Fit (best fit, no stretch) -> Fill -> 16:9. Default Fit. */
    private static final MediaPlayer.ScaleType[] ASPECTS = {
            MediaPlayer.ScaleType.SURFACE_BEST_FIT,
            MediaPlayer.ScaleType.SURFACE_FILL,
            MediaPlayer.ScaleType.SURFACE_16_9
    };
    private static final int[] ASPECT_LABELS = {
            R.string.player_aspect_fit, R.string.player_aspect_fill, R.string.player_aspect_16_9};
    private int aspectIndex = 0;

    private final Runnable hideControlsRunnable = new Runnable() {
        @Override public void run() { hideControls(); }
    };

    private final Runnable hideChipRunnable = new Runnable() {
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
    private final Runnable updater = new Runnable() {
        @Override public void run() {
            updateProgressUi();
            handler.postDelayed(this, 500);
        }
    };

    private long lastShownSecond = -1;
    private long lastShownLength = -1;

    /** Drive seek bar + time labels from the player's real position
     *  (or the pending/paused-seek target, which libVLC's getTime
     *  lags behind). Never fights the user's thumb. */
    private void updateProgressUi() {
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
                if (tvTimeCurrent != null) tvTimeCurrent.setText(fmt(t));
                // 4.1: time LEFT, like the design ("-16:52").
                if (tvTimeTotal != null) tvTimeTotal.setText("-" + fmt(Math.max(0, len - t)));
            }
        } catch (Exception ignored) {}
    }

    /** v2.5.5: 30 s history auto-save, ported from TV 2.5.3 —
     *  savePosition() used to run only on events (pause, leave,
     *  finish, sleep timer, destroy) — a crash mid-play lost
     *  everything since the last event. This re-posts itself
     *  every 30 s and saves only while actually playing (never
     *  while paused). Reuses savePosition(), so the history-enabled
     *  setting and the watched rule are unchanged. No TV gate
     *  here: this IS the phone tree (TV 2.5.3 gated on
     *  TvUtil.isTelevision). Removed in onDestroy. */
    private static final long AUTO_SAVE_INTERVAL_MS = 30_000L;
    private final Runnable autoSaveRunnable = new Runnable() {
        @Override public void run() {
            if (!backgrounded && player != null && player.isPlaying()) savePosition();
            handler.postDelayed(this, AUTO_SAVE_INTERVAL_MS);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        // Dimm keeps the black player surface, but its chrome accents
        // (seek, selected track, dialogs) use coral instead of blue.
        // Theme must be chosen before super.onCreate()/inflation.
        if (Themes.DIMM.equals(new Prefs(this).theme())) {
            setTheme(R.style.Theme_NexPlayer_Player_Dimm);
        }
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        // v8: orientation comes from Settings (landscape default,
        // automatic, portrait) — see applyOrientation(). The manifest
        // already declares landscape; this is the runtime side of it.
        applyOrientation();
        // Notch: let the video draw into the display cutout area
        // (Fit/Fill used to stop at the cutout edge, leaving a black
        // bar). Controls stay clear of it via layoutForScreen's
        // cutout-inset padding.
        applyCutoutMode();
        setContentView(R.layout.activity_player);
        playerRoot = findViewById(R.id.playerRoot);
        portraitCover = findViewById(R.id.vPortraitCover);
        // v15: if the window is still portrait at launch and landscape
        // is required, cover the layout NOW — before the first frame
        // draws — so the user never sees the portrait box. The cover
        // lifts when the window actually turns landscape (see
        // onConfigurationChanged / maybeStartPlayback).
        if (portraitCover != null && "landscape".equals(videoOrientation())
                && getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT) {
            portraitCover.setVisibility(View.VISIBLE);
        }
        // Immersive fullscreen for the whole session — the system bars
        // are never shown again in this activity (see hideSystemUi).
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        // Internal launch (extras) or external Open-with
        // (ACTION_VIEW + content/file URI) — see applyIntentExtras.
        // No first-run/welcome gate here: a direct external open
        // plays straight away, exactly like an internal one.
        applyIntentExtras(getIntent());
        history = new HistoryStore(this);
        folderSubs = new FolderSubtitlePrefs(this);
        folderAudio = new FolderAudioPrefs(this);
        trackPrefs = new TrackPrefs(this);

        updateHeaderUi(getIntent());
        seekBar = findViewById(R.id.seekBar);
        if (seekBar != null && Themes.DIMM.equals(prefs.theme())) {
            seekBar.setProgressDrawable(androidx.core.content.ContextCompat.getDrawable(
                    this, R.drawable.player_seek_progress_dimm));
            seekBar.setThumb(androidx.core.content.ContextCompat.getDrawable(
                    this, R.drawable.player_seek_thumb_dimm));
        }
        tvTimeCurrent = findViewById(R.id.tvTimeCurrent);
        tvTimeTotal = findViewById(R.id.tvTimeTotal);
        tvAspectLabel = findViewById(R.id.btnAspect);
        tvCenterChip = findViewById(R.id.tvCenterChip);
        btnPlayPause = findViewById(R.id.btnPlayPause);
        btnAspect = findViewById(R.id.btnAspect);
        btnLock = findViewById(R.id.btnLock);
        topBar = findViewById(R.id.topBar);
        controlsBar = findViewById(R.id.controls);
        centerControls = findViewById(R.id.centerControls);
        btnSpeed = findViewById(R.id.btnSpeed);
        btnSleep = findViewById(R.id.btnSleep);
        tapOverlay = findViewById(R.id.tapOverlay);
        // 4.1: keep the top bar and the bottom controls clear of the
        // camera cutout and of system bars while they show, and fit
        // the tools row to a portrait screen.
        ViewCompat.setOnApplyWindowInsetsListener(playerRoot, (v, insets) -> {
            lastInsets = insets;
            layoutForScreen();
            return insets;
        });
        layoutForScreen();
        videoLayout = findViewById(R.id.videoLayout);
        returnFrameView = findViewById(R.id.returnFrame);

        // v13: start playback only once the window is landscape
        // (or the safety timeout fires) — see maybeStartPlayback.
        // The controls below are wired regardless, so a deferred
        // start never leaves dead buttons.
        maybeStartPlayback();

        btnPlayPause.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                togglePlayPause();
                pokeControls();
            }
        });
        btnLock.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { unlock(); }
        });
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                // Live time labels while scrubbing (the seek itself
                // still happens once, on release).
                if (fromUser && player != null) {
                    long len = 0;
                    try { len = player.getLength(); } catch (Exception ignored) {}
                    tvTimeCurrent.setText(fmt(progress));
                    if (len > 0) tvTimeTotal.setText("-" + fmt(Math.max(0, len - progress)));
                    lastShownSecond = -1; // updater re-syncs after release
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { userSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                userSeeking = false;
                // Scrubbing while paused must behave like the skip
                // buttons: remember the target and redraw the frame
                // (the old bare setTime left a stale frame and the
                // bar jumped back).
                boolean paused = player == null || !player.isPlaying() || seekPreview;
                requestSeek(sb.getProgress(), paused);
                pokeControls();
            }
        });
        // One top-bar button for Audio & Subtitles: it opens the
        // two-column panel that holds both track lists.
        findViewById(R.id.btnSubtitles).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showAudioSubtitlesPanel(); pokeControls(); }
        });
        btnAspect.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { cycleAspect(); pokeControls(); }
        });
        findViewById(R.id.btnPlayerBack).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        applySeekStep();
        findViewById(R.id.btnRewind10).setOnClickListener(v -> { seekBy(-seekStepMs); pokeControls(); });
        findViewById(R.id.btnForward10).setOnClickListener(v -> { seekBy(seekStepMs); pokeControls(); });
        findViewById(R.id.btnLockTool).setOnClickListener(v -> lock());
        btnSpeed.setOnClickListener(v -> { showSpeedDialog(); pokeControls(); });
        btnSleep.setOnClickListener(v -> { showSleepTimerDialog(); pokeControls(); });
        findViewById(R.id.btnRotate).setOnClickListener(v -> { toggleRotation(); pokeControls(); });
        findViewById(R.id.btnMore).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showMoreMenu(v); pokeControls(); }
        });
        // v1-tv3 (TV only): keep the controls alive while the user
        // navigates them with the remote. The 3 s auto-hide used to fire
        // mid-navigation (and focus died with the controls), so the user
        // could never reach the far buttons. Every focus move restarts
        // the countdown, and landing on the seek bar says what Left/Right
        // will do there.
        if (TvUtil.isTelevision(this)) {
            View.OnFocusChangeListener keepAlive = new View.OnFocusChangeListener() {
                @Override public void onFocusChange(View v, boolean hasFocus) {
                    if (hasFocus) pokeControls();
                }
            };
            for (int id : new int[]{R.id.btnPlayerBack, R.id.btnSubtitles, R.id.btnMore,
                    R.id.btnRewind10, R.id.btnPlayPause, R.id.btnForward10,
                    R.id.btnLockTool, R.id.btnAspect, R.id.btnSpeed, R.id.btnSleep, R.id.btnRotate, R.id.btnNextEpisode}) {
                View c = findViewById(id);
                if (c != null) c.setOnFocusChangeListener(keepAlive);
            }
            seekBar.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override public void onFocusChange(View v, boolean hasFocus) {
                    if (hasFocus) {
                        pokeControls();
                        showCenterChip(getString(R.string.player_seek_keys_hint), 0, 2000);
                    }
                }
            });
        }
        // Taps are a GestureDetector, not a plain click listener.
        // Single tap toggles the controls; double-tap left third seeks
        // back 10 s, right third seeks forward 10 s, middle toggles
        // play/pause — with a "-10s (16:14)" / "+10s (16:34)" chip
        // (target time included, like VLC). Single-tap still works
        // because onSingleTapConfirmed only fires when the tap is NOT
        // part of a double-tap.
        final GestureDetector gestures = new GestureDetector(this,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override public boolean onDown(MotionEvent e) {
                        // Must return true, or the view stops delivering
                        // the rest of the gesture (double-tap would break).
                        return true;
                    }
                    @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                        if (!locked) toggleControls();
                        return true;
                    }
                    @Override public boolean onDoubleTap(MotionEvent e) {
                        if (locked) return true;
                        if (tapOverlay == null) return true;
                        float x = e.getX();
                        int w = tapOverlay.getWidth();
                        if (x < w / 3f) seekBy(-seekStepMs);
                        else if (x > 2f * w / 3f) seekBy(seekStepMs);
                        else togglePlayPause();
                        pokeControls();
                        return true;
                    }
                });
        tapOverlay.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent event) {
                return gestures.onTouchEvent(event);
            }
        });
        // The progress updater is started in onResume / stopped in
        // onPause, so it never ticks in the background.
        // v2.5.5: 30 s history auto-save, ported from TV 2.5.3 —
        // see autoSaveRunnable. Runs on the phone (no TV gate).
        handler.postDelayed(autoSaveRunnable, AUTO_SAVE_INTERVAL_MS);
        hideSystemUi();
        showControls(); // visible at first, then auto-hides after 3 s
    }

    /** True when this open came from another app (ACTION_VIEW). */
    private boolean externalOpen = false;

    /** Read the launch intent into the playback fields. Internal
     *  launches carry extras (URI, title, subtitles, SMB login,
     *  folder); an external Open-with carries ACTION_VIEW with a
     *  content:// or file:// data URI and no extras — the title
     *  then comes from the provider / path, the folder (for the
     *  per-folder track memory) from a file:// parent when there
     *  is one, and SMB options stay off. Used by onCreate and by
     *  onNewIntent (singleTop: a second open while the player is
     *  on top). */
    private void applyIntentExtras(Intent intent) {
        playUri = intent.getStringExtra(EXTRA_URI);
        title = intent.getStringExtra(EXTRA_TITLE);
        subtitleUris = intent.getStringArrayListExtra(EXTRA_SUBTITLES);
        smbUser = intent.getStringExtra(EXTRA_SMB_USER);
        smbPass = intent.getStringExtra(EXTRA_SMB_PASS);
        if (smbUser == null) smbUser = "";
        if (smbPass == null) smbPass = "";
        smbDomain = intent.getStringExtra(EXTRA_SMB_DOMAIN);
        if (smbDomain == null) smbDomain = "";
        folderUri = intent.getStringExtra(EXTRA_FOLDER_URI);
        if (folderUri == null) folderUri = "";
        // 4.1: Play from start — skip the one resume seek.
        seekedToResume = intent.getBooleanExtra(EXTRA_FROM_START, false);
        externalOpen = false;
        if ((playUri == null || playUri.isEmpty())
                && Intent.ACTION_VIEW.equals(intent.getAction())
                && intent.getData() != null) {
            Uri data = intent.getData();
            externalOpen = true;
            playUri = data.toString();
            if (title == null || title.isEmpty()) title = externalTitle(data);
            if (folderUri.isEmpty() && "file".equals(data.getScheme())
                    && data.getPath() != null) {
                File parent = new File(data.getPath()).getParentFile();
                if (parent != null) folderUri = parent.getAbsolutePath();
            }
        }
        // v9: history is keyed by the credential-stripped URI (see
        // historyKey) — the play URI itself can carry the encoded
        // userinfo (VLC's method), which must never be stored.
        historyKey = SmbClient.stripCredentials(playUri);
        // v8: playback uses the SAME SMB engine that browsed the
        // folder successfully (BrowserActivity passes lastEngine).
        // No extra -> Prefer SMB 1, except an external open, which
        // is never SMB.
        if (intent.hasExtra(EXTRA_SMB_FORCE_V1)) {
            forceSmb1 = intent.getBooleanExtra(EXTRA_SMB_FORCE_V1, true);
        } else {
            forceSmb1 = !externalOpen && prefs != null && prefs.preferSmb1();
        }
    }

    /** Display name for an external URI: the provider's
     *  DISPLAY_NAME for content://, else the last path segment. */
    private String externalTitle(Uri data) {
        if ("content".equals(data.getScheme())) {
            Cursor c = null;
            try {
                c = getContentResolver().query(data,
                        new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
                if (c != null && c.moveToFirst()) {
                    int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (i >= 0) {
                        String name = c.getString(i);
                        if (name != null && !name.isEmpty()) return name;
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (c != null) c.close();
            }
        }
        String seg = data.getLastPathSegment();
        return seg == null ? "" : seg;
    }

    /** Title, sub line and Next-episode pill for the current item.
     *  External opens have no sub line and no next episode, so
     *  both hide; Back then simply returns to the calling app. */
    private void updateHeaderUi(Intent intent) {
        ((TextView) findViewById(R.id.tvPlayerTitle)).setText(title == null ? "" : title);
        String sub = intent.getStringExtra(EXTRA_SUB_LINE);
        TextView tvSub = findViewById(R.id.tvPlayerSub);
        if (sub != null && !sub.isEmpty()) {
            tvSub.setText(sub);
            tvSub.setVisibility(View.VISIBLE);
        } else {
            tvSub.setVisibility(View.GONE);
        }
        final String nextTitle = intent.getStringExtra(EXTRA_NEXT_TITLE);
        View btnNext = findViewById(R.id.btnNextEpisode);
        if (nextTitle != null && !nextTitle.isEmpty()) {
            btnNext.setVisibility(View.VISIBLE);
            btnNext.setContentDescription(getString(R.string.player_next_episode_desc, nextTitle));
            btnNext.setOnClickListener(v -> {
                savePosition();
                PlaybackLauncher.playNextRequested = true;
                finish();
            });
        } else {
            btnNext.setVisibility(View.GONE);
            btnNext.setOnClickListener(null);
        }
    }

    /** singleTop: a second open (external Open-with, or an internal
     *  launch) while the player is on top replaces the current
     *  video in place instead of stacking a second player. The
     *  old position is saved first; all per-playback state resets
     *  so resume / preferred tracks apply to the new item. */
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent == null) return;
        boolean hasItem = intent.hasExtra(EXTRA_URI)
                || (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null);
        if (!hasItem) return;
        savePosition();
        cancelSeekPreview(true);
        handler.removeCallbacks(coalescedSeek);
        pendingSeekTarget = -1;
        pendingSeekPreview = false;
        setIntent(intent);
        applyIntentExtras(intent);
        prefTracksApplied = false;
        smbRetryDone = false;
        userPaused = false;
        backgroundPaused = false;
        returnPositionMs = -1;
        pendingErrorRetry = false;
        pendingErrorMessage = null;
        clearReturnFrame();
        handler.removeCallbacks(trackSwitchResume);
        trackSwitching = false;
        pausedSeekTarget = -1;
        lastShownSecond = -1;
        lastShownLength = -1;
        updateHeaderUi(intent);
        if (seekBar != null) seekBar.setProgress(0);
        if (tvTimeCurrent != null) tvTimeCurrent.setText(getString(R.string.player_time_zero));
        if (tvTimeTotal != null) tvTimeTotal.setText(getString(R.string.player_time_zero));
        setPlayIcon(true);
        showControls();
        if (playbackStarted) {
            startPlayback(forceSmb1, true);
        } else {
            // Still waiting for landscape — the deferred start will
            // pick up the new item.
            maybeStartPlayback();
        }
    }

    /** Let the window (and so the video) extend into the display
     *  cutout area on the short edges — landscape Fit/Fill then
     *  truly covers the notch instead of stopping beside it.
     *  Controls are padded clear of the cutout in layoutForScreen,
     *  so nothing tappable hides under it. API 28+ only. */
    private void applyCutoutMode() {
        if (Build.VERSION.SDK_INT < 28) return;
        try {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        } catch (Exception ignored) {}
    }

    // ------------------------------------------------------------ v8 engine

    /** v1.0 FINAL — VLC's device-aware deblocking default, copied from
     *  VLCOptions.getDeblocking() in the cloned vlc-android source
     *  (0–4, sanity-capped; the value is the --avcodec-skiploopfilter
     *  argument: 4 = skip all deblocking, 1 = skip non-reference
     *  frames, 3 = skip non-key frames). VLC reads its machine specs
     *  (VLCUtil.getMachineSpecs: ARM version, MIPS, max frequency,
     *  BogoMIPS, core count); this is the same decision tree over
     *  /proc/cpuinfo + Runtime.availableProcessors():
     *   - ARMv6 or MIPS -> 4
     *   - >2 cores AND (max freq >= 1200 MHz OR BogoMIPS >= 1200) -> 1
     *   - anything else, or unreadable specs -> 3 (VLC's else branch)
     *  On the TV (quad-core, >1.2 GHz) this returns 1 — VLC's
     *  own default for a fast device. Never throws: any read failure
     *  falls through to 3. */
    private static int deblockingValue() {
        try {
            String cpuinfo = "";
            try {
                java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.FileReader("/proc/cpuinfo"));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line).append('\n');
                br.close();
                cpuinfo = sb.toString().toLowerCase(java.util.Locale.US);
            } catch (Exception ignored) {}
            if (cpuinfo.contains("armv6") || cpuinfo.contains("mips")) return 4;
            int cores = Runtime.getRuntime().availableProcessors();
            double maxMhz = 0;
            try {
                java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.FileReader(
                        "/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq"));
                String v = br.readLine();
                br.close();
                if (v != null) maxMhz = Double.parseDouble(v.trim()) / 1000.0;
            } catch (Exception ignored) {}
            if (maxMhz <= 0) {
                // Fall back to the largest "cpu MHz" line in /proc/cpuinfo.
                for (String line : cpuinfo.split("\n")) {
                    if (line.contains("cpu mhz")) {
                        try {
                            double mhz = Double.parseDouble(
                                    line.substring(line.indexOf(':') + 1).trim());
                            if (mhz > maxMhz) maxMhz = mhz;
                        } catch (Exception ignored) {}
                    }
                }
            }
            double bogo = 0;
            for (String line : cpuinfo.split("\n")) {
                if (line.contains("bogomips")) {
                    try {
                        double b = Double.parseDouble(
                                line.substring(line.indexOf(':') + 1).trim());
                        if (b > bogo) bogo = b;
                    } catch (Exception ignored) {}
                }
            }
            if (cores > 2 && (maxMhz >= 1200 || bogo >= 1200)) return 1;
            return 3;
        } catch (Exception ignored) {
            return 3;
        }
    }

    /** Build the LibVLC options for one playback attempt. forceV1 picks
     *  the SMB engine: true = libdsm (SMB1, --smb-force-v1 — stock VLC's
     *  "Prefer SMB 1"), false = libsmb2 (SMB2/3). */
    private ArrayList<String> buildOptions(boolean forceV1) {
        ArrayList<String> options = new ArrayList<>();
        String hw = prefs.hwAccel();
        if ("full".equals(hw) || "decoding".equals(hw)) {
            options.add("--avcodec-hw=any");
        } else if ("disabled".equals(hw)) {
            options.add("--avcodec-hw=none");
        }
        // v7: AudioTrack is the default now (Prefs.audioOut); OpenSL ES
        // is still selectable in Settings for anyone who wants it.
        if ("opensles".equals(prefs.audioOut())) {
            options.add("--aout=opensles");
        } else {
            options.add("--aout=audiotrack");
        }
        // v1.0 FINAL — VLC's avcodec/audio options (VLCOptions.kt
        // libOptions in the cloned vlc-android source). All verified
        // REGISTERED in the libvlc 3.6.5 AAR before adding (v8 lesson):
        // each name occurs in libvlc.so (arm64-v8a, from the built APK):
        // avcodec-skiploopfilter x1, avcodec-skip-frame x1,
        // avcodec-skip-idct x1, audio-time-stretch x1, audio-resampler
        // x2, soxr present. VLC passes the skiploopfilter / skip-frame
        // / skip-idct values as SEPARATE argv elements after the option
        // name — same form here. Frame skip stays OFF (0/0, VLC's
        // default when its frame-skip pref is off): skipping frames
        // would trade picture for CPU on a 4K TV that does not need it.
        options.add("--avcodec-skiploopfilter");
        options.add(String.valueOf(deblockingValue()));
        options.add("--avcodec-skip-frame");
        options.add("0");
        options.add("--avcodec-skip-idct");
        options.add("0");
        options.add("--audio-time-stretch");
        options.add("--audio-resampler");
        options.add("soxr");
        // v8: playback caching is max(5000, pref) — the 5000 ms floor
        // from v7 stays (router USB-disk SMB reads are bursty), and a
        // larger Settings value is honoured.
        options.add("--network-caching=" + Math.max(5000, prefs.networkCachingMs()));
        options.add("--file-caching=3000");
        options.add("--no-video-title-show");
        // SMB credentials go to libVLC ONLY as options, raw and never
        // URL-encoded (v5 auth fix). The media URI below is stripped
        // of any userinfo, so a password with special characters can
        // no longer be mangled by URL parsing on its way to libsmb2/libdsm.
        if (!smbUser.isEmpty()) {
            options.add("--smb-user=" + smbUser);
            options.add("--smb-pwd=" + smbPass);
        }
        // v8 SMB1: --smb-force-v1 switches libVLC's SMB access to the
        // libdsm (SMB1) module. Playback must use the same engine that
        // browsed the folder successfully (forceSmb1, from the browser's
        // lastEngine or Prefer SMB 1).
        if (forceV1) options.add("--smb-force-v1");
        // v9 subtitle style — VLC's EXACT forms (VLCOptions.kt in the
        // cloned vlc-android source + subtitles_size_values in
        // arrays.xml: 40/32/25/19/16/13/10, default 16 = normal;
        // smaller number = BIGGER text). v8 passed 1/2/3 — far outside
        // VLC's own UI values — and "--freetype-bold=0", a form VLC
        // never passes (it passes the bare --freetype-bold flag only
        // when bold is on). One of those two was the prime suspect for
        // v8's "can't create LibVLC instance" (libvlc_new returns NULL
        // on a malformed/out-of-range option). Now exactly VLC's forms:
        // Small=19, Medium=16, Large=13; bold as a bare flag, or omitted.
        int relSize = "small".equals(prefs.subSize()) ? 19 : "large".equals(prefs.subSize()) ? 13 : 16;
        options.add("--freetype-rel-fontsize=" + relSize);
        if (prefs.subBold()) options.add("--freetype-bold");
        // v9: the SMB domain that browsed this folder successfully
        // (WORKGROUP or the server hostname), if any. Unlike
        // --smb-user/--smb-pwd, --smb-domain IS a registered option in
        // this AAR ("SMB domain" description exists in libvlc.so).
        if (smbDomain != null && !smbDomain.isEmpty()) {
            options.add("--smb-domain=" + smbDomain);
        }
        // v8 advanced: free-text custom libVLC options from Settings,
        // one per line, appended verbatim.
        String custom = prefs.customVlcOptions();
        if (custom != null && !custom.trim().isEmpty()) {
            for (String line : custom.split("\n")) {
                String opt = line.trim();
                // v9: a garbage line must never reach libvlc_new — only
                // lines that start with "-" are options.
                if (!opt.isEmpty() && opt.startsWith("-")) options.add(opt);
            }
        }
        // v8 advanced: verbose/debug logs to a file in the cache dir.
        if (prefs.verboseLogs()) {
            options.add("--verbose=2");
            options.add("--logfile=" + new File(getCacheDir(), "vlc.log").getAbsolutePath());
        }
        return options;
    }

    /** v9 MINIMAL option set — the known-good v7 set, used as the
     *  fallback when the full option set fails to create a LibVLC
     *  instance (v8 regression: "can't create LibVLC instance" on
     *  every local file). NO smb-force-v1, NO freetype options, NO
     *  custom options, NO verbose/logfile. --smb-user/--smb-pwd only
     *  when a username is set (v7 passed these and worked). v1.0 FINAL:
     *  the new VLC avcodec/audio options are deliberately NOT in the
     *  minimal set either — if the full set is ever rejected, the
     *  retry is the proven v7 set, unchanged. */
    private ArrayList<String> buildMinimalOptions() {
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
        return options;
    }

    /** v9: create the LibVLC engine with the full option set; if
     *  libvlc_new rejects it (v8: "can't create LibVLC instance"),
     *  retry ONCE with the minimal known-good v7 set before giving
     *  up. Returns null only if BOTH fail — the caller then shows
     *  the ACTUAL exception message, not a generic string. */
    private LibVLC createLibVLC(boolean forceV1) {
        libVlcError = null;
        try {
            return new LibVLC(this, buildOptions(forceV1));
        } catch (Exception full) {
            libVlcError = full.getMessage();
            try {
                return new LibVLC(this, buildMinimalOptions());
            } catch (Exception minimal) {
                libVlcError = minimal.getMessage();
                return null;
            }
        }
    }

    /** (Re)create the VLC engine + player and start playback. Used once
     *  from onCreate and once more by the EncounteredError retry, which
     *  rebuilds with the OTHER SMB mode. Returns false if the engine
     *  could not start at all (error dialog already shown). */
    private boolean startPlayback(boolean forceV1, boolean deferIfBackgrounded) {
        if (isFinishing() || isDestroyed()) return false;
        if (backgrounded) {
            // Never start (or restart) playback in the background.
            // A new item the user just opened may start on return;
            // an error retry waits for a manual Play press instead.
            if (deferIfBackgrounded) {
                pendingStart = true;
            } else {
                pendingErrorRetry = true;
                backgroundPaused = true;
                setPlayIcon(false);
            }
            return false;
        }
        pendingStart = false;
        pendingErrorRetry = false;
        backgroundPaused = false;
        returnPositionMs = -1;
        clearReturnFrame();
        handler.removeCallbacks(trackSwitchResume);
        trackSwitching = false;
        if (playUri == null || playUri.isEmpty()) {
            showErrorDialog(getString(R.string.player_error_no_video));
            return false;
        }
        cancelSeekPreview(true);
        handler.removeCallbacks(coalescedSeek);
        pendingSeekTarget = -1;
        pendingSeekPreview = false;
        if (player != null) {
            try { player.setEventListener(null); } catch (Exception ignored) {}
            try { player.detachViews(); } catch (Exception ignored) {}
            try { player.stop(); } catch (Exception ignored) {}
            try { player.release(); } catch (Exception ignored) {}
            player = null;
        }
        closeExternalPfd();
        if (libVLC != null) {
            try { libVLC.release(); } catch (Exception ignored) {}
            libVLC = null;
        }
        // v9: safe construction — full option set first, minimal
        // known-good v7 set as the fallback. Only if BOTH fail is the
        // error shown, with the ACTUAL exception message.
        libVLC = createLibVLC(forceV1);
        if (libVLC == null) {
            showErrorDialog(getString(R.string.player_error_engine,
                    libVlcError == null ? getString(R.string.player_error_unknown) : libVlcError));
            return false;
        }
        player = new MediaPlayer(libVLC);
        if (videoLayout != null) videoLayout.setKeepScreenOn(true);
        // attachViews(videoLayout, DisplayManager, subtitles, textureView).
        // The 2nd arg is a DisplayManager, NOT a subtitle view — VideoHelper
        // creates its OWN video and subtitle SurfaceViews inside the
        // VLCVideoLayout and wires them via IVLCVout itself. (true, false)
        // = subtitle surface + SurfaceView video (hardware overlay plane),
        // exactly like stock VLC; (true, true) would be TextureView (GPU
        // composition) — do NOT use it. Do NOT add another surface or call
        // setSubtitlesView — that was the v6 redundant-surface bug.
        player.attachViews(videoLayout, null, true, false);
        observeVideoSurface();
        try {
            player.setVideoScale(MediaPlayer.ScaleType.SURFACE_BEST_FIT);
        } catch (Exception ignored) {}

        player.setEventListener(new MediaPlayer.EventListener() {
            @Override public void onEvent(MediaPlayer.Event event) {
                switch (event.type) {
                    case MediaPlayer.Event.Playing:
                        // 4.1: the paused-seek preview plays for 0.2 s —
                        // keep showing Play, and keep the seek target.
                        if (seekPreview) break;
                        // Playback (re)started while backgrounded, or
                        // after a background pause without the user
                        // pressing Play (track-switch resume, repeat,
                        // stray native restart): pause it again at
                        // once. Manual Play clears backgroundPaused
                        // BEFORE calling play(), so it passes here.
                        if ((backgrounded || backgroundPaused) && player != null) {
                            backgroundPaused = true;
                            if (returnPositionMs < 0) {
                                try { returnPositionMs = player.getTime(); }
                                catch (Exception ignored) {}
                            }
                            try { player.pause(); } catch (Exception ignored) {}
                            setPlayIcon(false);
                            break;
                        }
                        clearReturnFrame();
                        returnPositionMs = -1;
                        pausedSeekTarget = -1;
                        setPlayIcon(true);
                        // 4.1.3: resume position + track language were
                        // preselected via media options BEFORE play
                        // (:start-time / :audio-language /
                        // :sub-language), so playback begins at the
                        // resume point on the right tracks — no
                        // post-start seek, no decoder restart. This
                        // once-per-playback check only switches a
                        // track if the exact remembered track is not
                        // already current, and only seeks if the core
                        // plainly ignored :start-time.
                        if (!prefTracksApplied) applyPreferredTracks();
                        if (!seekedToResume) {
                            // No :start-time was set (should not
                            // happen — startPlayback always resolves
                            // the resume position): old behaviour.
                            seekedToResume = true;
                            long resume = history.resumePosition(historyKey);
                            if (resume > 0) safeSetTime(resume);
                        } else if (pendingResumeMs > 3000) {
                            long t = -1;
                            try { t = player.getTime(); } catch (Exception ignored) {}
                            // Started at ~0 despite :start-time: the
                            // option was ignored for this source, so
                            // seek once. A keyframe landing a few
                            // seconds before the target is NOT this
                            // (t would be well past 1.5 s) and is left
                            // alone — no jitter re-seek.
                            if (t >= 0 && t < 1500) safeSetTime(pendingResumeMs);
                        }
                        pendingResumeMs = 0;
                        // Unmute only now: exact tracks + position
                        // are settled, so the first audible frames
                        // are the right track at the right place.
                        restoreStartupVolume();
                        break;
                    case MediaPlayer.Event.Paused:
                        setPlayIcon(false);
                        // v7: libVLC can briefly report Paused right after
                        // an audio/subtitle track change even though the
                        // user never pressed pause. If a track switch is
                        // in progress and the user did not pause
                        // themselves, resume once after 300 ms. That is
                        // the ONLY auto-resume here — the v6 watchdog's
                        // +150 ms seek nudge is deleted (it caused a
                        // visible frame skip), and nothing runs during
                        // normal playback.
                        if (trackSwitching && !userPaused && !backgroundPaused
                                && !backgrounded && !isFinishing() && player != null) {
                            handler.removeCallbacks(trackSwitchResume);
                            handler.postDelayed(trackSwitchResume, 300);
                        } else {
                            trackSwitching = false;
                        }
                        break;
                    case MediaPlayer.Event.Stopped:
                        setPlayIcon(false);
                        break;
                    case MediaPlayer.Event.EndReached:
                        // A paused-seek preview must never finish the
                        // player or trigger repeat-one (seeking to
                        // the last moment used to do both). End the
                        // preview paused, volume restored, on the
                        // seek target instead.
                        if (seekPreview) {
                            cancelSeekPreview(true);
                            if (pausedSeekTarget >= 0) safeSetTime(clampPausedTarget(pausedSeekTarget));
                            setPlayIcon(false);
                            break;
                        }
                        // Ended while backgrounded / background-paused
                        // / finishing: never finish, repeat or advance
                        // unseen. Stay paused at the end; Play is the
                        // user's call.
                        if (backgrounded || backgroundPaused || isFinishing() || isDestroyed()) {
                            savePosition();
                            if (!isFinishing() && !isDestroyed()) {
                                backgroundPaused = true;
                                clearReturnFrame();
                                try {
                                    long len = player != null ? player.getLength() : -1;
                                    if (len > 0) returnPositionMs = len;
                                } catch (Exception ignored) {}
                                setPlayIcon(false);
                                updateProgressUi();
                            }
                            break;
                        }
                        clearReturnFrame();
                        returnPositionMs = -1;
                        savePosition();
                        if (repeatOne && player != null && !backgrounded && !backgroundPaused) {
                            // Repeat one: replay the same file from the start.
                            try {
                                safeSetTime(0);
                                player.play();
                            } catch (Exception ignored) { finish(); }
                        } else {
                            finish();
                        }
                        break;
                    case MediaPlayer.Event.EncounteredError:
                        // v8/v9: one retry with the OTHER SMB mode before
                        // giving up. If playback was tried over SMB1 and
                        // errored, the server may really want SMB2/3 —
                        // and vice versa. Only for SMB URIs, only once.
                        // v9: startPlayback() itself rebuilds the engine
                        // with the safe construction (full set, then
                        // minimal set), so this retry reuses it.
                        if (isFinishing() || isDestroyed()) break;
                        clearReturnFrame();
                        if (!smbRetryDone && playUri != null && playUri.startsWith("smb://")) {
                            smbRetryDone = true;
                            forceSmb1 = !forceSmb1;
                            seekedToResume = false;
                            prefTracksApplied = false;
                            // Backgrounded: startPlayback defers this
                            // to a manual Play press (no surprise
                            // restart, no dialog in the background).
                            startPlayback(forceSmb1, false);
                        } else if (backgrounded) {
                            pendingErrorMessage = getString(R.string.player_error_playback);
                            backgroundPaused = true;
                            setPlayIcon(false);
                        } else {
                            showErrorDialog(getString(R.string.player_error_playback));
                        }
                        break;
                    case MediaPlayer.Event.TimeChanged:
                    case MediaPlayer.Event.PositionChanged:
                    case MediaPlayer.Event.LengthChanged:
                        // Keep the bar/labels honest between updater
                        // ticks (and right after a seek lands).
                        updateProgressUi();
                        break;
                }
            }
        });

        // v9: credentials travel IN the URI now (VLC's method — URL
        // userinfo, RFC 3986 percent-encoded by SmbClient.playUri),
        // PLUS the --smb-user/--smb-pwd options. Do NOT strip the
        // userinfo here any more.
        Uri mediaUri = toUri(playUri);
        Media media = createMedia(mediaUri);
        // v1.0 FINAL — per-media hardware decoding, exactly like VLC's
        // VLCOptions.setMediaOptions(): Full/Decoding ->
        // setHWDecoderEnabled(true, true); Disabled -> (false, false);
        // "auto" -> NO call (VLC leaves the defaults). Decoding-only
        // also adds VLC's exact media options :no-mediacodec-dr and
        // :no-omxil-dr. Media.setHWDecoderEnabled exists in the
        // libvlc 3.6.5 Java API (verified with javap on the AAR's
        // classes.jar), and "mediacodec-dr"/"omxil-dr" both occur in
        // libvlc.so, so these are registered in this engine. This is
        // in ADDITION to the global --avcodec-hw option, not a
        // replacement — same as VLC, which passes both.
        try {
            String hwMode = prefs.hwAccel();
            if ("disabled".equals(hwMode)) {
                media.setHWDecoderEnabled(false, false);
            } else if ("full".equals(hwMode) || "decoding".equals(hwMode)) {
                media.setHWDecoderEnabled(true, true);
                if ("decoding".equals(hwMode)) {
                    media.addOption(":no-mediacodec-dr");
                    media.addOption(":no-omxil-dr");
                }
            }
        } catch (Exception ignored) {}
        // v7: attach ONLY the subtitle URIs BrowserActivity passed in
        // (it already listed the folder). No extras -> no external
        // subtitles; embedded tracks still work. NEVER list a folder
        // over the network here — that blocked the UI thread at
        // playback start in v6.
        attachPassedSubtitles(media, subtitleUris);
        // 4.1.3 start/resume jitter fix: hand libVLC the resume
        // position and the preferred track languages as MEDIA
        // OPTIONS, before play — the same :start-time form stock VLC
        // uses (PlaybackController). Playback then begins AT the
        // resume point with the right-language tracks selected by
        // the core's own es selection, instead of starting the
        // default track at 0:00 and blipping through a post-start
        // track switch + seek (decoder restart, ms of missing
        // audio). "Play from start" (seekedToResume already true)
        // and no saved position both mean: no option, start at 0.
        pendingResumeMs = 0;
        if (!seekedToResume) {
            long resume = 0;
            try {
                if (history != null) resume = history.resumePosition(historyKey);
            } catch (Exception ignored) {}
            seekedToResume = true;
            if (resume > 0) {
                pendingResumeMs = resume;
                // Decimal seconds; an integer-typed parse would
                // still land on the whole second, never fail.
                media.addOption(":start-time=" + String.format(
                        java.util.Locale.US, "%.3f", resume / 1000.0));
                // Show the resume time at once instead of flashing
                // 0:00 until the first progress tick.
                if (tvTimeCurrent != null) tvTimeCurrent.setText(fmt(resume));
            }
        }
        boolean muteForExactAudio = addTrackPreselectOptions(media);
        player.setMedia(media);
        media.release();
        // A remembered audio pick can only be preselected by
        // LANGUAGE (exact track IDs/names exist only once playback
        // starts — see addTrackPreselectOptions), so when one is in
        // force, start muted and let the first Playing event unmute
        // after the exact-name check. No black screen, no delay:
        // video starts immediately, only a possible wrong-track
        // blip is silenced.
        startupMuted = false;
        if (muteForExactAudio) {
            try {
                int v = player.getVolume();
                startupVolume = v >= 0 ? v : 100;
                if (startupVolume != 0) player.setVolume(0);
                startupMuted = true;
            } catch (Exception ignored) {
                startupMuted = false;
            }
        }
        player.play();
        return true;
    }

    /** Build the libVLC Media for this item. content:// (external
     *  Open-with) goes through a ContentResolver file descriptor —
     *  Media(Uri) would hand the core a location it cannot open.
     *  Everything else (local path, file://, smb://) keeps the
     *  exact URI path used before. */
    private Media createMedia(Uri mediaUri) {
        if (mediaUri != null && "content".equals(mediaUri.getScheme())) {
            try {
                externalPfd = getContentResolver().openFileDescriptor(mediaUri, "r");
                if (externalPfd != null) {
                    return new Media(libVLC, externalPfd.getFileDescriptor());
                }
            } catch (Exception e) {
                NexLog.survived("open external content uri", e);
                closeExternalPfd();
            }
        }
        return new Media(libVLC, mediaUri);
    }

    private void closeExternalPfd() {
        if (externalPfd != null) {
            try { externalPfd.close(); } catch (Exception ignored) {}
            externalPfd = null;
        }
    }

    // ------------------------------------------------------------ 4.1 screen fit

    private WindowInsetsCompat lastInsets;

    /** Pad the top bar and the bottom controls by the cutout / visible
     *  system bars, and in portrait tighten the tools row so all of it
     *  fits: smaller side padding, Next episode as an icon-only pill. */
    private void layoutForScreen() {
        if (topBar == null || controlsBar == null) return;
        boolean portrait = getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_PORTRAIT && !landscapeFallbackApplied;
        int l = 0, t = 0, r = 0, b = 0;
        if (lastInsets != null && !landscapeFallbackApplied) {
            Insets cut = lastInsets.getInsets(WindowInsetsCompat.Type.displayCutout());
            Insets bars = lastInsets.getInsets(WindowInsetsCompat.Type.systemBars());
            l = Math.max(cut.left, bars.left);
            t = Math.max(cut.top, bars.top);
            r = Math.max(cut.right, bars.right);
            b = Math.max(cut.bottom, bars.bottom);
        }
        int side = dpx(portrait ? 8 : 16);
        topBar.setPadding(side + l, dpx(12) + t, side + r, topBar.getPaddingBottom());
        int cSide = dpx(portrait ? 12 : 24);
        controlsBar.setPadding(cSide + l, controlsBar.getPaddingTop(), cSide + r, dpx(14) + b);
        int toolPad = dpx(portrait ? 6 : 9);
        for (int id : new int[]{R.id.btnLockTool, R.id.btnAspect, R.id.btnSpeed, R.id.btnSleep, R.id.btnRotate}) {
            View tool = findViewById(id);
            if (tool != null) tool.setPadding(toolPad, tool.getPaddingTop(), toolPad, tool.getPaddingBottom());
        }
        TextView next = findViewById(R.id.btnNextEpisode);
        if (next != null) {
            next.setText(portrait ? "" : getString(R.string.player_next_episode));
            next.setCompoundDrawablePadding(portrait ? 0 : dpx(6));
            next.setPadding(dpx(portrait ? 10 : 12), 0, dpx(portrait ? 10 : 14), 0);
        }
    }

    private int dpx(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // ------------------------------------------------------------ v8 orientation

    /** Apply the Settings video orientation: "landscape" = force landscape
     *  (default, current behaviour), "automatic" = sensor, "portrait" =
     *  force portrait. Called in onCreate AND onResume. */
    /** 4.1: the Rotate button's choice for this video only
     *  ("landscape" / "portrait"); null = follow Settings. */
    private String orientationOverride = null;

    /** The orientation in force: the Rotate button's, else Settings'. */
    private String videoOrientation() {
        if (orientationOverride != null) return orientationOverride;
        return prefs == null ? "landscape" : prefs.videoOrientation();
    }

    /** 4.1: Rotate (tools row) — flip between landscape and portrait
     *  for this video. Settings stay as they are. */
    private void toggleRotation() {
        // The in-app landscape fallback (system ignored the request)
        // looks landscape too, though the window is portrait.
        boolean nowLandscape = landscapeFallbackApplied
                || getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        orientationOverride = nowLandscape ? "portrait" : "landscape";
        // Either way, undo the in-app rotation: portrait wants none, and
        // landscape is asked of the system again (the fallback can re-run).
        clearLandscapeFallback();
        applyOrientation();
        showCenterChip(getString(nowLandscape ? R.string.player_portrait : R.string.player_landscape), 0, 1000);
        // Rotation lock / OEM quirk: if the system doesn't turn to
        // landscape, rotate in-app (checkLandscapeFallback re-checks).
        if (!nowLandscape) handler.postDelayed(this::checkLandscapeFallback, 1500);
    }

    private void applyOrientation() {
        if (prefs == null) return;
        try {
            String o = videoOrientation();
            if ("automatic".equals(o)) {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR);
            } else if ("portrait".equals(o)) {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            } else {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
            }
        } catch (Exception ignored) {}
    }

    /** v15: start playback only once the window is actually
     *  landscape. applyOrientation() requests landscape in onCreate,
     *  but the system rotation lands ~1 s later — and startPlayback()
     *  used to attach the surface immediately, so the first second of
     *  video rendered as a small centred box in a portrait window.
     *  v13 deferred the start but its 1000 ms safety net fired
     *  BEFORE the rotation landed, so playback still started in
     *  portrait — and the separate 500 ms onResume fallback could
     *  rotate the root in-app while the system rotation was still
     *  in flight, flashing the layout with a vertical filename.
     *  Now: NEVER start while portrait. Wait for
     *  onConfigurationChanged (the black portrait cover hides the
     *  layout meanwhile). If the system rotation never lands
     *  (rotation lock, OEM quirk), the safety net applies the in-app
     *  rotation FIRST, then lifts the cover and starts playback — so
     *  playback can never stall forever, and it can never start in
     *  portrait either. */
    private boolean deferredStartWaited = false;
    private void maybeStartPlayback() {
        if (playbackStarted || isFinishing() || isDestroyed()) return;
        // Deferred first start must not fire in the background;
        // onResume re-runs this when the user comes back.
        if (backgrounded) return;
        handler.removeCallbacks(deferredPlaybackStart);
        boolean landscapeRequired = prefs != null && "landscape".equals(videoOrientation());
        boolean isLandscape = getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
        if (landscapeRequired && !isLandscape) {
            if (!deferredStartWaited) {
                deferredStartWaited = true;
                handler.postDelayed(deferredPlaybackStart, 2000);
                return;
            }
            // Safety net: the system never rotated — rotate in-app
            // first, then lift the cover and start.
            checkLandscapeFallback();
            hidePortraitCover();
            playbackStarted = true;
            startPlayback(forceSmb1, true);
            return;
        }
        hidePortraitCover();
        playbackStarted = true;
        startPlayback(forceSmb1, true);
    }

    /** Hide the black portrait cover — only once the window is
     *  actually landscape, or the in-app rotation has been applied. */
    private void hidePortraitCover() {
        if (portraitCover != null) portraitCover.setVisibility(View.GONE);
    }

    /** Runtime landscape fallback — the definitive belt-and-braces fix.
     *  The manifest already declares landscape and applyOrientation()
     *  requests it, and the v7 recording proved the player IS landscape
     *  on the device (the "small box" was the MIUI recorder's portrait
     *  canvas, not the app). But if the system ever IGNORES the request
     *  (rotation lock, OEM quirk), this runs 500 ms after onResume: if
     *  the setting is "landscape" and the window is STILL portrait, the
     *  player root view is rotated 90 degrees in-app, pivoted at its
     *  centre, with its width/height swapped — so the video fills the
     *  screen landscape regardless of what the system did. It only runs
     *  when the system orientation request was ignored, and only once
     *  per playback (guarded by landscapeFallbackApplied). */
    private void checkLandscapeFallback() {
        if (backgrounded || isFinishing() || isDestroyed()) return;
        if (landscapeFallbackApplied || prefs == null || playerRoot == null) return;
        if (!"landscape".equals(videoOrientation())) return;
        if (getResources().getConfiguration().orientation != Configuration.ORIENTATION_PORTRAIT) return;
        landscapeFallbackApplied = true;
        layoutForScreen();
        playerRoot.post(new Runnable() {
            @Override public void run() {
                try {
                    int w = playerRoot.getWidth();
                    int h = playerRoot.getHeight();
                    if (w <= 0 || h <= 0) return;
                    // Rotate in place around the centre, then swap the
                    // root's width/height so the rotated view fills the
                    // (portrait) window as a landscape frame.
                    playerRoot.setPivotX(w / 2f);
                    playerRoot.setPivotY(h / 2f);
                    playerRoot.setRotation(90);
                    android.view.ViewGroup.LayoutParams lp = playerRoot.getLayoutParams();
                    lp.width = h;
                    lp.height = w;
                    playerRoot.setLayoutParams(lp);
                    playerRoot.post(new Runnable() {
                        @Override public void run() {
                            playerRoot.setPivotX(playerRoot.getWidth() / 2f);
                            playerRoot.setPivotY(playerRoot.getHeight() / 2f);
                        }
                    });
                } catch (Exception ignored) {}
            }
        });
    }

    /** Undo the in-app rotation fallback (called when the system finally
     *  reports landscape — the rotated root would otherwise double-rotate). */
    private void clearLandscapeFallback() {
        if (!landscapeFallbackApplied || playerRoot == null) return;
        landscapeFallbackApplied = false;
        try {
            playerRoot.setRotation(0);
            android.view.ViewGroup.LayoutParams lp = playerRoot.getLayoutParams();
            lp.width = android.view.ViewGroup.LayoutParams.MATCH_PARENT;
            lp.height = android.view.ViewGroup.LayoutParams.MATCH_PARENT;
            playerRoot.setLayoutParams(lp);
        } catch (Exception ignored) {}
        layoutForScreen();
    }

    // ------------------------------------------------------------ v8 preferred tracks

    /** Auto-select the audio + subtitle tracks matching the preferred
     *  languages from Settings (default English), once per playback.
     *  Matches case-insensitively on the language name or code in the
     *  track name (e.g. "English", "[English]", "eng"). Falls back to
     *  the first track when nothing matches; "None/Off" disables the
     *  track. Runs on the first Playing event, before any resume seek.
     *  v4.0.2: a track the user picked for THIS file before wins over
     *  everything — the audio pick is what the old code was missing
     *  (it only ever had the global language default, so a manual
     *  audio pick was forgotten on reopen). v4.0.3: for audio the
     *  per-file pick wins over the per-FOLDER pick (same as
     *  subtitles), which wins over the global default — so an audio
     *  track picked in one episode carries forward to the next
     *  episodes in the same folder. For subtitles the
     *  per-file pick wins over the per-folder pick, which wins over
     *  the global default. A stored pick whose track is missing in
     *  this file falls through to the next level, exactly as before. */
    private void applyPreferredTracks() {
        if (player == null) return;
        prefTracksApplied = true;
        try {
            if (!applyFileAudioPref() && !applyFolderAudioPref()) {
                String audioLang = prefs.prefAudioLang();
                if ("none".equals(audioLang)) {
                    setAudioTrackIfDifferent(-1, "turn audio off");
                } else if (!currentTrackMatchesLang(true, audioLang)) {
                    // 4.1.3: :audio-language preselected a track of
                    // the preferred language already (checked above)
                    // — keep it, no switch, no decoder restart. Only
                    // when the current track is NOT that language
                    // (preselect unavailable/ignored) fall back to
                    // the first matching track, as before.
                    int id = findTrack(player.getAudioTracks(), audioLang);
                    if (id >= 0) setAudioTrackIfDifferent(id, "switch to preferred audio track");
                }
            }
            // v1.3: a subtitle track the user picked in THIS
            // folder before wins over the global language default —
            // even over "none": picking a track in a folder is an
            // explicit choice for that folder. v4.0.2: a subtitle
            // track picked for THIS FILE wins over the folder pick.
            // No stored pick (or the picked track missing in this
            // episode) -> the next level down, exactly as before.
            if (!applyFileSubPref() && !applyFolderSubtitlePref()) {
                String subLang = prefs.prefSubLang();
                if ("none".equals(subLang)) {
                    setSpuTrackIfDifferent(-1, "turn subtitles off");
                } else if (!currentTrackMatchesLang(false, subLang)) {
                    int id = findTrack(player.getSpuTracks(), subLang);
                    if (id >= 0) setSpuTrackIfDifferent(id, "switch to preferred subtitle track");
                }
            }
        } catch (Exception e) { NexLog.survived("apply preferred tracks", e); }
    }

    /** v4.0.2: apply the audio track the user picked for THIS file
     *  before (see TrackPrefs). Returns true when a stored preference
     *  existed AND was applied — including VALUE_OFF (audio stays
     *  off). Returns false when there is no preference for this file
     *  or when the stored track name is missing in this file — the
     *  caller then falls back to the preferred-language default.
     *  Matches by exact track NAME (case-insensitive, trimmed), never
     *  by index: track order/count varies between files, so an index
     *  would pick the wrong audio. */
    private boolean applyFileAudioPref() {
        if (historyKey == null || historyKey.isEmpty()) return false;
        if (trackPrefs == null) return false;
        String pref = trackPrefs.getAudio(historyKey);
        if (pref == null) return false;
        try {
            if (TrackPrefs.VALUE_OFF.equals(pref)) {
                return setAudioTrackIfDifferent(-1, "turn audio off");
            }
            int id = findTrackByName(player.getAudioTracks(), pref);
            if (id < 0) return false;
            return setAudioTrackIfDifferent(id, "switch to remembered audio track");
        } catch (Exception ignored) {
            return false;
        }
    }

    /** v4.0.3: apply the audio track the user picked in
     *  this folder before (see FolderAudioPrefs) — the mirror of
     *  applyFolderSubtitlePref. Returns true when a stored
     *  preference existed AND was applied — including VALUE_OFF
     *  (audio stays off). Returns false when there is no
     *  preference for this folder or when the stored track name
     *  is missing in this episode — the caller then falls back to
     *  the preferred-language default. Matches by exact track
     *  NAME (case-insensitive, trimmed), never by index: track
     *  order/count varies between episodes, so an index would
     *  pick the wrong audio. */
    private boolean applyFolderAudioPref() {
        if (folderUri == null || folderUri.isEmpty()) return false;
        if (folderAudio == null) return false;
        String pref = folderAudio.get(folderUri);
        if (pref == null) return false;
        try {
            if (FolderAudioPrefs.VALUE_OFF.equals(pref)) {
                return setAudioTrackIfDifferent(-1, "turn audio off");
            }
            int id = findTrackByName(player.getAudioTracks(), pref);
            if (id < 0) return false;
            return setAudioTrackIfDifferent(id, "switch to remembered audio track");
        } catch (Exception ignored) {
            return false;
        }
    }

    /** v4.0.2: apply the subtitle track the user picked for THIS
     *  file before (see TrackPrefs). Same contract as
     *  applyFileAudioPref: true when applied (including VALUE_OFF),
     *  false when there is no preference or the stored track name
     *  is missing — the caller then tries the folder preference. */
    private boolean applyFileSubPref() {
        if (historyKey == null || historyKey.isEmpty()) return false;
        if (trackPrefs == null) return false;
        String pref = trackPrefs.getSub(historyKey);
        if (pref == null) return false;
        try {
            if (TrackPrefs.VALUE_OFF.equals(pref)) {
                return setSpuTrackIfDifferent(-1, "turn subtitles off");
            }
            int id = findTrackByName(player.getSpuTracks(), pref);
            if (id < 0) return false;
            return setSpuTrackIfDifferent(id, "switch to remembered subtitle track");
        } catch (Exception ignored) {
            return false;
        }
    }

    /** v1.3: apply the subtitle track the user picked in
     *  this folder before (see FolderSubtitlePrefs). Returns true
     *  when a stored preference existed AND was applied — including
     *  VALUE_OFF (subtitles stay off). Returns false when there is
     *  no preference for this folder or when the stored track name
     *  is missing in this episode — the caller then falls back to
     *  the preferred-language default. v2.1-phone: the TV-only gate
     *  is gone — the phone applies the same memory.
     *  Matches by exact track NAME (case-insensitive, trimmed), never
     *  by index: track order/count varies between episodes, so an
     *  index would pick the wrong subtitle. */
    private boolean applyFolderSubtitlePref() {
        if (folderUri == null || folderUri.isEmpty()) return false;
        if (folderSubs == null) return false;
        String pref = folderSubs.get(folderUri);
        if (pref == null) return false;
        try {
            if (FolderSubtitlePrefs.VALUE_OFF.equals(pref)) {
                return setSpuTrackIfDifferent(-1, "turn subtitles off");
            }
            int id = findTrackByName(player.getSpuTracks(), pref);
            if (id < 0) return false;
            return setSpuTrackIfDifferent(id, "switch to remembered subtitle track");
        } catch (Exception ignored) {
            return false;
        }
    }

    /** 4.1.3: switch the audio track ONLY if it is not already the
     *  current one (id -1 = off, likewise only if not already off).
     *  setAudioTrack on the already-current track restarted the
     *  audio decoder — a brief jitter / missing decode at every
     *  start and resume. Returns true when the target is in force
     *  (already current, or the switch call succeeded), false when
     *  the switch failed, so remembered-pref callers still fall
     *  through to the next level exactly as before. trackSwitching
     *  is armed only for a real switch. */
    private boolean setAudioTrackIfDifferent(int id, String what) {
        if (player == null) return false;
        try {
            if (player.getAudioTrack() == id) return true;
        } catch (Exception ignored) {}
        trackSwitching = true;
        try {
            player.setAudioTrack(id);
            return true;
        } catch (Exception e) {
            NexLog.survived(what, e);
            return false;
        }
    }

    /** Subtitle twin of setAudioTrackIfDifferent. */
    private boolean setSpuTrackIfDifferent(int id, String what) {
        if (player == null) return false;
        try {
            if (player.getSpuTrack() == id) return true;
        } catch (Exception ignored) {}
        trackSwitching = true;
        try {
            player.setSpuTrack(id);
            return true;
        } catch (Exception e) {
            NexLog.survived(what, e);
            return false;
        }
    }

    /** 4.1.3: preselect audio/subtitle LANGUAGE via media options
     *  before play (:audio-language / :sub-language, both verified
     *  registered in this libvlc build), following the same
     *  precedence as applyPreferredTracks: per-file pick, then
     *  per-folder pick, then the global preferred language;
     *  __disabled__ / "none" preselects off via the core's "none"
     *  language (no fallback to another language) — deliberately
     *  NOT :no-audio/:no-spu, which would also block re-enabling
     *  the track from the panel later.
     *
     *  Honest limit: remembered picks are stored by track NAME, and
     *  exact track IDs/names only exist once playback starts
     *  (a pre-play parse would add network delay over SMB, and
     *  parsed track names are not the names the panel shows), so a
     *  remembered pick can only be preselected by the language in
     *  its name, when it has one. applyPreferredTracks then runs
     *  once on the first Playing event and switches ONLY if the
     *  exact remembered track is not already current — in the
     *  common case (one track of that language) nothing switches
     *  at all. Returns true when a remembered/global-off audio
     *  pick is in force and playback should start muted until
     *  that exact check has run, so a wrong-track blip is never
     *  audible. Subtitle preselection is skipped when external
     *  subtitle files are attached: their language is unknown to
     *  the core, and a language filter must never suppress the
     *  slave the user expects; the post-start check handles them
     *  exactly as before. */
    private boolean addTrackPreselectOptions(Media media) {
        boolean muteForExactAudio = false;
        try {
            String audioPref = rememberedAudioPref();
            if (audioPref != null) {
                muteForExactAudio = true;
                if (TrackPrefs.VALUE_OFF.equals(audioPref)) {
                    media.addOption(":audio-language=none");
                } else {
                    String code = languageCodeFromTrackName(audioPref);
                    if (code != null) media.addOption(":audio-language=" + code);
                }
            } else {
                String lang = prefs == null ? null : prefs.prefAudioLang();
                if ("none".equals(lang)) {
                    media.addOption(":audio-language=none");
                    muteForExactAudio = true;
                } else if (isLangCode(lang)) {
                    // Plain code: if that language is absent the
                    // core falls back to another audio track —
                    // never silence (the old post-start behaviour).
                    media.addOption(":audio-language=" + lang);
                }
            }
            if (!hasExternalSubtitles()) {
                String subPref = rememberedSubPref();
                if (subPref != null) {
                    if (TrackPrefs.VALUE_OFF.equals(subPref)) {
                        media.addOption(":sub-language=none");
                    } else {
                        String code = languageCodeFromTrackName(subPref);
                        // ",none": no fallback — a subtitle in the
                        // wrong language must not appear unasked;
                        // the post-start chain can still switch one
                        // on if a lower level wants it.
                        if (code != null) media.addOption(":sub-language=" + code + ",none");
                    }
                } else {
                    String lang = prefs == null ? null : prefs.prefSubLang();
                    if ("none".equals(lang)) {
                        media.addOption(":sub-language=none");
                    } else if (isLangCode(lang)) {
                        media.addOption(":sub-language=" + lang + ",none");
                    }
                }
            }
        } catch (Exception e) {
            NexLog.survived("preselect preferred tracks", e);
        }
        return muteForExactAudio;
    }

    /** Remembered audio pick by precedence (per-file, then
     *  per-folder): a track name, VALUE_OFF, or null. */
    private String rememberedAudioPref() {
        try {
            if (trackPrefs != null && historyKey != null && !historyKey.isEmpty()) {
                String pref = trackPrefs.getAudio(historyKey);
                if (pref != null) return pref;
            }
            if (folderAudio != null && folderUri != null && !folderUri.isEmpty()) {
                return folderAudio.get(folderUri);
            }
        } catch (Exception ignored) {}
        return null;
    }

    /** Remembered subtitle pick by precedence (per-file, then
     *  per-folder): a track name, VALUE_OFF, or null. */
    private String rememberedSubPref() {
        try {
            if (trackPrefs != null && historyKey != null && !historyKey.isEmpty()) {
                String pref = trackPrefs.getSub(historyKey);
                if (pref != null) return pref;
            }
            if (folderSubs != null && folderUri != null && !folderUri.isEmpty()) {
                return folderSubs.get(folderUri);
            }
        } catch (Exception ignored) {}
        return null;
    }

    private boolean hasExternalSubtitles() {
        if (subtitleUris == null) return false;
        for (String sub : subtitleUris) {
            if (sub != null && !sub.isEmpty()) return true;
        }
        return false;
    }

    private static boolean isLangCode(String lang) {
        return lang != null && lang.matches("[a-z]{2,3}");
    }

    /** Language code named in a remembered track name
     *  ("Track 2 - [Korean]" -> "kor", "[English]" -> "eng"), or
     *  null when the name carries no recognisable language
     *  (e.g. "Director's Commentary") — then no preselection is
     *  possible and the post-start exact-name switch does it.
     *  Earliest mention in the name wins. */
    private static String languageCodeFromTrackName(String name) {
        if (name == null) return null;
        String lower = name.toLowerCase(java.util.Locale.US);
        String[][] langs = {
                {"english", "eng"}, {"japanese", "jpn"}, {"korean", "kor"},
                {"hindi", "hin"}, {"bengali", "ben"}, {"bangla", "ben"},
                {"spanish", "spa"}, {"french", "fra"}, {"german", "deu"},
                {"italian", "ita"}, {"portuguese", "por"}, {"russian", "rus"},
                {"chinese", "zho"}, {"mandarin", "zho"}, {"cantonese", "yue"},
                {"arabic", "ara"}, {"tamil", "tam"}, {"telugu", "tel"},
                {"malayalam", "mal"}, {"kannada", "kan"}, {"marathi", "mar"},
                {"urdu", "urd"}, {"punjabi", "pan"}, {"gujarati", "guj"},
                {"thai", "tha"}, {"indonesian", "ind"}, {"turkish", "tur"},
                {"dutch", "nld"}, {"polish", "pol"}, {"vietnamese", "vie"},
                {"ukrainian", "ukr"}, {"persian", "fas"}, {"farsi", "fas"},
                {"hebrew", "heb"}, {"greek", "ell"}, {"czech", "ces"},
                {"hungarian", "hun"}, {"romanian", "ron"}, {"swedish", "swe"},
                {"norwegian", "nor"}, {"danish", "dan"}, {"finnish", "fin"},
                {"malay", "msa"},
        };
        String best = null;
        int bestIdx = Integer.MAX_VALUE;
        for (String[] lang : langs) {
            int idx = lower.indexOf(lang[0]);
            // Bracketed/parenthesised code: "[kor]", "(eng)".
            int codeIdx = Math.min(
                    indexOrMax(lower, "[" + lang[1] + "]"),
                    indexOrMax(lower, "(" + lang[1] + ")"));
            idx = Math.min(idx < 0 ? Integer.MAX_VALUE : idx, codeIdx);
            if (idx < bestIdx) {
                bestIdx = idx;
                best = lang[1];
            }
        }
        if (best != null) return best;
        // Bracketed two-letter code: "[en]", "(ja)".
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("[\\[(](en|ja|ko|hi|bn|es|fr|de|it|pt|ru|zh|ar|ta|te)[\\])]")
                .matcher(lower);
        return m.find() ? m.group(1) : null;
    }

    private static int indexOrMax(String s, String needle) {
        int idx = s.indexOf(needle);
        return idx < 0 ? Integer.MAX_VALUE : idx;
    }

    /** 4.1.3: restore the volume muted for the exact-track check.
     *  Idempotent; called from the first Playing event after
     *  applyPreferredTracks, so volume is back before the first
     *  audible frames of the settled track. */
    private void restoreStartupVolume() {
        if (!startupMuted) return;
        startupMuted = false;
        if (player == null) return;
        try { player.setVolume(startupVolume); } catch (Exception ignored) {}
    }

    /** True when the currently selected track already is the
     *  preferred language (preselection worked) — then the global
     *  default must not switch to a different same-language track. */
    private boolean currentTrackMatchesLang(boolean audio, String langCode) {
        if (player == null) return false;
        try {
            int current = audio ? player.getAudioTrack() : player.getSpuTrack();
            if (current < 0) return false;
            String name = trackName(
                    audio ? player.getAudioTracks() : player.getSpuTracks(), current);
            return name != null && nameMatchesLang(name, langCode);
        } catch (Exception ignored) {
            return false;
        }
    }

    private static boolean nameMatchesLang(String name, String langCode) {
        String n = name.toLowerCase(java.util.Locale.US);
        for (String needle : langNeedles(langCode)) {
            if (n.contains(needle)) return true;
        }
        return false;
    }

    /** First track whose name equals the given name (case-insensitive,
     *  trimmed), or -1. Tracks with no name never match. Second pass
     *  ignores a leading "Track N - " prefix on both sides: libVLC
     *  names audio tracks that way ("Track 2 - [Korean]") and the
     *  number can differ between episodes while the language part
     *  is the same — the carry-forward must still land. */
    private static int findTrackByName(MediaPlayer.TrackDescription[] tracks, String name) {
        if (tracks == null || name == null) return -1;
        String want = name.trim().toLowerCase(java.util.Locale.US);
        if (want.isEmpty()) return -1;
        for (MediaPlayer.TrackDescription t : tracks) {
            if (t == null || t.name == null) continue;
            if (t.name.trim().toLowerCase(java.util.Locale.US).equals(want)) return t.id;
        }
        String wantCore = trackNameCore(want);
        if (wantCore.isEmpty() || wantCore.equals(want)) return -1;
        for (MediaPlayer.TrackDescription t : tracks) {
            if (t == null || t.name == null) continue;
            if (trackNameCore(t.name.trim().toLowerCase(java.util.Locale.US)).equals(wantCore)) {
                return t.id;
            }
        }
        return -1;
    }

    /** "track 2 - [korean]" -> "[korean]"; anything else unchanged. */
    private static String trackNameCore(String lowerName) {
        return lowerName.replaceFirst("^track\\s+\\d+\\s*[-:\\u2013]\\s*", "");
    }

    /** True only for a NAMELESS track label: exactly "Track N"
     *  (the fallback this class invents for a track with no name).
     *  A real libVLC name like "Track 2 - [Korean]" is NOT
     *  nameless and must be remembered — the old startsWith("Track ")
     *  test threw those picks away, so a picked audio track never
     *  carried to the next episode (subtitles, whose names do not
     *  start that way, carried fine). */
    private static boolean isNamelessTrackName(String name) {
        return name == null || name.trim().isEmpty()
                || name.trim().matches("(?i)track\\s+\\d+");
    }

    /** First track whose name contains the language name or code, or -1. */
    private static int findTrack(MediaPlayer.TrackDescription[] tracks, String langCode) {
        if (tracks == null) return -1;
        for (MediaPlayer.TrackDescription t : tracks) {
            if (t == null || t.name == null) continue;
            if (nameMatchesLang(t.name, langCode)) return t.id;
        }
        return -1;
    }

    /** Language name + ISO code needles for a stored preference code. */
    private static String[] langNeedles(String code) {
        if ("ja".equals(code)) return new String[]{"japanese", "jpn"};
        if ("de".equals(code)) return new String[]{"german", "deu", "ger"};
        if ("fr".equals(code)) return new String[]{"french", "fra", "fre"};
        if ("es".equals(code)) return new String[]{"spanish", "spa"};
        return new String[]{"english", "eng"}; // "en" default
    }

    private void setPlayIcon(boolean playing) {
        if (btnPlayPause != null) {
            btnPlayPause.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        }
    }

    /** Toggle play/pause, remembering whether the USER paused — the
     *  track-switch auto-resume and the interrupt auto-resume must not
     *  undo a deliberate pause. */
    private void togglePlayPause() {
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
                if (prefTracksApplied) restoreStartupVolume();
                player.play();
                setPlayIcon(true);
            }
        } catch (Exception e) { NexLog.survived("toggle play pause", e); }
    }

    /** Seek by a relative amount (double-tap seek / D-pad seek), clamped
     *  to the video. The chip shows the step and the target time, like
     *  VLC: "-10s (16:14)" / "+3m (5:50)". Rapid repeats accumulate
     *  from the pending target and coalesce (see requestSeek). */
    private void seekBy(long deltaMs) {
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
        String label = (deltaMs > 0 ? "+" : "-") + step + " (" + fmt(t) + ")";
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
    private void requestSeek(long targetMs, boolean paused) {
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
            if (tvTimeCurrent != null) tvTimeCurrent.setText(fmt(t));
            if (tvTimeTotal != null) tvTimeTotal.setText("-" + fmt(Math.max(0, len - t)));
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

    private void issueSeek(long targetMs, boolean pausedPreview) {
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
    private void safeSetTime(long targetMs) {
        if (player == null) return;
        try {
            long len = player.getLength();
            long t = Math.max(0, targetMs);
            if (len > 0 && t > len) t = len;
            player.setTime(t);
        } catch (Exception e) { NexLog.survived("seek", e); }
    }

    /** A paused seek may not land on the very end: seeking there
     *  (or preview-playing into it) fires EndReached and finishes
     *  the player / restarts repeat-one unasked. Park a quarter
     *  second before the end; pressing Play then ends naturally. */
    private long clampPausedTarget(long targetMs) {
        if (player == null) return Math.max(0, targetMs);
        long len = 0;
        try { len = player.getLength(); } catch (Exception ignored) {}
        long t = Math.max(0, targetMs);
        if (len > 250 && t > len - 250) t = len - 250;
        return t;
    }

    /** 4.1: read the skip step from Settings and show it on the centre
     *  buttons ("10" inside the arrows) and in their descriptions. */
    private void applySeekStep() {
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
    private void refreshPausedFrame(boolean forReturn) {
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
                previewVolume = v >= 0 ? v : 100;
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

    private final Runnable endSeekPreview = new Runnable() {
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
    private void cancelSeekPreview(boolean pausePlayer) {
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
    private boolean endSeekPreviewPlaying() {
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

    /** Briefly show the small centre feedback chip ("-10s (16:14)",
     *  "+10s (16:34)", "Aspect: Fill"). Small and non-intrusive —
     *  never a toast over the controls. */
    private void showCenterChip(String text, int iconRes, long millis) {
        if (tvCenterChip == null) return;
        tvCenterChip.setText(text);
        if (iconRes != 0) {
            tvCenterChip.setCompoundDrawablesWithIntrinsicBounds(iconRes, 0, 0, 0);
            tvCenterChip.setCompoundDrawablePadding(12);
        } else {
            tvCenterChip.setCompoundDrawablesWithIntrinsicBounds(0, 0, 0, 0);
        }
        tvCenterChip.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideChipRunnable);
        handler.postDelayed(hideChipRunnable, millis);
    }

    /** Cycle Fit -> Fill -> 16:9. Scale change ONLY — never touch the
     *  video surface. Playback is not paused, seeked or restarted, so
     *  the picture cannot freeze. The current mode is always visible —
     *  the small label under the aspect icon updates, and a brief
     *  "Aspect: Fill" chip confirms the tap. */
    private void cycleAspect() {
        if (player == null || backgrounded) return;
        aspectIndex = (aspectIndex + 1) % ASPECTS.length;
        // Retained frame was captured at the old scale — stale now.
        clearReturnFrame();
        handler.removeCallbacks(hideReturnFrameRunnable);
        try {
            player.setVideoScale(ASPECTS[aspectIndex]);
        } catch (Exception ignored) {}
        // Paused (incl. background-paused): redraw at the new scale
        // with the muted preview, same position, still paused.
        try {
            if (!player.isPlaying() && !seekPreview
                    && (backgroundPaused || userPaused || pausedSeekTarget >= 0)) {
                if (pausedSeekTarget < 0) {
                    long t = returnPositionMs >= 0 ? returnPositionMs : player.getTime();
                    if (t >= 0) pausedSeekTarget = clampPausedTarget(t);
                }
                if (pausedSeekTarget >= 0) {
                    safeSetTime(pausedSeekTarget);
                    refreshPausedFrame(false);
                }
            }
        } catch (Exception ignored) {}
        if (tvAspectLabel != null) tvAspectLabel.setText(ASPECT_LABELS[aspectIndex]);
        showCenterChip(getString(R.string.player_aspect_chip,
                getString(ASPECT_LABELS[aspectIndex])), 0, 1200);
    }

    /** Lock the controls (from the "..." menu): hide the UI and show a
     *  lock icon in the centre; tapping the lock icon unlocks. While
     *  locked, taps on the video do nothing. */
    private void lock() {
        locked = true;
        hideControls();
        if (btnLock != null) btnLock.setVisibility(View.VISIBLE);
    }

    private void unlock() {
        locked = false;
        if (btnLock != null) btnLock.setVisibility(View.GONE);
        showControls();
    }

    /** "..." menu — dark translucent popup like stock VLC, with ONLY
     *  working entries. Equalizer, Play as audio, Pop-Up player,
     *  Bookmarks, A-B repeat and Go to chapter are deliberately
     *  OMITTED: they are not feasible with the libVLC Java API, and a
     *  dead menu entry is worse than a missing one. */
    private void showMoreMenu(View anchor) {
        PopupMenu menu = new PopupMenu(
                new ContextThemeWrapper(this, R.style.ThemeOverlay_NexPlayer_Popup), anchor);
        // 4.1: speed, aspect, lock, sleep timer and the track panel
        // are on screen now (tools row / top bar); the menu keeps the rest.
        menu.getMenu().add(0, 2, 0, R.string.player_jump_to_time);
        menu.getMenu().add(0, 8, 0, R.string.player_video_information);
        menu.getMenu().add(0, 9, 0, getString(R.string.player_repeat_mode,
                getString(repeatOne ? R.string.player_repeat_one : R.string.player_off)));
        menu.getMenu().add(0, 10, 0, R.string.player_close);
        menu.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override public boolean onMenuItemClick(MenuItem item) {
                switch (item.getItemId()) {
                    case 1: showSpeedDialog(); return true;
                    case 2: showJumpToTimeDialog(); return true;
                    case 3: showAudioSubtitlesPanel(); return true;
                    case 4: showAudioSubtitlesPanel(); return true;
                    case 5: cycleAspect(); return true;
                    case 6: lock(); return true;
                    case 7: showSleepTimerDialog(); return true;
                    case 8: showVideoInfoDialog(); return true;
                    case 9:
                        repeatOne = !repeatOne;
                        showCenterChip(getString(repeatOne ? R.string.player_repeat_one : R.string.player_repeat_off), 0, 1200);
                        return true;
                    case 10: finish(); return true;
                    default: return false;
                }
            }
        });
        menu.show();
    }

    /** 4.1: tools row shows the speed as the design does: "1.0×". */
    private void updateSpeedLabel() {
        if (btnSpeed != null) {
            btnSpeed.setText(String.format(java.util.Locale.US, "%.2f", playbackRate)
                    .replaceAll("0$", "") + "\u00D7");
        }
    }

    private static String rateLabel(float rate) {
        if (rate == (int) rate) return ((int) rate) + "x";
        return rate + "x";
    }

    /** Playback speed: 0.5x–2.0x via MediaPlayer.setRate (verified in
     *  the libVLC 3.6.5 AAR — it exists, so this entry is live). */
    private void showSpeedDialog() {
        final float[] rates = {0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f};
        String[] names = new String[rates.length];
        int checked = 2;
        for (int i = 0; i < rates.length; i++) {
            names[i] = rateLabel(rates[i]);
            if (rates[i] == playbackRate) checked = i;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.player_playback_speed)
                .setSingleChoiceItems(names, checked, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        playbackRate = rates[which];
                        try {
                            if (player != null) player.setRate(playbackRate);
                        } catch (Exception e) { NexLog.survived("set playback speed", e); }
                        updateSpeedLabel();
                        d.dismiss();
                        pokeControls();
                    }
                })
                .setNegativeButton(R.string.player_cancel, null)
                .show();
    }

    /** Jump to a time typed as mm:ss (or h:mm:ss). */
    private void showJumpToTimeDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_DATETIME);
        input.setHint(R.string.player_time_hint);
        new AlertDialog.Builder(this)
                .setTitle(R.string.player_jump_to_time_title)
                .setMessage(R.string.player_jump_to_time_message)
                .setView(input)
                .setPositiveButton(R.string.player_go, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        Long ms = parseTime(input.getText().toString().trim());
                        if (ms != null && player != null) {
                            boolean paused = !player.isPlaying() || seekPreview;
                            requestSeek(ms, paused);
                        }
                        pokeControls();
                    }
                })
                .setNegativeButton(R.string.player_cancel, null)
                .show();
    }

    /** Parse "mm:ss" or "h:mm:ss" into milliseconds, or null. */
    private static Long parseTime(String s) {
        try {
            String[] p = s.split(":");
            if (p.length == 2) {
                return (Long.parseLong(p[0]) * 60 + Long.parseLong(p[1])) * 1000;
            }
            if (p.length == 3) {
                return (Long.parseLong(p[0]) * 3600 + Long.parseLong(p[1]) * 60
                        + Long.parseLong(p[2])) * 1000;
            }
        } catch (Exception ignored) {}
        return null;
    }

    /** Sleep timer: stop playback after 15/30/60 minutes. */
    private void showSleepTimerDialog() {
        final int[] minutes = {15, 30, 60};
        String[] names = {getString(R.string.player_minutes, 15),
                getString(R.string.player_minutes, 30),
                getString(R.string.player_minutes, 60),
                getString(R.string.player_off)};
        new AlertDialog.Builder(this)
                .setTitle(R.string.player_sleep_timer)
                .setItems(names, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        if (sleepRunnable != null) handler.removeCallbacks(sleepRunnable);
                        sleepRunnable = null;
                        // 4.1: the tools row shows the timer while it's set.
                        if (btnSleep != null) btnSleep.setText(which < minutes.length ? getString(R.string.player_minutes_short, minutes[which]) : "");
                        if (which < minutes.length) {
                            final int mins = minutes[which];
                            sleepRunnable = new Runnable() {
                                @Override public void run() {
                                    if (seekPreview) cancelSeekPreview(true);
                                    if (player != null && player.isPlaying()) {
                                        userPaused = true;
                                        // Firing while backgrounded must
                                        // not clear the return state.
                                        if (!backgrounded) {
                                            backgroundPaused = false;
                                            returnPositionMs = -1;
                                            clearReturnFrame();
                                        }
                                        try { player.pause(); } catch (Exception ignored) {}
                                        savePosition();
                                    }
                                    if (btnSleep != null) btnSleep.setText("");
                                    showControls();
                                }
                            };
                            handler.postDelayed(sleepRunnable, mins * 60L * 1000L);
                            showCenterChip(getString(R.string.player_sleep_timer_chip, mins), 0, 1500);
                        }
                        pokeControls();
                    }
                })
                .setNegativeButton(R.string.player_cancel, null)
                .show();
    }

    /** Video information: filename, duration, current time, audio /
     *  subtitle track names. Resolution is NOT shown: MediaPlayer has
     *  no getVideoSize in the libVLC 3.6.5 AAR (verified with javap —
     *  only getVideoScale/getVideoTracks exist), so it is omitted
     *  rather than faked. */
    private void showVideoInfoDialog() {
        StringBuilder sb = new StringBuilder();
        sb.append(getString(R.string.player_info_file, title == null ? "" : title)).append("\n");
        if (player != null) {
            long len = player.getLength();
            long t = player.getTime();
            sb.append(getString(R.string.player_info_duration, len > 0 ? fmt(len) : "—")).append("\n");
            sb.append(getString(R.string.player_info_current_time, fmt(t))).append("\n");
            sb.append(getString(R.string.player_info_audio_track,
                    trackName(player.getAudioTracks(), player.getAudioTrack()))).append("\n");
            sb.append(getString(R.string.player_info_subtitle_track,
                    trackName(player.getSpuTracks(), player.getSpuTrack())));
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.player_video_information)
                .setMessage(sb.toString())
                .setPositiveButton(R.string.player_ok, null)
                .show();
    }

    private String trackName(MediaPlayer.TrackDescription[] tracks, int current) {
        if (current == -1) return getString(R.string.player_track_disabled);
        if (tracks != null) {
            for (MediaPlayer.TrackDescription t : tracks) {
                if (t != null && t.id == current) {
                    return (t.name == null || t.name.isEmpty()) ? "Track " + t.id : t.name;
                }
            }
        }
        return current >= 0 ? "Track " + current : "—";
    }

    /** Audio & Subtitles panel — ONE dialog, TWO COLUMNS, like stock
     *  VLC: "Audio" (Disable track + audio tracks with language,
     *  current checked) and "Subtitles" (Disable track + subtitle
     *  tracks, current checked). Tapping a radio option applies it
     *  immediately (setAudioTrack / setSpuTrack, id -1 = disable) and
     *  dismisses the panel. Triggered from the CC icon, the audio icon
     *  and the "..." menu alike. Replaces the old separate single-choice
     *  dialogs. */
    private void showAudioSubtitlesPanel() {
        if (player == null) return;
        try {
            final MediaPlayer.TrackDescription[] audioTracks = player.getAudioTracks();
            final MediaPlayer.TrackDescription[] spuTracks = player.getSpuTracks();
            final int currentAudio = player.getAudioTrack();
            final int currentSpu = player.getSpuTrack();

            // 4.1: the design's right-hand panel (§4.16) instead of a
            // two-column AlertDialog. Same behaviour: a tap applies the
            // track at once, remembers it (file + folder), and closes.
            final android.app.Dialog dialog = new android.app.Dialog(this, R.style.NexPlayerPanel);
            View root = getLayoutInflater().inflate(R.layout.dialog_tracks, null);
            dialog.setContentView(root);
            if (dialog.getWindow() != null) {
                dialog.getWindow().setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT);
            }
            root.findViewById(R.id.tracksScrim).setOnClickListener(v -> dialog.dismiss());
            // Narrow screens: the panel never gets wider than 90% of the window.
            View panel = root.findViewById(R.id.tracksPanel);
            int maxW = (int) (getResources().getDisplayMetrics().widthPixels * 0.9f);
            if (panel.getLayoutParams().width > maxW) panel.getLayoutParams().width = maxW;

            LinearLayout audioCol = root.findViewById(R.id.tracksAudio);
            LinearLayout subCol = root.findViewById(R.id.tracksSubs);
            boolean anyAudio = false;
            if (audioTracks != null) {
                for (MediaPlayer.TrackDescription t : audioTracks) {
                    if (t == null || t.id == -1) continue;
                    final int id = t.id;
                    addTrackRow(audioCol, trackLabel(t), id == currentAudio, () -> {
                        pickAudio(id);
                        dialog.dismiss();
                    });
                    anyAudio = true;
                }
            }
            if (!anyAudio) addTrackNote(audioCol, getString(R.string.player_no_audio_tracks));
            addTrackRow(audioCol, getString(R.string.player_disable_track), currentAudio == -1, () -> {
                pickAudio(-1);
                dialog.dismiss();
            });
            boolean anySub = false;
            if (spuTracks != null) {
                for (MediaPlayer.TrackDescription t : spuTracks) {
                    if (t == null || t.id == -1) continue;
                    final int id = t.id;
                    addTrackRow(subCol, trackLabel(t), id == currentSpu, () -> {
                        pickSub(id);
                        dialog.dismiss();
                    });
                    anySub = true;
                }
            }
            if (!anySub) addTrackNote(subCol, getString(R.string.player_no_subtitles));
            addTrackRow(subCol, getString(R.string.player_off), currentSpu == -1, () -> {
                pickSub(-1);
                dialog.dismiss();
            });
            dialog.setOnShowListener(d -> hideSystemUi());
            dialog.show();
        } catch (Exception e) {
            showErrorDialog(getString(R.string.player_error_list_tracks));
        }
    }

    private static String trackLabel(MediaPlayer.TrackDescription t) {
        return (t.name == null || t.name.isEmpty()) ? "Track " + t.id : t.name;
    }

    private void addTrackRow(LinearLayout col, String name, boolean selected, final Runnable onPick) {
        View row = getLayoutInflater().inflate(R.layout.item_track_row, col, false);
        TextView n = row.findViewById(R.id.trackName);
        n.setText(name);
        TextView check = row.findViewById(R.id.trackCheck);
        check.setText(selected ? "\u2713" : "");
        row.setActivated(selected);
        boolean dimm = prefs != null && Themes.DIMM.equals(prefs.theme());
        if (dimm) {
            row.setBackgroundResource(R.drawable.player_track_row_dimm);
            check.setTextColor(androidx.core.content.ContextCompat.getColor(
                    this, R.color.player_track_on_fg_dimm));
        }
        if (selected) n.setTextColor(androidx.core.content.ContextCompat.getColor(this,
                dimm ? R.color.player_track_on_fg_dimm : R.color.player_track_on_fg));
        row.setContentDescription(selected ? getString(R.string.player_track_selected_desc, name) : name);
        row.setOnClickListener(v -> onPick.run());
        col.addView(row);
    }

    private void addTrackNote(LinearLayout col, String text) {
        TextView none = new TextView(this);
        none.setText(text);
        none.setTextSize(13);
        none.setTextColor(0xFFAAAAAA);
        int p = Math.round(10 * getResources().getDisplayMetrics().density);
        none.setPadding(p, p / 2, p, p);
        col.addView(none);
    }

    private void pickAudio(int id) {
        if (player == null) return;
        // Capture the picked track's name BEFORE switching, so the
        // memory below never depends on the post-switch track list.
        String name = id == -1 ? null : trackName(player.getAudioTracks(), id);
        // Re-picking the already-current track (or Disable while
        // already off) must not restart the decoder; the pick is
        // still remembered below either way.
        setAudioTrackIfDifferent(id, "switch audio track");
        // v4.0.2: remember for the file; v4.0.3: and for the folder
        // (the folder write is what carries the pick to the next
        // episodes — mirror of pickSub).
        saveFileAudioPick(id, name);
        saveFolderAudioPick(id, name);
        pokeControls();
    }

    private void pickSub(int id) {
        if (player == null) return;
        String name = id == -1 ? null : trackName(player.getSpuTracks(), id);
        setSpuTrackIfDifferent(id, "switch subtitle track");
        // v1.3: remember for the folder; v4.0.2: and for the file.
        saveFolderSubtitlePick(id, name);
        saveFileSubPick(id, name);
        pokeControls();
    }

    /** v4.0.2: remember the audio track the user just picked, by
     *  NAME, for this file — reopening the file will auto-select the
     *  same-named track. "Disable track" is remembered as VALUE_OFF.
     *  A track with no real name is NOT stored: the "Track N"
     *  fallback is really an index, and track indices differ between
     *  files, so storing it would mis-select later. */
    private void saveFileAudioPick(int trackId, String pickedName) {
        if (historyKey == null || historyKey.isEmpty()) return;
        if (trackPrefs == null || player == null) return;
        try {
            if (trackId == -1) {
                trackPrefs.setAudio(historyKey, TrackPrefs.VALUE_OFF);
                return;
            }
            if (isNamelessTrackName(pickedName)) return;
            String name = pickedName.trim();
            trackPrefs.setAudio(historyKey, name);
        } catch (Exception e) { NexLog.survived("remember file audio choice", e); }
    }

    /** v4.0.3: remember the audio track the user just picked, by
     *  NAME, for this folder — the next episodes in this folder
     *  will auto-select the same-named track. "Disable track" is
     *  remembered as VALUE_OFF. A track with no real name is NOT
     *  stored: the "Track N" fallback is really an index, and
     *  track indices differ between episodes, so storing it would
     *  mis-select later. The mirror of saveFolderSubtitlePick. */
    private void saveFolderAudioPick(int trackId, String pickedName) {
        if (folderUri == null || folderUri.isEmpty()) return;
        if (folderAudio == null || player == null) return;
        try {
            if (trackId == -1) {
                folderAudio.set(folderUri, FolderAudioPrefs.VALUE_OFF);
                return;
            }
            if (isNamelessTrackName(pickedName)) return;
            String name = pickedName.trim();
            folderAudio.set(folderUri, name);
        } catch (Exception e) { NexLog.survived("remember folder audio choice", e); }
    }

    /** v4.0.2: remember the subtitle track the user just picked, by
     *  NAME, for this file — same rules as saveFileAudioPick. The
     *  per-folder memory (saveFolderSubtitlePick) is still written
     *  too, so a later episode in the same folder still inherits
     *  the pick when it has no per-file pick of its own. */
    private void saveFileSubPick(int trackId, String pickedName) {
        if (historyKey == null || historyKey.isEmpty()) return;
        if (trackPrefs == null || player == null) return;
        try {
            if (trackId == -1) {
                trackPrefs.setSub(historyKey, TrackPrefs.VALUE_OFF);
                return;
            }
            if (isNamelessTrackName(pickedName)) return;
            String name = pickedName.trim();
            trackPrefs.setSub(historyKey, name);
        } catch (Exception e) { NexLog.survived("remember file subtitle choice", e); }
    }

    /** v1.3: remember the subtitle track the user just
     *  picked, by NAME, for this folder — the next episodes in this
     *  folder will auto-select the same-named track. "Disable track"
     *  is remembered as VALUE_OFF. A track with no real name is NOT
     *  stored: the "Track N" fallback is really an index, and track
     *  indices differ between episodes, so storing it would
     *  mis-select later. v2.1-phone: the TV-only gate is gone — the
     *  phone remembers the same way. */
    private void saveFolderSubtitlePick(int trackId, String pickedName) {
        if (folderUri == null || folderUri.isEmpty()) return;
        if (folderSubs == null || player == null) return;
        try {
            if (trackId == -1) {
                folderSubs.set(folderUri, FolderSubtitlePrefs.VALUE_OFF);
                return;
            }
            if (isNamelessTrackName(pickedName)) return;
            String name = pickedName.trim();
            folderSubs.set(folderUri, name);
        } catch (Exception e) { NexLog.survived("remember folder subtitle choice", e); }
    }

    private void showErrorDialog(String message) {
        if (isFinishing() || isDestroyed()) return;
        if (backgrounded) {
            // No dialog in the background; onResume shows it over
            // the paused return frame.
            pendingErrorMessage = message;
            backgroundPaused = true;
            setPlayIcon(false);
            return;
        }
        clearReturnFrame();
        try {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.app_name)
                    .setMessage(message)
                    .setPositiveButton(R.string.player_ok, new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int which) { finish(); }
                    })
                    .setOnCancelListener(new DialogInterface.OnCancelListener() {
                        @Override public void onCancel(DialogInterface d) { finish(); }
                    })
                    .show();
        } catch (Exception ignored) {
            finish();
        }
    }

    /** Hide status + navigation bars, immersive sticky. Called always —
     *  the player never shows system UI, so the top bar is never clipped. */
    private void hideSystemUi() {
        try {
            WindowInsetsControllerCompat c = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
            if (c != null) {
                c.hide(WindowInsetsCompat.Type.statusBars() | WindowInsetsCompat.Type.navigationBars());
                c.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } catch (Exception ignored) {}
    }

    private void showControls() {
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

    private void hideControls() {
        controlsVisible = false;
        handler.removeCallbacks(hideControlsRunnable);
        if (controlsBar != null) controlsBar.setVisibility(View.GONE);
        if (topBar != null) topBar.setVisibility(View.GONE);
        if (centerControls != null) centerControls.setVisibility(View.GONE);
        hideSystemUi();
    }

    private void toggleControls() {
        if (controlsVisible) hideControls(); else showControls();
    }

    /** Restart the 3-second auto-hide countdown (controls hide themselves when idle). */
    private void pokeControls() {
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

    private Uri toUri(String uri) {
        if (uri == null) return Uri.EMPTY;
        if (uri.contains("://")) return Uri.parse(uri);
        return Uri.fromFile(new File(uri));
    }

    /** Attach external subtitle files passed in by BrowserActivity
     *  (EXTRA_SUBTITLES). The browser already listed the folder, so
     *  this is just wiring URIs — no network call, no UI-thread block.
     *  No extras -> skip entirely; embedded tracks still work. */
    private void attachPassedSubtitles(Media media, List<String> subtitles) {
        if (media == null || subtitles == null) return;
        for (String sub : subtitles) {
            if (sub == null || sub.isEmpty()) continue;
            try {
                media.addSlave(new IMedia.Slave(IMedia.Slave.Type.Subtitle, 2, sub));
            } catch (Exception e) { NexLog.survived("attach external subtitle", e); }
        }
    }

    private void savePosition() {
        // v8: Playback history off in Settings -> do not save positions.
        if (prefs != null && !prefs.historyEnabled()) return;
        if (player != null && historyKey != null) {
            try {
                long t = (backgroundPaused && returnPositionMs >= 0)
                        ? returnPositionMs : player.getTime();
                history.savePosition(historyKey, t, player.getLength());
            } catch (Exception e) { NexLog.survived("save resume position", e); }
        }
    }

    private static String fmt(long ms) {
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
    private SurfaceView findVideoSurface() {
        if (videoLayout == null) return null;
        return findVideoSurface(videoLayout);
    }

    private SurfaceView findVideoSurface(View v) {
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
    private void observeVideoSurface() {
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
    private void clearReturnFrame() {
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

    private void showReturnFrame() {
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
    private void captureReturnFrame() {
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

    private void scheduleReturnRedraw(long delayMs) {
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
    private final Runnable redrawAfterReturn = new Runnable() {
        @Override public void run() {
            if (player == null || backgrounded || isFinishing() || isDestroyed()) return;
            if (seekPreview) return; // a preview already owns the frame
            try {
                if (videoLayout != null && !player.getVLCVout().areViewsAttached()) {
                    player.attachViews(videoLayout, null, true, false);
                }
                player.setVideoScale(ASPECTS[aspectIndex]);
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

    @Override protected void onResume() {
        super.onResume();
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
        observeVideoSurface();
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
        if (playbackStarted && !backgrounded) {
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
        savePosition();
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
