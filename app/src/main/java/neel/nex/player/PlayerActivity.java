package neel.nex.player;

import android.content.Intent;
import android.database.Cursor;
import android.os.Build;
import android.provider.OpenableColumns;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.view.GestureDetector;
import android.view.WindowManager;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;

import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.util.VLCVideoLayout;

import java.io.File;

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
public class PlayerActivity extends PlayerLifecycleChunk {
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
    protected boolean externalOpen = false;

    /** Read the launch intent into the playback fields. Internal
     *  launches carry extras (URI, title, subtitles, SMB login,
     *  folder); an external Open-with carries ACTION_VIEW with a
     *  content:// or file:// data URI and no extras — the title
     *  then comes from the provider / path, the folder (for the
     *  per-folder track memory) from a file:// parent when there
     *  is one, and SMB options stay off. Used by onCreate and by
     *  onNewIntent (singleTop: a second open while the player is
     *  on top). */
    protected void applyIntentExtras(Intent intent) {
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
        finalSaveDone = false;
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
    protected String externalTitle(Uri data) {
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
    protected void updateHeaderUi(Intent intent) {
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
    protected void applyCutoutMode() {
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
}
