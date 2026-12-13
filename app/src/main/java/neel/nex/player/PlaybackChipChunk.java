package neel.nex.player;

import android.view.View;


/** v4.0: the playback half of the old god BrowserActivity — tapping
 *  a row (open / play / install), the Last-played / Up-next chip,
 *  and the Up-next offer after the player closes. The activity
 *  owns the mode/URI/credentials and the sign-in dialogs; this
 *  class owns what a tap DOES and what the player-return state
 *  is. Moved verbatim from BrowserActivity — same behaviour, only
 *  the home changed. The Up-next offer still appears ONLY when
 *  the episode genuinely ended (HistoryStore.isWatched); an
 *  intentional Back mid-episode returns quietly. */
/** Chunk of PlaybackLauncher — split for size only; behavior identical to the
 *  original single file. See PlaybackLauncher for the assembled class. */
abstract class PlaybackChipChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void onItemClick(MediaItem item);
    protected final BrowserActivity activity;

    /** v1.3: URI of the video just opened in the player.
     *  When the user comes back to this folder, the next episode in
     *  this folder is offered once (see maybeShowUpNext). Cleared the
     *  first time the reloaded list is shown after the return — so the
     *  offer appears at most once per return, and never when a folder
     *  is simply opened. Set only for videos (never APKs/audio). */
    String returningFromPlayerUri = null;
    /** v1-tv3: the item the chip currently points at, if any. */
    protected MediaItem lastPlayedItem;
    /** v1-tv3: the "Last played" chip (null only if the layout has
     *  no chip view — the phone layout has one since v2.1-phone). */
    View lastPlayedChip;

    PlaybackChipChunk(BrowserActivity activity) {
        this.activity = activity;
    }

    /** Wire the Last-played chip: tapping it resumes that episode
     *  (same path as tapping its row). Called from onCreate. */
    void bindLastPlayedChip(View chip) {
        lastPlayedChip = chip;
        if (lastPlayedChip != null) {
            lastPlayedChip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (lastPlayedItem != null) onItemClick(lastPlayedItem);
                }
            });
        }
    }

    /** Hide the chip (pick mode is not a media folder). */
    void hideLastPlayedChip() {
        if (lastPlayedChip != null) lastPlayedChip.setVisibility(View.GONE);
    }

    /** 4.1: set by the player's "Next episode" pill just before it
     *  closes — the folder then plays the next video straight away
     *  instead of offering it. */
    static boolean playNextRequested = false;
    /** 4.5.2: credentials-stripped URI of a hidden-folder video
     *  that genuinely ended while privacy was on. In memory only
     *  (nothing is recorded for hidden playback), consumed by
     *  maybeShowUpNext so the Up-next offer still works from the
     *  folder listing without a watched entry. */
    static String endedPrivateUri = null;

    /** 4.1: one-shot flags for the ⋮ menu — the next video opened
     *  starts at 0:00 / the next folder opened plays its next video. */
    protected boolean fromStartOnce = false, autoplayOnce = false;

    /** 4.1: ⋮ › Play from start. */
    void playFromStart(MediaItem item) {
        fromStartOnce = true;
        onItemClick(item);
        fromStartOnce = false;
    }

    /** 4.1: ⋮ › Play all (folder) — open it and play its next video
     *  (Up next then carries on through the folder in order). */
    void playAll(MediaItem folder) {
        autoplayOnce = true;
        onItemClick(folder);
        autoplayOnce = false;
    }
}
