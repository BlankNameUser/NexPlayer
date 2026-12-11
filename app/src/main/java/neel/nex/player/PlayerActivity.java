package neel.nex.player;

import android.app.AlertDialog;
import android.content.DialogInterface;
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
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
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
 *  6. VIDEO STOPS ON INTERRUPT — onPause() paused the player but
 *     NOTHING resumed it, so any interruption (password manager,
 *     recorder, notification, app switch) left the video stopped. FIX:
 *     autoPaused flag — onPause sets it when the player was playing
 *     and the user did not pause deliberately; onResume resumes when
 *     it is set. A deliberate user pause is never auto-resumed.
 *  7. TRACK-SWITCH WATCHDOG REMOVED — the v6 +150 ms seek nudge caused
 *     a visible frame skip. Only the transient-Paused auto-resume
 *     within the 300 ms switch window remains, and only when the user
 *     did not pause deliberately. No watchdog or seek runs during
 *     normal playback.
 *  8. KEPT: --avcodec-hw=any (Full acceleration), setVideoScale() only
 *     for aspect (never updateVideoSurfaces), 3 s auto-hide, tap to
 *     toggle, immersive fullscreen, no toasts.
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
    /** True while the player was auto-paused by an interruption
     *  (onPause) — onResume resumes it. Never set for a deliberate
     *  user pause (see userPaused). */
    private boolean autoPaused = false;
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
    private static final String[] ASPECT_LABELS = {"Fit", "Fill", "16:9"};
    private int aspectIndex = 0;

    private final Runnable hideControlsRunnable = new Runnable() {
        @Override public void run() { hideControls(); }
    };

    private final Runnable hideChipRunnable = new Runnable() {
        @Override public void run() {
            if (tvCenterChip != null) tvCenterChip.setVisibility(View.GONE);
        }
    };

    private final Runnable updater = new Runnable() {
        @Override public void run() {
            if (player != null && player.isPlaying() && !userSeeking) {
                long len = player.getLength();
                long t = player.getTime();
                if (len > 0) {
                    seekBar.setMax((int) len);
                    seekBar.setProgress((int) t);
                    tvTimeCurrent.setText(fmt(t));
                    // 4.1: time LEFT, like the design ("-16:52").
                    tvTimeTotal.setText("-" + fmt(Math.max(0, len - t)));
                }
            }
            handler.postDelayed(this, 500);
        }
    };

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
            if (player != null && player.isPlaying()) savePosition();
            handler.postDelayed(this, AUTO_SAVE_INTERVAL_MS);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        // v8: orientation comes from Settings (landscape default,
        // automatic, portrait) — see applyOrientation(). The manifest
        // already declares landscape; this is the runtime side of it.
        applyOrientation();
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
        playUri = getIntent().getStringExtra(EXTRA_URI);
        title = getIntent().getStringExtra(EXTRA_TITLE);
        subtitleUris = getIntent().getStringArrayListExtra(EXTRA_SUBTITLES);
        smbUser = getIntent().getStringExtra(EXTRA_SMB_USER);
        smbPass = getIntent().getStringExtra(EXTRA_SMB_PASS);
        if (smbUser == null) smbUser = "";
        if (smbPass == null) smbPass = "";
        // v9: the SMB domain that browsed the folder successfully.
        smbDomain = getIntent().getStringExtra(EXTRA_SMB_DOMAIN);
        if (smbDomain == null) smbDomain = "";
        // v1.3: folder for the per-folder subtitle memory.
        folderUri = getIntent().getStringExtra(EXTRA_FOLDER_URI);
        if (folderUri == null) folderUri = "";
        // 4.1: Play from start — skip the one resume seek.
        if (getIntent().getBooleanExtra(EXTRA_FROM_START, false)) seekedToResume = true;
        // v9: history is keyed by the credential-stripped URI (see
        // historyKey) — the play URI itself now carries the encoded
        // userinfo (VLC's method), which must never be stored.
        historyKey = SmbClient.stripCredentials(playUri);
        // v8: playback uses the SAME SMB engine that browsed the folder
        // successfully (BrowserActivity passes lastEngine). No extra
        // (local file, stream) -> fall back to Prefer SMB 1.
        if (getIntent().hasExtra(EXTRA_SMB_FORCE_V1)) {
            forceSmb1 = getIntent().getBooleanExtra(EXTRA_SMB_FORCE_V1, true);
        } else {
            forceSmb1 = prefs.preferSmb1();
        }
        history = new HistoryStore(this);
        folderSubs = new FolderSubtitlePrefs(this);
        folderAudio = new FolderAudioPrefs(this);
        trackPrefs = new TrackPrefs(this);

        ((TextView) findViewById(R.id.tvPlayerTitle)).setText(title == null ? "" : title);
        seekBar = findViewById(R.id.seekBar);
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
        // 4.1: "Severance · 1080p" under the title, when the folder
        // screen knows it.
        String sub = getIntent().getStringExtra(EXTRA_SUB_LINE);
        TextView tvSub = findViewById(R.id.tvPlayerSub);
        if (sub != null && !sub.isEmpty()) { tvSub.setText(sub); tvSub.setVisibility(View.VISIBLE); }
        // 4.1: Next episode pill — only when the folder has a next video.
        final String nextTitle = getIntent().getStringExtra(EXTRA_NEXT_TITLE);
        View btnNext = findViewById(R.id.btnNextEpisode);
        if (nextTitle != null && !nextTitle.isEmpty()) {
            btnNext.setVisibility(View.VISIBLE);
            btnNext.setContentDescription("Next episode: " + nextTitle);
            btnNext.setOnClickListener(v -> {
                savePosition();
                PlaybackLauncher.playNextRequested = true;
                finish();
            });
        }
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
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {}
            @Override public void onStartTrackingTouch(SeekBar sb) { userSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                userSeeking = false;
                if (player != null) player.setTime(sb.getProgress());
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
                        showCenterChip("Seek: Left / Right = ±3 min", 0, 2000);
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
        handler.post(updater);
        // v2.5.5: 30 s history auto-save, ported from TV 2.5.3 —
        // see autoSaveRunnable. Runs on the phone (no TV gate).
        handler.postDelayed(autoSaveRunnable, AUTO_SAVE_INTERVAL_MS);
        hideSystemUi();
        showControls(); // visible at first, then auto-hides after 3 s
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
    private boolean startPlayback(boolean forceV1) {
        if (player != null) {
            try { player.setEventListener(null); } catch (Exception ignored) {}
            try { player.detachViews(); } catch (Exception ignored) {}
            try { player.stop(); } catch (Exception ignored) {}
            try { player.release(); } catch (Exception ignored) {}
            player = null;
        }
        if (libVLC != null) {
            try { libVLC.release(); } catch (Exception ignored) {}
            libVLC = null;
        }
        // v9: safe construction — full option set first, minimal
        // known-good v7 set as the fallback. Only if BOTH fail is the
        // error shown, with the ACTUAL exception message.
        libVLC = createLibVLC(forceV1);
        if (libVLC == null) {
            showErrorDialog("Could not start VLC engine: "
                    + (libVlcError == null ? "unknown error" : libVlcError));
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
                        pausedSeekTarget = -1;
                        setPlayIcon(true);
                        // v8: preferred audio/subtitle languages, once per
                        // playback, before any resume seek (tracks only
                        // exist once playback starts).
                        if (!prefTracksApplied) applyPreferredTracks();
                        if (!seekedToResume) {
                            seekedToResume = true;
                            long resume = history.resumePosition(historyKey);
                            if (resume > 0) player.setTime(resume);
                        }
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
                        if (trackSwitching && !userPaused && player != null) {
                            handler.postDelayed(new Runnable() {
                                @Override public void run() {
                                    if (trackSwitching && player != null && !player.isPlaying()
                                            && !userPaused) {
                                        player.play();
                                    }
                                    trackSwitching = false;
                                }
                            }, 300);
                        } else {
                            trackSwitching = false;
                        }
                        break;
                    case MediaPlayer.Event.Stopped:
                        setPlayIcon(false);
                        break;
                    case MediaPlayer.Event.EndReached:
                        savePosition();
                        if (repeatOne && player != null) {
                            // Repeat one: replay the same file from the start.
                            try {
                                player.setTime(0);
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
                        if (!smbRetryDone && playUri != null && playUri.startsWith("smb://")) {
                            smbRetryDone = true;
                            forceSmb1 = !forceSmb1;
                            seekedToResume = false;
                            prefTracksApplied = false;
                            startPlayback(forceSmb1);
                        } else {
                            showErrorDialog("Playback error — this file may need a different decoder");
                        }
                        break;
                }
            }
        });

        // v9: credentials travel IN the URI now (VLC's method — URL
        // userinfo, RFC 3986 percent-encoded by SmbClient.playUri),
        // PLUS the --smb-user/--smb-pwd options. Do NOT strip the
        // userinfo here any more.
        Uri mediaUri = toUri(playUri);
        Media media = new Media(libVLC, mediaUri);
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
        player.setMedia(media);
        media.release();
        player.play();
        return true;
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
            next.setText(portrait ? "" : "Next episode");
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
        showCenterChip(nowLandscape ? "Portrait" : "Landscape", 0, 1000);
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
        if (playbackStarted) return;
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
            startPlayback(forceSmb1);
            return;
        }
        hidePortraitCover();
        playbackStarted = true;
        startPlayback(forceSmb1);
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
                    try { player.setAudioTrack(-1); } catch (Exception e) { NexLog.survived("turn audio off", e); }
                } else {
                    int id = findTrack(player.getAudioTracks(), audioLang);
                    if (id >= 0) {
                        trackSwitching = true;
                        try { player.setAudioTrack(id); } catch (Exception e) { NexLog.survived("switch to preferred audio track", e); }
                    }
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
                    try { player.setSpuTrack(-1); } catch (Exception e) { NexLog.survived("turn subtitles off", e); }
                } else {
                    int id = findTrack(player.getSpuTracks(), subLang);
                    if (id >= 0) {
                        trackSwitching = true;
                        try { player.setSpuTrack(id); } catch (Exception e) { NexLog.survived("switch to preferred subtitle track", e); }
                    }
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
                player.setAudioTrack(-1);
                return true;
            }
            int id = findTrackByName(player.getAudioTracks(), pref);
            if (id < 0) return false;
            trackSwitching = true;
            player.setAudioTrack(id);
            return true;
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
                player.setAudioTrack(-1);
                return true;
            }
            int id = findTrackByName(player.getAudioTracks(), pref);
            if (id < 0) return false;
            trackSwitching = true;
            player.setAudioTrack(id);
            return true;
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
                player.setSpuTrack(-1);
                return true;
            }
            int id = findTrackByName(player.getSpuTracks(), pref);
            if (id < 0) return false;
            trackSwitching = true;
            player.setSpuTrack(id);
            return true;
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
                player.setSpuTrack(-1);
                return true;
            }
            int id = findTrackByName(player.getSpuTracks(), pref);
            if (id < 0) return false;
            trackSwitching = true;
            player.setSpuTrack(id);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    /** First track whose name equals the given name (case-insensitive,
     *  trimmed), or -1. Tracks with no name never match. */
    private static int findTrackByName(MediaPlayer.TrackDescription[] tracks, String name) {
        if (tracks == null || name == null) return -1;
        String want = name.trim().toLowerCase(java.util.Locale.US);
        if (want.isEmpty()) return -1;
        for (MediaPlayer.TrackDescription t : tracks) {
            if (t == null || t.name == null) continue;
            if (t.name.trim().toLowerCase(java.util.Locale.US).equals(want)) return t.id;
        }
        return -1;
    }

    /** First track whose name contains the language name or code, or -1. */
    private static int findTrack(MediaPlayer.TrackDescription[] tracks, String langCode) {
        if (tracks == null) return -1;
        String[] needles = langNeedles(langCode);
        for (MediaPlayer.TrackDescription t : tracks) {
            if (t == null || t.name == null) continue;
            String n = t.name.toLowerCase(java.util.Locale.US);
            for (String needle : needles) {
                if (n.contains(needle)) return t.id;
            }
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
        if (player == null) return;
        if (seekPreview) {
            userPaused = false;
            autoPaused = false;
            endSeekPreviewPlaying();
            return;
        }
        if (player.isPlaying()) {
            userPaused = true;
            player.pause();
        } else {
            userPaused = false;
            autoPaused = false;
            player.play();
        }
    }

    /** Seek by a relative amount (double-tap seek / D-pad seek), clamped
     *  to the video. The chip shows the step and the target time, like
     *  VLC: "-10s (16:14)" / "+3m (5:50)". */
    private void seekBy(long deltaMs) {
        if (player == null) return;
        boolean paused = !player.isPlaying() || seekPreview;
        long len = player.getLength();
        long base = paused && pausedSeekTarget >= 0 ? pausedSeekTarget : player.getTime();
        long t = base + deltaMs;
        if (t < 0) t = 0;
        if (len > 0 && t > len) t = len;
        player.setTime(t);
        // 4.1: move the bar and the times now — the updater only runs
        // while playing, so a paused seek used to leave them behind.
        if (len > 0) {
            seekBar.setMax((int) len);
            seekBar.setProgress((int) t);
            tvTimeCurrent.setText(fmt(t));
            tvTimeTotal.setText("-" + fmt(Math.max(0, len - t)));
        }
        if (paused) {
            pausedSeekTarget = t;
            refreshPausedFrame();
        }
        long abs = Math.abs(deltaMs);
        String step = abs >= 60000 ? (abs / 60000) + "m" : (abs / 1000) + "s";
        String label = (deltaMs > 0 ? "+" : "-") + step + " (" + fmt(t) + ")";
        showCenterChip(label, deltaMs > 0 ? R.drawable.ic_forward : R.drawable.ic_rewind, 1200);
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
        if (b != null) b.setContentDescription("Back " + sec + " seconds");
        if (f != null) f.setContentDescription("Forward " + sec + " seconds");
    }

    /** 4.1: after a seek while paused libVLC doesn't always draw the new
     *  frame. Play muted for 0.2 s, then pause again on the exact spot.
     *  Taps in a row keep extending the same preview. */
    private void refreshPausedFrame() {
        if (player == null) return;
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
                return;
            }
        }
        handler.postDelayed(endSeekPreview, 200);
    }

    private final Runnable endSeekPreview = new Runnable() {
        @Override public void run() {
            if (!seekPreview) return;
            seekPreview = false;
            if (player == null) return;
            try {
                player.pause();
                if (pausedSeekTarget >= 0) player.setTime(pausedSeekTarget);
                player.setVolume(previewVolume);
            } catch (Exception ignored) {}
            setPlayIcon(false);
        }
    };

    /** Play pressed during a paused-seek preview: just keep playing. */
    private boolean endSeekPreviewPlaying() {
        if (!seekPreview) return false;
        handler.removeCallbacks(endSeekPreview);
        seekPreview = false;
        pausedSeekTarget = -1;
        try { player.setVolume(previewVolume); } catch (Exception ignored) {}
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
        if (player == null) return;
        aspectIndex = (aspectIndex + 1) % ASPECTS.length;
        try {
            player.setVideoScale(ASPECTS[aspectIndex]);
        } catch (Exception ignored) {}
        if (tvAspectLabel != null) tvAspectLabel.setText(ASPECT_LABELS[aspectIndex]);
        showCenterChip("Aspect: " + ASPECT_LABELS[aspectIndex], 0, 1200);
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
        menu.getMenu().add(0, 2, 0, "Jump to time");
        menu.getMenu().add(0, 8, 0, "Video information");
        menu.getMenu().add(0, 9, 0, "Repeat mode: " + (repeatOne ? "Repeat one" : "Off"));
        menu.getMenu().add(0, 10, 0, "Close player");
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
                        showCenterChip(repeatOne ? "Repeat one" : "Repeat off", 0, 1200);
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
                .setTitle("Playback speed")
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
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** Jump to a time typed as mm:ss (or h:mm:ss). */
    private void showJumpToTimeDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_DATETIME);
        input.setHint("mm:ss");
        new AlertDialog.Builder(this)
                .setTitle("Jump to Time")
                .setMessage("Enter a time (mm:ss)")
                .setView(input)
                .setPositiveButton("Go", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        Long ms = parseTime(input.getText().toString().trim());
                        if (ms != null && player != null) {
                            long len = player.getLength();
                            if (ms < 0) ms = 0L;
                            if (len > 0 && ms > len) ms = len;
                            player.setTime(ms);
                        }
                        pokeControls();
                    }
                })
                .setNegativeButton("Cancel", null)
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
        String[] names = {"15 minutes", "30 minutes", "60 minutes", "Off"};
        new AlertDialog.Builder(this)
                .setTitle("Sleep timer")
                .setItems(names, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        if (sleepRunnable != null) handler.removeCallbacks(sleepRunnable);
                        sleepRunnable = null;
                        // 4.1: the tools row shows the timer while it's set.
                        if (btnSleep != null) btnSleep.setText(which < minutes.length ? minutes[which] + " min" : "");
                        if (which < minutes.length) {
                            final int mins = minutes[which];
                            sleepRunnable = new Runnable() {
                                @Override public void run() {
                                    if (player != null && player.isPlaying()) {
                                        userPaused = true;
                                        player.pause();
                                        savePosition();
                                    }
                                    if (btnSleep != null) btnSleep.setText("");
                                    showControls();
                                }
                            };
                            handler.postDelayed(sleepRunnable, mins * 60L * 1000L);
                            showCenterChip("Sleep timer: " + mins + " min", 0, 1500);
                        }
                        pokeControls();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** Video information: filename, duration, current time, audio /
     *  subtitle track names. Resolution is NOT shown: MediaPlayer has
     *  no getVideoSize in the libVLC 3.6.5 AAR (verified with javap —
     *  only getVideoScale/getVideoTracks exist), so it is omitted
     *  rather than faked. */
    private void showVideoInfoDialog() {
        StringBuilder sb = new StringBuilder();
        sb.append("File: ").append(title == null ? "" : title).append("\n");
        if (player != null) {
            long len = player.getLength();
            long t = player.getTime();
            sb.append("Duration: ").append(len > 0 ? fmt(len) : "—").append("\n");
            sb.append("Current time: ").append(fmt(t)).append("\n");
            sb.append("Audio track: ").append(trackName(player.getAudioTracks(), player.getAudioTrack())).append("\n");
            sb.append("Subtitle track: ").append(trackName(player.getSpuTracks(), player.getSpuTrack()));
        }
        new AlertDialog.Builder(this)
                .setTitle("Video information")
                .setMessage(sb.toString())
                .setPositiveButton("OK", null)
                .show();
    }

    private static String trackName(MediaPlayer.TrackDescription[] tracks, int current) {
        if (current == -1) return "Disabled";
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
            if (!anyAudio) addTrackNote(audioCol, "No audio tracks");
            addTrackRow(audioCol, "Disable track", currentAudio == -1, () -> {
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
            if (!anySub) addTrackNote(subCol, "No subtitles in this video");
            addTrackRow(subCol, "Off", currentSpu == -1, () -> {
                pickSub(-1);
                dialog.dismiss();
            });
            dialog.setOnShowListener(d -> hideSystemUi());
            dialog.show();
        } catch (Exception e) {
            showErrorDialog("Could not list tracks");
        }
    }

    private static String trackLabel(MediaPlayer.TrackDescription t) {
        return (t.name == null || t.name.isEmpty()) ? "Track " + t.id : t.name;
    }

    private void addTrackRow(LinearLayout col, String name, boolean selected, final Runnable onPick) {
        View row = getLayoutInflater().inflate(R.layout.item_track_row, col, false);
        TextView n = row.findViewById(R.id.trackName);
        n.setText(name);
        ((TextView) row.findViewById(R.id.trackCheck)).setText(selected ? "\u2713" : "");
        row.setActivated(selected);
        if (selected) n.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.player_track_on_fg));
        row.setContentDescription(name + (selected ? ", selected" : ""));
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
        trackSwitching = true;
        try { player.setAudioTrack(id); } catch (Exception e) { NexLog.survived("switch audio track", e); }
        // v4.0.2: remember for the file; v4.0.3: and for the folder.
        saveFileAudioPick(id);
        saveFolderAudioPick(id);
        pokeControls();
    }

    private void pickSub(int id) {
        if (player == null) return;
        trackSwitching = true;
        try { player.setSpuTrack(id); } catch (Exception e) { NexLog.survived("switch subtitle track", e); }
        // v1.3: remember for the folder; v4.0.2: and for the file.
        saveFolderSubtitlePick(id);
        saveFileSubPick(id);
        pokeControls();
    }

    /** v4.0.2: remember the audio track the user just picked, by
     *  NAME, for this file — reopening the file will auto-select the
     *  same-named track. "Disable track" is remembered as VALUE_OFF.
     *  A track with no real name is NOT stored: the "Track N"
     *  fallback is really an index, and track indices differ between
     *  files, so storing it would mis-select later. */
    private void saveFileAudioPick(int trackId) {
        if (historyKey == null || historyKey.isEmpty()) return;
        if (trackPrefs == null || player == null) return;
        try {
            if (trackId == -1) {
                trackPrefs.setAudio(historyKey, TrackPrefs.VALUE_OFF);
                return;
            }
            String name = trackName(player.getAudioTracks(), trackId);
            if (name == null) return;
            name = name.trim();
            if (name.isEmpty() || name.startsWith("Track ")) return;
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
    private void saveFolderAudioPick(int trackId) {
        if (folderUri == null || folderUri.isEmpty()) return;
        if (folderAudio == null || player == null) return;
        try {
            if (trackId == -1) {
                folderAudio.set(folderUri, FolderAudioPrefs.VALUE_OFF);
                return;
            }
            String name = trackName(player.getAudioTracks(), trackId);
            if (name == null) return;
            name = name.trim();
            if (name.isEmpty() || name.startsWith("Track ")) return;
            folderAudio.set(folderUri, name);
        } catch (Exception e) { NexLog.survived("remember folder audio choice", e); }
    }

    /** v4.0.2: remember the subtitle track the user just picked, by
     *  NAME, for this file — same rules as saveFileAudioPick. The
     *  per-folder memory (saveFolderSubtitlePick) is still written
     *  too, so a later episode in the same folder still inherits
     *  the pick when it has no per-file pick of its own. */
    private void saveFileSubPick(int trackId) {
        if (historyKey == null || historyKey.isEmpty()) return;
        if (trackPrefs == null || player == null) return;
        try {
            if (trackId == -1) {
                trackPrefs.setSub(historyKey, TrackPrefs.VALUE_OFF);
                return;
            }
            String name = trackName(player.getSpuTracks(), trackId);
            if (name == null) return;
            name = name.trim();
            if (name.isEmpty() || name.startsWith("Track ")) return;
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
    private void saveFolderSubtitlePick(int trackId) {
        if (folderUri == null || folderUri.isEmpty()) return;
        if (folderSubs == null || player == null) return;
        try {
            if (trackId == -1) {
                folderSubs.set(folderUri, FolderSubtitlePrefs.VALUE_OFF);
                return;
            }
            String name = trackName(player.getSpuTracks(), trackId);
            if (name == null) return;
            name = name.trim();
            if (name.isEmpty() || name.startsWith("Track ")) return;
            folderSubs.set(folderUri, name);
        } catch (Exception e) { NexLog.survived("remember folder subtitle choice", e); }
    }

    private void showErrorDialog(String message) {
        try {
            new AlertDialog.Builder(this)
                    .setTitle("NexPlayer")
                    .setMessage(message)
                    .setPositiveButton("OK", new DialogInterface.OnClickListener() {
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
                history.savePosition(historyKey, player.getTime(), player.getLength());
            } catch (Exception e) { NexLog.survived("save resume position", e); }
        }
    }

    private static String fmt(long ms) {
        long s = ms / 1000;
        if (s >= 3600) return String.format("%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60);
        return String.format("%d:%02d", s / 60, s % 60);
    }

    @Override protected void onResume() {
        super.onResume();
        applySeekStep();
        // v8: re-assert the Settings orientation every time the player
        // comes back, so the player genuinely stays landscape fullscreen.
        applyOrientation();
        hideSystemUi();
        // v15: the old 500 ms onResume trigger for
        // checkLandscapeFallback is DELETED — it raced the system
        // rotation and could rotate the root in-app while the rotation
        // was still in flight (the vertical-filename flash). The
        // fallback now runs only from maybeStartPlayback's safety net,
        // after the system has had 2 s to rotate on its own.
        // v7: an interruption (password manager, recorder, notification,
        // app switch) paused the player in onPause — resume it now,
        // unless the user paused deliberately (userPaused).
        if (autoPaused && player != null && !userPaused) {
            autoPaused = false;
            try { player.play(); } catch (Exception ignored) {}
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
    }

    @Override protected void onPause() {
        super.onPause();
        savePosition();
        // v7: remember WHY we paused. If the player was playing and the
        // user did not pause deliberately, this is an interruption —
        // auto-resume in onResume. A deliberate pause stays paused.
        if (player != null && player.isPlaying() && !userPaused) {
            autoPaused = true;
            player.pause();
        }
    }

    /** 4.1: true while the video views are detached (app in the
     *  background). Android destroys the SurfaceView's surface in
     *  onStop; libVLC kept drawing to the dead one, so coming back
     *  showed black while the audio/position carried on. */
    private boolean viewsDetached = false;

    @Override protected void onStop() {
        super.onStop();
        if (player != null && !viewsDetached) {
            try { player.detachViews(); viewsDetached = true; }
            catch (Exception e) { NexLog.survived("detach video views", e); }
        }
    }

    @Override protected void onStart() {
        super.onStart();
        if (player != null && viewsDetached && videoLayout != null) {
            viewsDetached = false;
            try {
                player.attachViews(videoLayout, null, true, false);
                // Restart the video output on the new surface: turn the
                // current video track off and on again.
                int vt = player.getVideoTrack();
                if (vt != -1) {
                    player.setVideoTrack(-1);
                    player.setVideoTrack(vt);
                }
                // Paused on purpose: redraw the current frame so the
                // screen isn't black until Play is pressed.
                if (userPaused) player.setTime(player.getTime());
            } catch (Exception e) {
                NexLog.survived("reattach video views", e);
            }
        }
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        trackSwitching = false;
        autoPaused = false;
        if (sleepRunnable != null) handler.removeCallbacks(sleepRunnable);
        handler.removeCallbacks(updater);
        handler.removeCallbacks(endSeekPreview);
        handler.removeCallbacks(autoSaveRunnable);
        handler.removeCallbacks(hideControlsRunnable);
        handler.removeCallbacks(hideChipRunnable);
        savePosition();
        if (player != null) {
            try { player.detachViews(); } catch (Exception ignored) {}
            player.release();
            player = null;
        }
        if (libVLC != null) {
            libVLC.release();
            libVLC = null;
        }
    }
}
