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
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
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
public class AudioPlayerActivity extends AppCompatActivity {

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
    private TextView tvTitle, tvArtist, tvAlbum, tvTimeCurrent, tvTimeTotal, tvTrackIndex;
    private SeekBar seekBar;
    private ImageButton btnPlayPause;
    private RecyclerView queueList;
    private QueueAdapter queueAdapter;

    private final Runnable updater = new Runnable() {
        @Override public void run() {
            if (service != null) {
                long len = service.getLength();
                long t = service.getTime();
                if (len > 0 && !userSeeking) {
                    seekBar.setMax((int) len);
                    seekBar.setProgress((int) t);
                    tvTimeCurrent.setText(fmt(t));
                    tvTimeTotal.setText(fmt(len));
                }
                setPlayIcon(service.isPlaying());
            }
            handler.postDelayed(this, 500);
        }
    };

    private final AudioPlaybackService.PlaybackListener listener =
            new AudioPlaybackService.PlaybackListener() {
        @Override public void onTrackChanged() { syncAll(); }
        @Override public void onPlayStateChanged(boolean playing) { setPlayIcon(playing); }
        @Override public void onMetadataChanged() { syncMetadata(); }
        @Override public void onError(String message) { showErrorDialog(message); }
        @Override public void onQueueEnded() {
            // Last track finished — the service stopped itself.
            finish();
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

        askNotificationPermissionOnce();

        cover = findViewById(R.id.audioCover);
        tvTitle = findViewById(R.id.audioTitle);
        tvArtist = findViewById(R.id.audioArtist);
        tvAlbum = findViewById(R.id.audioAlbum);
        tvTimeCurrent = findViewById(R.id.audioTimeCurrent);
        tvTimeTotal = findViewById(R.id.audioTimeTotal);
        tvTrackIndex = findViewById(R.id.audioTrackIndex);
        seekBar = findViewById(R.id.audioSeekBar);
        btnPlayPause = findViewById(R.id.audioPlayPause);
        queueList = findViewById(R.id.audioQueue);

        // Back closes ONLY this screen — the music keeps playing in
        // the service (like VLC). Stop from the notification, or
        // pause here and stop there.
        findViewById(R.id.audioBack).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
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
        if (intent == null || !intent.hasExtra(EXTRA_URI)) return;
        Intent qi = new Intent(intent);
        qi.setClass(this, AudioPlaybackService.class);
        qi.setAction(AudioPlaybackService.ACTION_PLAY_QUEUE);
        AudioPlaybackService.startQueue(this, qi);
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
        handler.removeCallbacks(updater);
        // Deliberately NO player release here — the service owns the
        // engine now. Destroying this screen never stops the music.
    }

    // ------------------------------------------------------------ sync

    /** Full re-sync from the service's LIVE state — used on bind and
     *  on track change. Position comes from the service, so returning
     *  from minimised shows where the music actually is, not where
     *  it paused in v2.2. */
    private void syncAll() {
        if (service == null) return;
        syncMetadata();
        if (queueAdapter != null) queueAdapter.notifyDataSetChanged();
        if (queueList != null) {
            queueList.post(new Runnable() {
                @Override public void run() {
                    if (service != null) queueList.scrollToPosition(service.getCurrentIndex());
                }
            });
        }
        updateTrackIndex();
        setPlayIcon(service.isPlaying());
    }

    private void syncMetadata() {
        if (service == null) return;
        String title = service.getDisplayTitle();
        if (tvTitle != null) tvTitle.setText(title == null ? "" : title);
        String artist = service.getArtist();
        if (tvArtist != null) {
            tvArtist.setText((artist == null || artist.trim().isEmpty())
                    ? getString(R.string.audio_unknown_artist) : artist.trim());
        }
        String album = service.getAlbum();
        if (tvAlbum != null) {
            tvAlbum.setText((album == null || album.trim().isEmpty())
                    ? getString(R.string.audio_unknown_album) : album.trim());
        }
        if (cover != null) {
            if (service.getArt() != null) cover.setImageBitmap(service.getArt());
            else cover.setImageResource(R.drawable.ic_album_placeholder);
        }
    }

    private void updateTrackIndex() {
        if (tvTrackIndex != null && service != null
                && service.getQueueUris() != null && !service.getQueueUris().isEmpty()) {
            tvTrackIndex.setText(getString(R.string.audio_track_index,
                    service.getCurrentIndex() + 1, service.getQueueUris().size()));
        } else if (tvTrackIndex != null) {
            tvTrackIndex.setText("");
        }
    }

    private void setPlayIcon(boolean playing) {
        if (btnPlayPause != null) {
            btnPlayPause.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
            btnPlayPause.setContentDescription(playing ? "Pause" : "Play");
        }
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
        if (s >= 3600) return String.format("%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60);
        return String.format("%d:%02d", s / 60, s % 60);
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
            boolean current = service != null && position == service.getCurrentIndex();
            h.title.setTextColor(getResources().getColor(
                    current ? R.color.player_track_on_fg : R.color.white));
            h.index.setText(String.valueOf(position + 1));
            h.index.setTextColor(getResources().getColor(
                    current ? R.color.player_track_on_fg : R.color.white));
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
