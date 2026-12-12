package neel.nex.player;

import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.SeekBar;

import androidx.recyclerview.widget.LinearLayoutManager;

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
public class AudioPlayerActivity extends AudioSleepChunk {
    @Override protected void onCreate(Bundle savedInstanceState) {
        // Dimm keeps the frosted screen, but its accents (seek bar,
        // play disc, cover tile, dialogs) use coral instead of the
        // blue Player accents. Theme must be chosen before
        // super.onCreate()/inflation, like PlayerActivity does.
        if (Themes.DIMM.equals(new Prefs(this).theme())) {
            setTheme(R.style.Theme_NexPlayer_Audio_Dimm);
        }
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
        // Cap the fixed 312dp cover to the screen: on a narrow phone
        // (312dp + 40dp content padding wider than the display) it
        // clipped at both edges. min(312dp, width - 40dp) keeps the
        // designed size wherever it fits.
        if (cover != null) {
            float density = getResources().getDisplayMetrics().density;
            float widthDp = getResources().getDisplayMetrics().widthPixels / density;
            int capPx = Math.round(Math.min(312f, widthDp - 40f) * density);
            ViewGroup.LayoutParams lp = cover.getLayoutParams();
            if (lp != null && lp.width > capPx) {
                lp.width = Math.max(capPx, 0);
                cover.setLayoutParams(lp);
            }
        }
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
    protected void forwardQueueToService(Intent intent) {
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
    protected String displayNameFor(Uri data) {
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
}
