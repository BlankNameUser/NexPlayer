package neel.nex.player;

import android.content.Intent;
import android.database.Cursor;
import android.os.Build;
import android.provider.OpenableColumns;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.view.GestureDetector;
import android.view.ScaleGestureDetector;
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
 * Full design/history notes (v7 playback-quality fixes, player UI,
 * track preselection, retained-frame return) live in the identical
 * header carried by the Player*Chunk files; this copy was trimmed
 * in 5.0.2 to keep the file under the 599-line chunk limit.
 * Gestures (5.0.2): single tap toggles controls, double-tap
 * seeks/play-pauses, single-finger drag does nothing to the
 * picture and never seeks, two fingers pinch-zoom about the
 * focal point and pan the placement together, locked shows only
 * the lock icon.
 */
public class PlayerActivity extends PlayerLifecycleChunk {
    /** 5.1: module tool buttons and swipes (brightness/volume…). */
    private PlayerModuleControls moduleControls;
    /** 5.1: rebuild module tool buttons on every return, so a feature
     *  switched on or off on the Modules page applies at once. */
    @Override protected void onResume() {
        super.onResume();
        CastHeader.refresh(this,
                findViewById(R.id.btnCast), true);
        if (moduleControls != null)
            moduleControls.refreshToolButtons(
                    (android.widget.LinearLayout) findViewById(R.id.btnLockTool).getParent(),
                    hostTools());
    }

    /** The player's own tool-row buttons a module may replace, in row
     *  order (NexModulePlayerControls.TOOL_*). */
    private java.util.Map<String, android.widget.TextView> hostTools() {
        java.util.Map<String, android.widget.TextView> m = new java.util.LinkedHashMap<>();
        m.put("lock", findViewById(R.id.btnLockTool));
        m.put("aspect", findViewById(R.id.btnAspect));
        m.put("speed", findViewById(R.id.btnSpeed));
        m.put("sleep", findViewById(R.id.btnSleep));
        m.put("rotate", findViewById(R.id.btnRotate));
        return m;
    }

    @Override protected void applyModuleToolPadding(int padPx) {
        if (moduleControls != null) moduleControls.applyToolPadding(padPx);
    }

    @Override protected void addModuleSubtitleRows(android.widget.LinearLayout col,
                                                   Runnable closePanel) {
        if (moduleControls != null) moduleControls.addSubtitleRows(col, closePanel);
    }

    /** 5.1: playerShowLevel from a module. */
    boolean showModuleLevel(String kind, float level) {
        return moduleControls != null && moduleControls.showLevel(kind, level);
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        // Dimm keeps the black player surface, but its chrome accents
        // (seek, selected track, dialogs) use coral instead of blue.
        // Theme must be chosen before super.onCreate()/inflation.
        if (Themes.DIMM.equals(new Prefs(this).theme())) {
            setTheme(R.style.Theme_NexPlayer_Player_Dimm);
        }
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        // 6.0.3: parse the intent BEFORE orientation. When a
        // cast target is already known/connected this open
        // is a portrait controller, so latch that first and
        // landscape is never requested (the manifest no
        // longer forces landscape either — that rotated the
        // player landscape, then prepare() rotated it back).
        applyIntentExtras(getIntent());
        castPortraitLatch =
                PlayerCastMode.shouldRoute(this, vaultPlayback);
        // v8: orientation comes from Settings (landscape default,
        // automatic, portrait) — see applyOrientation().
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
        if (portraitCover != null && !castPortraitLatch
                && "landscape".equals(videoOrientation())
                && getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT) {
            portraitCover.setVisibility(View.VISIBLE);
        }
        // Immersive fullscreen for the whole session — the system bars
        // are never shown again in this activity (see hideSystemUi).
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        // Intent extras were parsed above, before orientation.
        // No first-run/welcome gate here: a direct external open
        // plays straight away, exactly like an internal one.
        // Cast screen is portrait: never cover it waiting
        // for a landscape rotation that must not happen.
        if (castPortraitLatch && portraitCover != null)
            portraitCover.setVisibility(View.GONE);
        if (vaultPlayback) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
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
        moduleControls = new PlayerModuleControls(this);
        btnSpeed.setOnClickListener(v -> { showSpeedDialog(); pokeControls(); });
        btnSleep.setOnClickListener(v -> { showSleepTimerDialog(); pokeControls(); });
        findViewById(R.id.btnRotate).setOnClickListener(v -> { toggleRotation(); pokeControls(); });
        findViewById(R.id.btnMore).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showMoreMenu(v); pokeControls(); }
        });
        // 5.4.17: cast icon back on the player top bar
        // (filled while a TV is selected). Picking a TV
        // here casts THIS file at its current position;
        // DISCONNECT in Displays returns to local play.
        android.widget.ImageButton btnCast =
                findViewById(R.id.btnCast);
        if (btnCast != null) {
            CastHeader.attach(this, btnCast, true);
            btnCast.setOnClickListener(v -> {
                pokeControls();
                if (vaultPlayback) return;
                savePosition();
                CastHostState.openDisplays(this, () -> {
                    seekedToResume = false;
                    prefTracksApplied = false;
                    startPlayback(forceSmb1, true);
                }, null);
            });
        }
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
        final long[] pinchEndedAt = {0L};
        // Single-finger drag guard: a drag must NEVER seek. A drag
        // that lifts and re-touches quickly used to trip the
        // double-tap detector and seek +-10 s, so any stream that
        // moved past touch slop poisons tap/double-tap handling
        // for a short window after it ends. Seek stays on the
        // seekbar and on genuine stationary double-taps only.
        final float[] touchDown = {0f, 0f};
        final boolean[] touchDragged = {false};
        final long[] dragEndedAt = {0L};
        final int touchSlop = android.view.ViewConfiguration.get(this)
                .getScaledTouchSlop();
        // Two fingers ONLY move the picture: pinch zooms about the
        // focal point and dragging both fingers pans the placement
        // in the same gesture. A single finger never pans (5.0.2:
        // it used to drag the whole frame around at >1x zoom).
        final float[] prevFocus = {0f, 0f};
        final boolean[] hasPrevFocus = {false};
        final ScaleGestureDetector pinch = new ScaleGestureDetector(this,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override public boolean onScaleBegin(ScaleGestureDetector d) {
                        prevFocus[0] = d.getFocusX();
                        prevFocus[1] = d.getFocusY();
                        hasPrevFocus[0] = true;
                        return true;
                    }
                    @Override public boolean onScale(ScaleGestureDetector d) {
                        float focusX = d.getFocusX(), focusY = d.getFocusY();
                        if (!hasPrevFocus[0]) {
                            prevFocus[0] = focusX; prevFocus[1] = focusY;
                            hasPrevFocus[0] = true;
                        }
                        float dx = focusX - prevFocus[0];
                        float dy = focusY - prevFocus[1];
                        prevFocus[0] = focusX; prevFocus[1] = focusY;
                        if (locked) return true;
                        // Pinch out zooms in (past Fill cover if
                        // wanted); pinch in back to 1.0 resets pan.
                        float oldZoom = userZoom;
                        float newZoom = Math.max(1f, Math.min(3f,
                                oldZoom * d.getScaleFactor()));
                        if (newZoom <= 1.01f) {
                            userZoom = 1f; userPanX = 0f; userPanY = 0f;
                        } else {
                            // Effective scale (clamped), so hitting
                            // the 1x/3x limit never jumps the pan;
                            // at the limit the focal drag still pans.
                            float s = oldZoom > 0f ? newZoom / oldZoom : 1f;
                            userPanX += dx;
                            userPanY += dy;
                            // Zoom about the focal point, not the
                            // centre: the picture point under the
                            // fingers stays under the fingers.
                            float cx = tapOverlay.getWidth() / 2f;
                            float cy = tapOverlay.getHeight() / 2f;
                            userPanX = (focusX - cx)
                                    - ((focusX - cx) - userPanX) * s;
                            userPanY = (focusY - cy)
                                    - ((focusY - cy) - userPanY) * s;
                            userZoom = newZoom;
                        }
                        applyUserZoom();
                        return true;
                    }
                    @Override public void onScaleEnd(ScaleGestureDetector d) {
                        hasPrevFocus[0] = false;
                        pinchEndedAt[0] = System.currentTimeMillis();
                        if (!locked) showCenterChip(
                                "Zoom " + Math.round(userZoom * 100) + "%", 0, 900);
                    }
                });
        final GestureDetector gestures = new GestureDetector(this,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override public boolean onDown(MotionEvent e) {
                        // Must return true, or the view stops delivering
                        // the rest of the gesture (double-tap would break).
                        return true;
                    }
                    @Override public boolean onScroll(MotionEvent e1, MotionEvent e2,
                            float distanceX, float distanceY) {
                        // Single-finger drag does NOTHING to the
                        // picture (no pan, no seek); placement is
                        // two-finger only, in the pinch listener.
                        // Consume every scroll so a drag never
                        // seeks and never falls through.
                        return true;
                    }
                    @Override public boolean onFling(MotionEvent e1,
                            MotionEvent e2, float velocityX, float velocityY) {
                        // A fling is a drag, never a seek.
                        return true;
                    }
                    @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                        if (System.currentTimeMillis() - pinchEndedAt[0] < 350) return true;
                        if (System.currentTimeMillis() - dragEndedAt[0] < 400) return true;
                        if (locked) toggleLockIcon();
                        else toggleControls();
                        return true;
                    }
                    @Override public boolean onDoubleTap(MotionEvent e) {
                        if (locked) { showLockTemporarily(); return true; }
                        // Second touch right after a drag/pinch is
                        // its tail, not a double-tap seek.
                        if (System.currentTimeMillis() - dragEndedAt[0] < 500) return true;
                        if (System.currentTimeMillis() - pinchEndedAt[0] < 500) return true;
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
        // No single-finger pan state at all (5.0.2): one finger
        // only feeds the drag guard below — a drag moves nothing,
        // never seeks, and poisons tap/double-tap briefly so its
        // tail cannot seek either. Lifting one pinch finger does
        // NOT hand the gesture to the remaining finger.
        tapOverlay.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent event) {
                // 5.1: module swipes see the stream first; they never
                // consume it (the drag guard below stops taps/seeks).
                if (moduleControls != null)
                    moduleControls.onTouch(event, v, locked, pinch.isInProgress());
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        touchDown[0] = event.getX();
                        touchDown[1] = event.getY();
                        touchDragged[0] = false;
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (event.getPointerCount() == 1
                                && Math.hypot(event.getX() - touchDown[0],
                                        event.getY() - touchDown[1]) > touchSlop) {
                            touchDragged[0] = true;
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (touchDragged[0]) {
                            dragEndedAt[0] = System.currentTimeMillis();
                            // Drag end may keep controls alive /
                            // flash the lock icon — nothing else.
                            if (locked) showLockTemporarily();
                            else pokeControls();
                        }
                        touchDragged[0] = false;
                        break;
                }
                pinch.onTouchEvent(event);
                return gestures.onTouchEvent(event) || pinch.isInProgress();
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
        fileSizeBytes = intent.getLongExtra(EXTRA_FILE_SIZE, 0);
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
        vaultPlayback = intent.getBooleanExtra(EXTRA_VAULT, false);
        castReopen = intent.getBooleanExtra(
                EXTRA_CAST_REOPEN, false) && !vaultPlayback;
        historyKey = vaultPlayback ? "vault" : SmbClient.stripCredentials(playUri);
        finalSaveDone = false;
        // v8: playback uses the SAME SMB engine that browsed the
        // folder successfully (BrowserActivity passes lastEngine).
        // No extra -> Prefer SMB 1, except an external open, which
        // is never SMB.
        if (intent.hasExtra(EXTRA_SMB_FORCE_V1)) {
            forceSmb1 = intent.getBooleanExtra(EXTRA_SMB_FORCE_V1, false);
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
        // Notification tap while the cast screen is already
        // up: nothing to reload or replace.
        if (intent.getBooleanExtra(EXTRA_CAST_REOPEN, false)
                && castMode != null) return;
        savePosition();
        cancelSeekPreview(true);
        handler.removeCallbacks(coalescedSeek);
        pendingSeekTarget = -1;
        pendingSeekPreview = false;
        setIntent(intent);
        applyIntentExtras(intent);
        // 6.0.3: a new item while a cast target is known
        // opens the portrait controller directly too.
        castPortraitLatch = castMode != null
                || PlayerCastMode.shouldRoute(this, vaultPlayback);
        applyOrientation();
        if (castPortraitLatch) hidePortraitCover();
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
