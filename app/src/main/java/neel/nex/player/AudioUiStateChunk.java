package neel.nex.player;

import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.ServiceConnection;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;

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
/** Chunk of AudioPlayerActivity — split for size only; behavior identical to the
 *  original single file. See AudioPlayerActivity for the assembled class. */
abstract class AudioUiStateChunk extends ThemedActivity {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void crossfadeTo(final AudioPlaybackService.TrackSnapshot s);
    protected abstract void onMetadataArrived();
    protected abstract void onTrackSwitched();
    protected abstract void renderSnapshot(AudioPlaybackService.TrackSnapshot s);
    protected abstract void setPlayIcon(boolean playing);
    protected abstract void showErrorDialog(String message);
    protected abstract void syncAll();
    protected abstract void updateSleepPill();

    public static final String EXTRA_URI = "uri";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_QUEUE_URIS = "queue_uris";
    public static final String EXTRA_QUEUE_TITLES = "queue_titles";
    public static final String EXTRA_FOLDER_URI = "folder_uri";
    public static final String EXTRA_SMB_USER = "smb_user";
    public static final String EXTRA_SMB_PASS = "smb_pass";
    public static final String EXTRA_SMB_FORCE_V1 = "smb_force_v1";
    public static final String EXTRA_SMB_DOMAIN = "smb_domain";

    protected static final int REQ_NOTIF = 101;

    protected AudioPlaybackService service;
    protected boolean bound = false;
    protected boolean finishingFromError = false;

    protected final Handler handler = new Handler(Looper.getMainLooper());
    /** Seconds currently shown by the time labels (-1 = none). */
    protected long shownPosSec = -1, shownLenSec = -1;
    protected boolean userSeeking = false;

    protected ImageView cover;
    protected ImageView backdrop;
    /** Artwork the backdrop currently shows (identity — blur is
     *  applied once per artwork change, never per frame), and the
     *  cached pre-blurred copy used below API 31. */
    protected Bitmap backdropArt;
    protected Bitmap backdropBlurred;
    protected int accentColor;
    protected int accentFgColor;
    protected TextView tvTitle, tvArtist, tvAlbum, tvTimeCurrent, tvTimeTotal, tvTrackIndex;
    protected SeekBar seekBar;
    protected ImageButton btnPlayPause;
    protected RecyclerView queueList;
    protected QueueAdapter queueAdapter;
    protected View queuePanel;
    protected View controlsPanel;
    protected AudioBadgeFlowLayout qualityRow;
    /** 4.5.0 sleep pill (centred in the seek-time row) and the
     *  text it currently shows, so the 500 ms updater only touches
     *  the view when the displayed second/minute actually changes. */
    protected TextView btnSleep;
    protected String sleepShownText;
    protected AlertDialog sleepDialog;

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
    protected int shownGen = -1;
    protected int awaitingGen = -1;
    protected boolean interimShown = false;
    protected int displayedIndex = -1;
    protected int fadeToken = 0;
    /** Snapshot being crossfaded to; a same-track refinement that
     *  lands mid-fade replaces it, so the swap still renders the
     *  newest whole state. */
    protected AudioPlaybackService.TrackSnapshot fadeSnapshot;
    protected static final long AWAIT_METADATA_MS = 700L;
    protected final Runnable awaitTimeout = new Runnable() {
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

    protected final Runnable updater = new Runnable() {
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
                        // Only touch the time labels when the
                        // displayed second actually changes.
                        if (t / 1000 != shownPosSec) {
                            shownPosSec = t / 1000;
                            tvTimeCurrent.setText(AudioSleepChunk.fmt(t));
                        }
                        if (len / 1000 != shownLenSec) {
                            shownLenSec = len / 1000;
                            tvTimeTotal.setText(AudioSleepChunk.fmt(len));
                        }
                    }
                }
                setPlayIcon(service.isPlaying());
                updateSleepPill();
            }
            handler.postDelayed(this, 500);
        }
    };

    protected final AudioPlaybackService.PlaybackListener listener =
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

    protected final ServiceConnection connection = new ServiceConnection() {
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
    protected class QueueAdapter extends RecyclerView.Adapter<QueueAdapter.QVH> {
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
