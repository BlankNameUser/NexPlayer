package neel.nex.player;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** v4.0: the playback half of the old god BrowserActivity — tapping
 *  a row (open / play / install), the Last-played / Up-next chip,
 *  and the Up-next offer after the player closes. The activity
 *  owns the mode/URI/credentials and the sign-in dialogs; this
 *  class owns what a tap DOES and what the player-return state
 *  is. Moved verbatim from BrowserActivity — same behaviour, only
 *  the home changed. The Up-next offer still appears ONLY when
 *  the episode genuinely ended (HistoryStore.isWatched); an
 *  intentional Back mid-episode returns quietly. */
class PlaybackLauncher  extends PlaybackNextChunk {
    PlaybackLauncher(BrowserActivity activity) { super(activity); }
    void maybeShowUpNext() {
        String playedUri = returningFromPlayerUri;
        returningFromPlayerUri = null;
        boolean playNow = playNextRequested;
        playNextRequested = false;
        String endedPrivate = endedPrivateUri;
        endedPrivateUri = null;
        if (playedUri == null) return;
        List<MediaItem> items = activity.adapter.getItems();
        MediaItem played = null;
        for (MediaItem it : items) {
            if (!it.isDirectory && it.isVideo() && playedUri.equals(it.uri)) {
                played = it;
                break;
            }
        }
        if (played == null) return;
        // v2.5.5: offer Up-next ONLY when the episode genuinely
        // ended — i.e. it counts as watched (position inside the
        // last 3 minutes, per HistoryStore), ported from TV 2.5.3.
        // An intentional Back mid-episode used to raise the prompt
        // too; now it just returns to the folder quietly (resume
        // still works from the saved position). The Last-played/
        // Up-next chip is untouched — it still says "Up next" for
        // a watched episode and "Last played" for a part-way one.
        // 4.1: the player's Next episode pill — play it now, no offer.
        if (playNow) {
            MediaItem next = nextVideoAfter(items, played);
            if (next != null) onItemClick(next);
            return;
        }
        boolean ended = activity.history.isWatched(playedUri)
                || (endedPrivate != null
                        && endedPrivate.equals(SmbClient.stripCredentials(playedUri)));
        if (!ended) return;
        MediaItem next = nextVideoAfter(items, played);
        if (next == null) return;
        showUpNextDialog(next);
    }

    /** v1.3: the "Up next" prompt itself. An offer, never
     *  auto-play: "Play next" opens the next episode in the player,
     *  "Stay here" (or Back) dismisses and leaves the user in the
     *  folder — never kicks them out to Home. Default focus is on
     *  "Play next"; Left/Right moves between the two choices.
     *  The buttons are real image assets, not XML shapes: "Play
     *  next" is the blue 18dp pill (btn_tv_primary), "Stay here"
     *  the rounded card (tv_card) — both with the tv5+ 3dp focus
     *  ring inside the same outline. The ring is swapped explicitly
     *  on focus change (tv6 lesson: the selector alone is not
     *  trusted to switch visibly at runtime), resolved by name so
     *  the phone flavor — where these TV-only drawables do not
     *  exist — still compiles (falls back to the shared assets).
     *  v2.1-phone: on the phone the same dialog is shown, with the
     *  sizes scaled down (title 18sp, buttons 16sp, 48dp tall) so
     *  it feels like a phone dialog, not a TV one. */
    protected void showUpNextDialog(final MediaItem next) {
        final boolean tv = TvUtil.isTelevision(activity);
        final float d = activity.getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) ((tv ? 28 : 20) * d);
        root.setPadding(pad, (int) ((tv ? 24 : 16) * d), pad, (int) ((tv ? 20 : 16) * d));
        TextView title = new TextView(activity);
        title.setText(R.string.up_next_title);
        title.setTextSize(tv ? 22 : 18);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(Themes.color(activity, R.attr.nexText));
        root.addView(title);
        TextView ep = new TextView(activity);
        ep.setText(lastPlayedLabel(next));
        ep.setTextSize(tv ? 18 : 15);
        ep.setTextColor(Themes.color(activity, R.attr.nexText));
        LinearLayout.LayoutParams epLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        epLp.topMargin = (int) (10 * d);
        root.addView(ep, epLp);
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = (int) ((tv ? 24 : 16) * d);
        root.addView(row, rowLp);
        final Button btnPlay = new Button(activity);
        btnPlay.setText(R.string.up_next_play);
        btnPlay.setTextSize(tv ? 18 : 16);
        btnPlay.setTextColor(Themes.color(activity, R.attr.nexOnAccent));
        btnPlay.setMinHeight((int) ((tv ? 56 : 48) * d));
        btnPlay.setPadding((int) (28 * d), 0, (int) (28 * d), 0);
        wireUpNextButton(btnPlay, "btn_tv_primary_focused", "btn_tv_primary",
                R.drawable.btn_primary);
        final Button btnStay = new Button(activity);
        btnStay.setText(R.string.up_next_stay);
        btnStay.setTextSize(tv ? 18 : 16);
        btnStay.setTextColor(Themes.color(activity, R.attr.nexText));
        btnStay.setMinHeight((int) ((tv ? 56 : 48) * d));
        btnStay.setPadding((int) (28 * d), 0, (int) (28 * d), 0);
        wireUpNextButton(btnStay, "tv_card_focused", "tv_card",
                R.drawable.btn_muted);
        // 4.1: design buttons — flat (a default Button has a raised
        // shadow that showed as a dark smudge under "Stay here"),
        // sentence case, bold.
        for (Button b : new Button[]{btnPlay, btnStay}) {
            b.setAllCaps(false);
            b.setStateListAnimator(null);
            b.setElevation(0);
            b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            b.setTextSize(tv ? 18 : 15);
        }
        // 4.5.1: press ripples masked to each button's shape.
        btnPlay.setForeground(activity.getDrawable(R.drawable.ripple_white_r24));
        btnStay.setForeground(activity.getDrawable(R.drawable.ripple_r999));
        // D-pad Left/Right between the two choices, deterministically
        // (geometric focus search alone is not trusted on TV).
        btnPlay.setId(View.generateViewId());
        btnStay.setId(View.generateViewId());
        btnPlay.setNextFocusRightId(btnStay.getId());
        btnStay.setNextFocusLeftId(btnPlay.getId());
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams stayLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        stayLp.leftMargin = (int) (12 * d);
        row.addView(btnPlay, playLp);
        row.addView(btnStay, stayLp);
        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(root)
                .setCancelable(true)
                .create();
        btnPlay.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dialog.dismiss();
                onItemClick(next);
            }
        });
        btnStay.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dialog.dismiss();
            }
        });
        // Back (or tapping outside) dismisses — the user stays in the
        // folder, exactly where they were. Nothing else to do.
        dialog.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override public void onCancel(DialogInterface d) { }
        });
        dialog.show();
        // Default focus on "Play next".
        btnPlay.post(new Runnable() {
            @Override public void run() { btnPlay.requestFocus(); }
        });
    }

    /** Wire a v1.3 Up-next button to its TV image assets with an
     *  explicit focus swap (see showUpNextDialog). If the TV-only
     *  assets are absent (phone flavor), fall back to the shared
     *  drawable, which is a selector and handles focus itself. */
    protected void wireUpNextButton(final Button b, String focusedName,
                                  String unfocusedName, int fallbackRes) {
        final int focusedId = activity.getResources().getIdentifier(
                focusedName, "drawable", activity.getPackageName());
        final int unfocusedId = activity.getResources().getIdentifier(
                unfocusedName, "drawable", activity.getPackageName());
        if (focusedId == 0 || unfocusedId == 0) {
            b.setBackgroundResource(fallbackRes);
            return;
        }
        b.setBackgroundResource(unfocusedId);
        b.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean hasFocus) {
                v.setBackgroundResource(hasFocus ? focusedId : unfocusedId);
            }
        });
    }
}
