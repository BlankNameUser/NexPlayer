package neel.nex.player;

import android.Manifest;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.Outline;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.text.InputType;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/**
 * v2.3-phone: the audio screen is now a REMOTE CONTROL for
 * AudioPlaybackService — it owns no engine any more.
 *
 * The bug this fixes (v2.2): the activity owned the libVLC
 * MediaPlayer and paused it in onPause, so music stopped the moment
 * the screen turned off OR the app was minimised. Original VLC keeps
 * audio playing (PlaybackService: foreground service + wake lock +
 * notification + MediaSession). Same here: the SERVICE plays, this
 * screen only shows it and drives it.
 *
 * What changed from v2.2:
 *   - onPause NO LONGER pauses anything. Screen off, app minimised,
 *     Back pressed — the music keeps playing in the service.
 *     Back closes only this screen (like VLC); the notification is
 *     how playback is stopped when the app is not open.
 *   - On bind (and on rebind after the app was minimised) the screen
 *     re-syncs to the service's LIVE track, position and play state —
 *     it never restarts the track and never resumes from a stale
 *     paused position.
 *   - Launched with a queue (tap a file in the browser) it hands the
 *     queue to the service; launched from the notification it just
 *     binds and shows whatever is playing. singleTop + onNewIntent
 *     so a second tap never stacks a second screen or a second
 *     player.
 *   - The notification permission (Android 13+) is asked once, in
 *     plain words, when the audio player first starts — playback
 *     itself never waits on it (foreground-service notifications
 *     still show without it).
 *
 * Everything else is v2.2 as it was: big cover + title/artist/album
 * (from the service's parse), seek bar, prev/play/next, the folder
 * queue below, portrait-locked, no video surface anywhere.
 * PlayerActivity (video) is untouched — video still pauses on
 * background, exactly as before.
 */
public class AudioPlayerActivity extends ThemedActivity {

    public static final String EXTRA_URI = "uri";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_QUEUE_URIS = "queue_uris";
    public static final String EXTRA_QUEUE_TITLES = "queue_titles";
    public static final String EXTRA_FOLDER_URI = "folder_uri";
    public static final String EXTRA_SMB_USER = "smb_user";
    public static final String EXTRA_SMB_PASS = "smb_pass";
    public static final String EXTRA_SMB_FORCE_V1 = "smb_force_v1";
    public static final String EXTRA_SMB_DOMAIN = "smb_domain";

    private static final int REQ_NOTIF = 101;

    private AudioPlaybackService service;
    private boolean bound = false;
    private boolean finishingFromError = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean userSeeking = false;

    private ImageView cover;
    private ImageView backdrop;
    /** Artwork the backdrop currently shows (identity — blur is
     *  applied once per artwork change, never per frame), and the
     *  cached pre-blurred copy used below API 31. */
    private Bitmap backdropArt;
    private Bitmap backdropBlurred;
    private int accentColor;
    private int accentFgColor;
    private TextView tvTitle, tvArtist, tvAlbum, tvTimeCurrent, tvTimeTotal, tvTrackIndex;
    private SeekBar seekBar;
    private ImageButton btnPlayPause;
    private RecyclerView queueList;
    private QueueAdapter queueAdapter;
    private View queuePanel;
    private View controlsPanel;
    private AudioBadgeFlowLayout qualityRow;
    /** 4.5.0 sleep pill (centred in the seek-time row) and the
     *  text it currently shows, so the 500 ms updater only touches
     *  the view when the displayed second/minute actually changes. */
    private TextView btnSleep;
    private String sleepShownText;
    private AlertDialog sleepDialog;

    // 4.1.4 atomic track switch. shownGen is the generation the
    // card currently displays, whole; awaitingGen is a newer
    // generation whose parse has not landed yet — the old card
    // stays up, coherent and frozen, until the new track's state
    // is complete, then the whole card swaps in one crossfade.
    // interimShown means the wait timed out and a coherent
    // filename/unknown/🎵-tile card for the new track is up while
    // its parse finishes. displayedIndex is the queue highlight
    // that belongs to the shown card (not the service's live
    // index, which moves first).
    private int shownGen = -1;
    private int awaitingGen = -1;
    private boolean interimShown = false;
    private int displayedIndex = -1;
    private int fadeToken = 0;
    /** Snapshot being crossfaded to; a same-track refinement that
     *  lands mid-fade replaces it, so the swap still renders the
     *  newest whole state. */
    private AudioPlaybackService.TrackSnapshot fadeSnapshot;
    private static final long AWAIT_METADATA_MS = 700L;
    private final Runnable awaitTimeout = new Runnable() {
        @Override public void run() {
            if (service == null || awaitingGen < 0) return;
            AudioPlaybackService.TrackSnapshot s = service.getSnapshot();
            if (s.generation != awaitingGen) return;
            if (s.ready) {
                awaitingGen = -1;
                crossfadeTo(s);
            } else {
                // Parse is slow (SMB): show the new track's own
                // coherent interim card rather than the old track
                // indefinitely. Still awaiting the final swap.
                interimShown = true;
                renderSnapshot(s);
            }
        }
    };

    private final Runnable updater = new Runnable() {
        @Override public void run() {
            if (service != null) {
                // Times belong to the SHOWN track: while a switch
                // is awaiting its metadata (old card held), the
                // clock freezes with that card instead of running
                // the new track's position under the old title.
                // Duration is the current generation's known
                // length only — never the outgoing track's.
                boolean frozen = awaitingGen >= 0 && !interimShown;
                if (!frozen && shownGen == service.getTrackGeneration()) {
                    long len = service.getKnownLength();
                    long t = service.getDisplayPosition();
                    if (!userSeeking) {
                        seekBar.setMax((int) Math.max(0L, len));
                        seekBar.setProgress((int) Math.min(t, Math.max(0L, len)));
                        tvTimeCurrent.setText(fmt(t));
                        tvTimeTotal.setText(fmt(len));
                    }
                }
                setPlayIcon(service.isPlaying());
                updateSleepPill();
            }
            handler.postDelayed(this, 500);
        }
    };

    private final AudioPlaybackService.PlaybackListener listener =
            new AudioPlaybackService.PlaybackListener() {
        @Override public void onTrackChanged() { onTrackSwitched(); }
        @Override public void onPlayStateChanged(boolean playing) { setPlayIcon(playing); }
        @Override public void onMetadataChanged() { onMetadataArrived(); }
        @Override public void onError(String message) { showErrorDialog(message); }
        @Override public void onQueueEnded() {
            // Last track finished — the service stopped itself.
            finish();
        }
        @Override public void onSleepTimerChanged() { updateSleepPill(); }
        @Override public void onStopped() {
            // Explicit stop (notification, lock screen, in-app
            // Stop): playback is over, so this screen closes too
            // instead of showing a dead player.
            if (!isFinishing()) finish();
        }
    };

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((AudioPlaybackService.LocalBinder) binder).getService();
            bound = true;
            service.setListener(listener);
            syncAll();
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            bound = false;
            service = null;
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Audio never rotates: portrait, always. (Video forces
        // landscape from Settings; this screen ignores that setting
        // entirely — it is not a video.)
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        setContentView(R.layout.activity_audio_player);
        View root = findViewById(R.id.audioRoot);
        if (root != null) root.setKeepScreenOn(true);
        setupEdgeToEdge();
        accentColor = Themes.color(this, R.attr.nexAccent);
        accentFgColor = Themes.color(this, R.attr.nexAccentFg);

        askNotificationPermissionOnce();

        cover = findViewById(R.id.audioCover);
        backdrop = findViewById(R.id.audioBackdrop);
        roundCoverCorners();
        tvTitle = findViewById(R.id.audioTitle);
        tvArtist = findViewById(R.id.audioArtist);
        tvAlbum = findViewById(R.id.audioAlbum);
        tvTimeCurrent = findViewById(R.id.audioTimeCurrent);
        tvTimeTotal = findViewById(R.id.audioTimeTotal);
        tvTrackIndex = findViewById(R.id.audioTrackIndex);
        seekBar = findViewById(R.id.audioSeekBar);
        btnPlayPause = findViewById(R.id.audioPlayPause);
        queueList = findViewById(R.id.audioQueue);
        queuePanel = findViewById(R.id.audioQueuePanel);
        controlsPanel = findViewById(R.id.audioControlsPanel);
        qualityRow = findViewById(R.id.audioQualityRow);
        btnSleep = findViewById(R.id.audioSleep);
        if (btnSleep != null) {
            // Same glass tile as the badges, with a ripple so the
            // tap registers visually like every other control.
            // 4.5.1: ripple masked to the pill's r12 shape, so the
            // press overlay never spills square over its corners.
            GradientDrawable sleepMask = new GradientDrawable();
            sleepMask.setShape(GradientDrawable.RECTANGLE);
            sleepMask.setCornerRadius(12f * getResources().getDisplayMetrics().density);
            sleepMask.setColor(0xFFFFFFFF);
            btnSleep.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(0x33FFFFFF),
                    getDrawable(R.drawable.audio_badge_bg), sleepMask));
            btnSleep.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showSleepTimerDialog(); }
            });
        }
        // Resting cover before the first snapshot: the 🎵 tile,
        // never the old notes placeholder.
        if (cover != null) {
            Bitmap tile = AudioEmojiIcon.coverTileBitmap(this, accentFgColor);
            if (tile != null) cover.setImageBitmap(tile);
        }

        // Back closes ONLY this screen — the music keeps playing in
        // the service (like VLC). Stop from the notification, or
        // pause here and stop there.
        findViewById(R.id.audioBack).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        // In-app Stop: the same full stop as the notification
        // action. onStopped finishes this screen.
        View stopBtn = findViewById(R.id.audioStop);
        if (stopBtn != null) {
            stopBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (service != null) service.stopPlayback();
                    else finish();
                }
            });
        }
        btnPlayPause.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) service.togglePlayPause();
            }
        });
        findViewById(R.id.audioPrev).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) service.playPrev();
            }
        });
        findViewById(R.id.audioNext).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) service.playNext();
            }
        });
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {}
            @Override public void onStartTrackingTouch(SeekBar sb) { userSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                userSeeking = false;
                if (service != null) service.seekTo(sb.getProgress());
            }
        });

        // Theme accent (blue in White/Dark, deep coral in Dimm) for
        // the seek bar and the play/pause disc, so the frosted UI
        // follows the chosen theme like every other screen.
        ColorStateList accentTint = ColorStateList.valueOf(accentColor);
        seekBar.setProgressTintList(accentTint);
        seekBar.setThumbTintList(accentTint);
        GradientDrawable disc = new GradientDrawable();
        disc.setShape(GradientDrawable.OVAL);
        disc.setColor(accentFgColor);
        // 4.5.1: ripple masked to the disc, no square corner spill.
        GradientDrawable discMask = new GradientDrawable();
        discMask.setShape(GradientDrawable.OVAL);
        discMask.setColor(0xFFFFFFFF);
        btnPlayPause.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x33FFFFFF), disc, discMask));

        queueAdapter = new QueueAdapter();
        queueList.setLayoutManager(new LinearLayoutManager(this));
        queueList.setAdapter(queueAdapter);

        // Hand the queue to the service (if this launch carries one),
        // then bind to it. The service starts playing; the activity
        // only watches.
        forwardQueueToService(getIntent());
        handler.post(updater);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        // A second tap while this screen is already open (singleTop):
        // the new queue goes to the SAME service — never a second
        // player, never a stacked screen.
        forwardQueueToService(intent);
    }

    /** The launch intent carries a queue only when the user tapped a
     *  file (browser) — the notification's content intent carries
     *  none, and then this is a no-op: the service keeps playing
     *  whatever it already has. */
    private void forwardQueueToService(Intent intent) {
        if (intent == null) return;
        if (intent.hasExtra(EXTRA_URI)) {
            Intent qi = new Intent(intent);
            qi.setClass(this, AudioPlaybackService.class);
            qi.setAction(AudioPlaybackService.ACTION_PLAY_QUEUE);
            AudioPlaybackService.startQueue(this, qi);
            return;
        }
        // Opened from another app (Files, a browser download…) via the
        // audio/* VIEW filter: play that one file. The URI grant that
        // came with the intent covers this package, service included.
        if (Intent.ACTION_VIEW.equals(intent.getAction())
                && intent.getData() != null) {
            Uri data = intent.getData();
            if ((intent.getFlags() & Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0) {
                try {
                    getContentResolver().takePersistableUriPermission(data,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Exception ignored) {}
            }
            Intent qi = new Intent(this, AudioPlaybackService.class);
            qi.setAction(AudioPlaybackService.ACTION_PLAY_QUEUE);
            qi.putExtra(EXTRA_URI, data.toString());
            qi.putExtra(EXTRA_TITLE, displayNameFor(data));
            AudioPlaybackService.startQueue(this, qi);
        }
    }

    /** Human title for an externally-opened audio URI. */
    private String displayNameFor(Uri data) {
        if ("content".equals(data.getScheme())) {
            Cursor c = null;
            try {
                c = getContentResolver().query(data,
                        new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
                if (c != null && c.moveToFirst()) {
                    String name = c.getString(0);
                    if (name != null && !name.trim().isEmpty()) return name.trim();
                }
            } catch (Exception ignored) {
            } finally {
                if (c != null) c.close();
            }
        }
        String segment = data.getLastPathSegment();
        return segment == null || segment.isEmpty()
                ? getString(R.string.audio_now_playing) : segment;
    }

    // ------------------------------------------------------------ window

    /**
     * Edge-to-edge over the frosted artwork: transparent bars, layout
     * into the display cutout (shortEdges, API 28+), and insets
     * padding on the content so "Now playing" and the queue are
     * never clipped by the notch or the gesture area. Replaces the
     * old fullscreen Player theme behaviour that pushed the header
     * under the notch behind a black strip.
     */
    private void setupEdgeToEdge() {
        Window window = getWindow();
        // The manifest theme (Theme.NexPlayer.Player) is fullscreen;
        // audio is not — clear it so the status bar area is ours to
        // lay out into instead of a black strip over the header.
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(lp);
        }
        WindowInsetsControllerCompat bars =
                WindowCompat.getInsetsController(window, window.getDecorView());
        bars.setAppearanceLightStatusBars(false);
        bars.setAppearanceLightNavigationBars(false);

        final View content = findViewById(R.id.audioContent);
        if (content == null) return;
        final int baseLeft = content.getPaddingLeft();
        final int baseTop = content.getPaddingTop();
        final int baseRight = content.getPaddingRight();
        final int baseBottom = content.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(content,
                new androidx.core.view.OnApplyWindowInsetsListener() {
                    @Override public WindowInsetsCompat onApplyWindowInsets(
                            View v, WindowInsetsCompat insets) {
                        Insets sys = insets.getInsets(
                                WindowInsetsCompat.Type.systemBars());
                        Insets cut = insets.getInsets(
                                WindowInsetsCompat.Type.displayCutout());
                        content.setPadding(baseLeft + cut.left,
                                baseTop + Math.max(sys.top, cut.top),
                                baseRight + cut.right,
                                baseBottom + sys.bottom);
                        return WindowInsetsCompat.CONSUMED;
                    }
                });
        ViewCompat.requestApplyInsets(content);
    }

    /** Rounded cover corners (the background shape alone does not
     *  clip the artwork bitmap). */
    private void roundCoverCorners() {
        if (cover == null) return;
        final float radius = 20f * getResources().getDisplayMetrics().density;
        cover.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        cover.setClipToOutline(true);
    }

    /**
     * Frosted backdrop: artwork zoomed full-screen and blurred.
     * API 31+ uses a RenderEffect blur on the backdrop view (GPU,
     * re-rendered only when the artwork changes). Below that, a
     * tiny downscaled copy of the art is stretched back up with
     * filtering — the classic cheap blur — cached per artwork. The
     * scrim in the layout darkens either result for text contrast.
     */
    private void applyBackdrop(Bitmap art) {
        if (backdrop == null || art == backdropArt) return;
        backdropArt = art;
        if (art == null) {
            backdrop.setImageDrawable(null);
            backdrop.setScaleX(1f);
            backdrop.setScaleY(1f);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                backdrop.setRenderEffect(null);
            }
            recycleBackdropBlur();
            return;
        }
        // Zoomed a little past the edges so the blur never shows a
        // hard artwork border.
        backdrop.setScaleX(1.18f);
        backdrop.setScaleY(1.18f);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            backdrop.setImageBitmap(art);
            float radius = 48f * getResources().getDisplayMetrics().density;
            backdrop.setRenderEffect(RenderEffect.createBlurEffect(
                    radius, radius, Shader.TileMode.CLAMP));
            recycleBackdropBlur();
        } else {
            Bitmap blurred = downscaleBlur(art);
            recycleBackdropBlur();
            backdropBlurred = blurred;
            BitmapDrawable drawable = new BitmapDrawable(getResources(), blurred);
            drawable.setFilterBitmap(true);
            backdrop.setImageDrawable(drawable);
        }
    }

    private void recycleBackdropBlur() {
        if (backdropBlurred != null && backdropBlurred != backdropArt) {
            backdropBlurred.recycle();
        }
        backdropBlurred = null;
    }

    /** Two-pass downscale blur for pre-API-31 devices. */
    private static Bitmap downscaleBlur(Bitmap art) {
        int w = Math.max(1, art.getWidth());
        int h = Math.max(1, art.getHeight());
        int smallW = 36;
        int smallH = Math.max(1, Math.round(smallW * (h / (float) w)));
        Bitmap small = Bitmap.createScaledBitmap(art, smallW, smallH, true);
        Bitmap softer = Bitmap.createScaledBitmap(small, smallW * 2, smallH * 2, true);
        if (softer != small) small.recycle();
        return softer;
    }

    @Override protected void onStart() {
        super.onStart();
        Intent i = new Intent(this, AudioPlaybackService.class);
        bindService(i, connection, Context.BIND_AUTO_CREATE);
    }

    @Override protected void onStop() {
        super.onStop();
        // Unbind only — the service is started, so unbinding does
        // NOT stop playback. Screen off / minimised keeps playing.
        if (bound) {
            if (service != null) service.clearListener();
            try { unbindService(connection); } catch (Exception ignored) {}
            bound = false;
            service = null;
        }
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (sleepDialog != null) { sleepDialog.dismiss(); sleepDialog = null; }
        handler.removeCallbacks(updater);
        handler.removeCallbacks(awaitTimeout);
        fadeToken++;
        if (controlsPanel != null) controlsPanel.animate().cancel();
        if (cover != null) cover.animate().cancel();
        // Deliberately NO player release here — the service owns the
        // engine now. Destroying this screen never stops the music.
    }

    // ------------------------------------------------------------ sync
    /** Full re-sync from the service's LIVE state on bind. Goes
     *  through the same atomic path as a track switch: if the
     *  current track's parse is still in flight and a card is
     *  already up, it is held; on a fresh screen the interim card
     *  renders at once (there is no old track to hold). */
    private void syncAll() {
        onTrackSwitched();
        // Rebind after backgrounding: the timer kept counting in
        // the service — show its live remainder, not a stale one.
        updateSleepPill();
    }

    /** A new track (or a rebind) arrived. If its metadata is
     *  already final, swap now; otherwise hold the current card
     *  whole — title, artist, badges, cover and times frozen
     *  together — until the parse lands or the wait times out.
     *  This is what kills the mixed frame: the new title never
     *  appears over the old cover, badges or duration, and no
     *  placeholder flashes for a track that has art. */
    private void onTrackSwitched() {
        if (service == null) return;
        AudioPlaybackService.TrackSnapshot s = service.getSnapshot();
        handler.removeCallbacks(awaitTimeout);
        cancelFade();
        if (s.ready || shownGen < 0 || s.generation == shownGen) {
            awaitingGen = -1;
            interimShown = false;
            renderSnapshot(s);
            return;
        }
        awaitingGen = s.generation;
        interimShown = false;
        handler.postDelayed(awaitTimeout, AWAIT_METADATA_MS);
    }

    /** Metadata/quality/duration arrived for some generation.
     *  Only the awaited generation (once ready) or the shown
     *  generation may touch the card; anything else is a stale
     *  result for a track already skipped past. */
    private void onMetadataArrived() {
        if (service == null) return;
        AudioPlaybackService.TrackSnapshot s = service.getSnapshot();
        if (s.generation == awaitingGen) {
            if (!s.ready) return; // held until the whole state lands
            handler.removeCallbacks(awaitTimeout);
            awaitingGen = -1;
            interimShown = false;
            crossfadeTo(s);
        } else if (fadeSnapshot != null && s.generation == fadeSnapshot.generation) {
            fadeSnapshot = s;
        } else if (s.generation == shownGen) {
            // Same track refinement (badges, duration): still one
            // whole-snapshot render, just without the crossfade.
            renderSnapshot(s);
        }
    }

    /** Clean whole-card crossfade: cover + controls fade out
     *  together, the snapshot swaps in while invisible, then both
     *  fade back. Single view hierarchy, so text never overlaps
     *  text. A newer switch cancels this via fadeToken. */
    private void crossfadeTo(final AudioPlaybackService.TrackSnapshot s) {
        if (controlsPanel == null || cover == null || shownGen < 0
                || s.generation == shownGen) {
            renderSnapshot(s);
            return;
        }
        final int token = ++fadeToken;
        fadeSnapshot = s;
        cover.animate().alpha(0f).setDuration(70).start();
        controlsPanel.animate().alpha(0f).setDuration(70)
                .setListener(new AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(Animator animation) {
                        if (token != fadeToken) return;
                        AudioPlaybackService.TrackSnapshot latest =
                                fadeSnapshot != null ? fadeSnapshot : s;
                        fadeSnapshot = null;
                        renderSnapshot(latest);
                        cover.animate().alpha(1f).setDuration(130).start();
                        controlsPanel.animate().alpha(1f).setDuration(130)
                                .setListener(null).start();
                    }
                }).start();
    }

    private void cancelFade() {
        fadeToken++;
        fadeSnapshot = null;
        if (cover != null) {
            cover.animate().cancel();
            cover.setAlpha(1f);
        }
        if (controlsPanel != null) {
            controlsPanel.animate().cancel();
            controlsPanel.setAlpha(1f);
        }
    }

    /**
     * Render one snapshot in a single frame: title, artist, album,
     * cover, backdrop, badges, queue highlight, track index,
     * position/duration and play state all come from the same
     * generation. Nothing here reads the service's live fields, so
     * a render can never straddle two tracks.
     */
    private void renderSnapshot(AudioPlaybackService.TrackSnapshot s) {
        boolean trackChanged = s.generation != shownGen;
        shownGen = s.generation;
        displayedIndex = s.index;
        if (tvTitle != null) tvTitle.setText(s.title == null ? "" : s.title);
        if (tvArtist != null) {
            tvArtist.setText((s.artist == null || s.artist.trim().isEmpty())
                    ? getString(R.string.audio_unknown_artist) : s.artist.trim());
        }
        if (tvAlbum != null) {
            // No album tag: the line goes away instead of showing
            // a filler "Unknown album" under every such track.
            boolean hasAlbum = s.album != null && !s.album.trim().isEmpty();
            tvAlbum.setVisibility(hasAlbum ? View.VISIBLE : View.GONE);
            if (hasAlbum) tvAlbum.setText(s.album.trim());
        }
        if (cover != null) {
            if (s.art != null) {
                cover.setImageBitmap(s.art);
            } else {
                Bitmap tile = AudioEmojiIcon.coverTileBitmap(this, accentFgColor);
                if (tile != null) cover.setImageBitmap(tile);
            }
        }
        applyBackdrop(s.art);
        syncQualityBadges(s.badges);
        if (seekBar != null && !userSeeking) {
            seekBar.setMax((int) Math.max(0L, s.durationMs));
            seekBar.setProgress((int) Math.min(s.positionMs,
                    Math.max(0L, s.durationMs)));
        }
        if (tvTimeCurrent != null) tvTimeCurrent.setText(fmt(s.positionMs));
        if (tvTimeTotal != null) tvTimeTotal.setText(fmt(s.durationMs));
        if (tvTrackIndex != null) {
            tvTrackIndex.setText(s.queueSize > 0
                    ? getString(R.string.audio_track_index, s.index + 1, s.queueSize)
                    : "");
        }
        sizeQueuePanel(s.queueSize);
        if (queueAdapter != null) queueAdapter.notifyDataSetChanged();
        if (trackChanged && queueList != null) {
            final int index = s.index;
            queueList.post(new Runnable() {
                @Override public void run() {
                    if (queueList != null) queueList.scrollToPosition(index);
                }
            });
        }
        setPlayIcon(s.playing);
    }

    /** Real quality badges from the snapshot (format/lossless, bit
     *  depth, sample rate, bitrate) as a stretched grid filling
     *  the panel width. Hidden until at least one real value is
     *  known — never a placeholder, never the previous track's
     *  badges (they arrive inside the same snapshot as the title). */
    private void syncQualityBadges(java.util.ArrayList<String> badges) {
        if (qualityRow == null) return;
        qualityRow.removeAllViews();
        if (badges == null || badges.isEmpty()) {
            qualityRow.setVisibility(View.GONE);
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < badges.size(); i++) {
            TextView chip = new TextView(this);
            chip.setText(badges.get(i));
            chip.setTextSize(11f);
            chip.setTypeface(Typeface.DEFAULT_BOLD);
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
            // Format cell leads in the theme accent (deep coral in
            // Dimm, blue in White/Dark — same attr as the seek
            // bar); the measured values stay neutral on the glass.
            chip.setTextColor(i == 0 ? accentColor : 0xFFE8EAED);
            chip.setBackgroundResource(R.drawable.audio_badge_bg);
            chip.setPadding(Math.round(8 * density), Math.round(6 * density),
                    Math.round(8 * density), Math.round(6 * density));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.setMarginStart(Math.round(8 * density));
            lp.bottomMargin = Math.round(8 * density);
            chip.setLayoutParams(lp);
            qualityRow.addView(chip);
        }
        qualityRow.setVisibility(View.VISIBLE);
    }

    /** Up next takes only the height its rows need, and less of
     *  it than before (4.1.4: max 3 rows on tall screens, 2
     *  otherwise, 40dp rows — the cover gets the height back). A
     *  single track hides the panel outright; a long queue scrolls
     *  inside its cap. */
    private void sizeQueuePanel(int count) {
        if (queuePanel == null || queueList == null) return;
        if (count <= 1) {
            queuePanel.setVisibility(View.GONE);
            return;
        }
        queuePanel.setVisibility(View.VISIBLE);
        float density = getResources().getDisplayMetrics().density;
        int heightDp = Math.round(
                getResources().getDisplayMetrics().heightPixels / density);
        int maxRows = heightDp >= 800 ? 3 : 2;
        int rows = Math.min(count, maxRows);
        ViewGroup.LayoutParams lp = queueList.getLayoutParams();
        lp.height = Math.round(rows * 40 * density); // audio_queue_row is 40dp
        queueList.setLayoutParams(lp);
    }

    private void setPlayIcon(boolean playing) {
        if (btnPlayPause != null) {
            btnPlayPause.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
            btnPlayPause.setContentDescription(getString(
                    playing ? R.string.audio_pause : R.string.audio_play));
        }
    }

    // ------------------------------------------------------------ sleep timer (4.5.0)

    /** Pill state from the service's live remainder: "Sleep" in
     *  neutral glass when off; remaining time in the theme accent
     *  (deep coral in Dimm, blue in White/Dark) when on. Called by
     *  the existing 500 ms updater and on timer changes — no extra
     *  loop — and a no-op while the shown text is unchanged. */
    private void updateSleepPill() {
        if (btnSleep == null) return;
        long remaining = service == null ? 0L : service.getSleepRemainingMs();
        boolean active = remaining > 0L;
        String text = active ? fmtSleepRemaining(remaining)
                : getString(R.string.audio_sleep);
        if (text.equals(sleepShownText)) return;
        sleepShownText = text;
        btnSleep.setText(text);
        int color = active ? accentColor : 0xFFE8EAED;
        btnSleep.setTextColor(color);
        btnSleep.setCompoundDrawableTintList(ColorStateList.valueOf(
                active ? accentColor : 0xFFFFFFFF));
        btnSleep.setContentDescription(active
                ? getString(R.string.audio_sleep_desc_on,
                        (int) Math.max(1L, (remaining + 59_999L) / 60_000L))
                : getString(R.string.audio_sleep_desc_off));
    }

    /** Remaining as m:ss under an hour, h:mm at/above it (120 min
     *  reads 2:00), rounded up so a fresh 5-minute timer shows
     *  5:00, not 4:59. Compact enough to never crowd the seek
     *  times either side of the pill. */
    private static String fmtSleepRemaining(long remainingMs) {
        long totalSec = (remainingMs + 999L) / 1000L;
        if (totalSec >= 3600L) {
            return String.format(java.util.Locale.US, "%d:%02d",
                    totalSec / 3600L, (totalSec % 3600L) / 60L);
        }
        return String.format(java.util.Locale.US, "%d:%02d",
                totalSec / 60L, totalSec % 60L);
    }

    /** One plain dialog: type whole minutes, OK. Prefilled with
     *  the minutes left (selected, so typing replaces them) when a
     *  timer is already running; Turn off appears only then.
     *  Invalid input stays in the dialog with an inline error —
     *  the running timer, if any, is left exactly as it was. */
    private void showSleepTimerDialog() {
        if (isFinishing() || sleepDialog != null) return;
        final long remaining = service == null ? 0L
                : service.getSleepRemainingMs();
        final boolean active = remaining > 0L;
        float density = getResources().getDisplayMetrics().density;

        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setSingleLine(true);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setHint(R.string.audio_sleep_hint);
        input.setSelectAllOnFocus(true);
        if (active) {
            input.setText(String.valueOf(
                    Math.max(1L, (remaining + 59_999L) / 60_000L)));
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(24 * density);
        box.setPadding(pad, Math.round(8 * density), pad, 0);
        box.addView(input);

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(R.string.audio_sleep_timer)
                .setMessage(active
                        ? getString(R.string.audio_sleep_message_active,
                                (int) Math.max(1L,
                                        (remaining + 59_999L) / 60_000L))
                        : getString(R.string.audio_sleep_message))
                .setView(box)
                .setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(android.R.string.cancel, null);
        if (active) {
            builder.setNeutralButton(R.string.audio_sleep_turn_off,
                    new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int which) {
                            if (service != null) service.cancelSleepTimer();
                            updateSleepPill();
                        }
                    });
        }
        final AlertDialog dialog = builder.create();
        sleepDialog = dialog;
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) {
                if (sleepDialog == dialog) sleepDialog = null;
            }
        });
        dialog.show();
        // OK validates first and only dismisses on a good value —
        // the default button behaviour would close on any input.
        dialog.getButton(DialogInterface.BUTTON_POSITIVE)
                .setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        applySleepInput(dialog, input);
                    }
                });
        input.setOnEditorActionListener(
                new TextView.OnEditorActionListener() {
                    @Override public boolean onEditorAction(
                            TextView v, int actionId,
                            android.view.KeyEvent event) {
                        if (actionId == EditorInfo.IME_ACTION_DONE) {
                            applySleepInput(dialog, input);
                            return true;
                        }
                        return false;
                    }
                });
        input.requestFocus();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
    }

    private void applySleepInput(AlertDialog dialog, EditText input) {
        String raw = input.getText() == null ? ""
                : input.getText().toString().trim();
        long minutes = -1L;
        try {
            // Length-capped parse: a pasted wall of digits is
            // invalid input, never an overflow crash.
            if (!raw.isEmpty() && raw.length() <= 9) {
                minutes = Long.parseLong(raw);
            }
        } catch (NumberFormatException ignored) {
            minutes = -1L;
        }
        if (minutes < 1L || minutes > AudioPlaybackService.SLEEP_MAX_MINUTES) {
            input.setError(getString(R.string.audio_sleep_invalid));
            input.requestFocus();
            input.selectAll();
            return;
        }
        if (service == null
                || !service.setSleepTimerMinutes((int) minutes)) {
            input.setError(getString(R.string.audio_sleep_not_active));
            return;
        }
        dialog.dismiss();
        updateSleepPill();
    }

    private void showErrorDialog(String message) {
        if (isFinishing() || finishingFromError) return;
        finishingFromError = true;
        new AlertDialog.Builder(this)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        if (service != null) service.stopPlayback();
                        finish();
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override public void onCancel(DialogInterface d) {
                        if (service != null) service.stopPlayback();
                        finish();
                    }
                })
                .show();
    }

    /** Android 13+: the notification permission. Asked once, in plain
     *  words, when the audio player first starts — playback never
     *  waits on it, and the foreground-service notification still
     *  shows without it. */
    private void askNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
    }

    private static String fmt(long ms) {
        long s = ms / 1000;
        if (s >= 3600) return String.format(java.util.Locale.US,
                "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60);
        return String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60);
    }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // Portrait is forced (manifest + onCreate), so this should never
        // fire for a rotation — nothing to do if it does.
    }

    // ------------------------------------------------------------ queue list

    private class QueueAdapter extends RecyclerView.Adapter<QueueAdapter.QVH> {
        @Override public QVH onCreateViewHolder(ViewGroup parent, int viewType) {
            View v = getLayoutInflater().inflate(R.layout.audio_queue_row, parent, false);
            return new QVH(v);
        }

        @Override public void onBindViewHolder(QVH h, final int position) {
            String name = "";
            if (service != null && service.getQueueTitles() != null
                    && position < service.getQueueTitles().size()) {
                name = service.getQueueTitles().get(position);
            }
            h.title.setText(name);
            // Highlight belongs to the shown card's generation;
            // during a switch it moves when the card swaps, not
            // when the service's live index moves.
            boolean current = position == displayedIndex;
            int color = current ? accentColor : Color.WHITE;
            h.title.setTextColor(color);
            h.index.setText(String.valueOf(position + 1));
            h.index.setTextColor(color);
            h.itemView.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (service != null && position != service.getCurrentIndex()) {
                        service.playTrack(position);
                    }
                }
            });
        }

        @Override public int getItemCount() {
            return service == null || service.getQueueUris() == null
                    ? 0 : service.getQueueUris().size();
        }

        class QVH extends RecyclerView.ViewHolder {
            final TextView title;
            final TextView index;
            QVH(View v) {
                super(v);
                title = v.findViewById(R.id.queueRowTitle);
                index = v.findViewById(R.id.queueRowIndex);
            }
        }
    }
}
