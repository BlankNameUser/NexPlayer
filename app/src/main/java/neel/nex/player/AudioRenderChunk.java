package neel.nex.player;

import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;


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
abstract class AudioRenderChunk extends AudioBackdropChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void setPlayIcon(boolean playing);
    protected abstract void updateSleepPill();
    protected void syncAll() {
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
    protected void onTrackSwitched() {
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
    protected void onMetadataArrived() {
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
    protected void crossfadeTo(final AudioPlaybackService.TrackSnapshot s) {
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

    protected void cancelFade() {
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
    protected void renderSnapshot(AudioPlaybackService.TrackSnapshot s) {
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
        if (tvTimeCurrent != null) tvTimeCurrent.setText(AudioSleepChunk.fmt(s.positionMs));
        if (tvTimeTotal != null) tvTimeTotal.setText(AudioSleepChunk.fmt(s.durationMs));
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
    protected void syncQualityBadges(java.util.ArrayList<String> badges) {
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
    protected void sizeQueuePanel(int count) {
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
}
