package neel.nex.player;

import android.content.Intent;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Home — 4.1 redesign (docs/DESIGN_SPEC.md §4.4).
 *
 * Sections, top to bottom:
 *  - Header: Refresh (rescans videos) and Search (opens All videos).
 *    4.1.4: with the Videos tab hidden in Settings, Search (and the
 *    Recently added "All videos" link) hide too and Refresh glides
 *    into Search's place; re-enabling glides everything back.
 *  - Continue watching: the most recently played part-watched video
 *    (HistoryStore.latestInProgress). Tapping it opens the video's
 *    folder and plays it there (BrowserActivity.EXTRA_PLAY_URI), so
 *    subtitles, track memory and Up next all behave as usual.
 *  - Favorite: the first two pinned folders as equal cards; "See all"
 *    (and the heading) open the full picker when there are more.
 *  - Browsing: Internal memory, Local Network, USB storage (dimmed
 *    "Not connected" with no drive) and Add server, two columns.
 *  - Recently added: the three newest videos on this phone (the same
 *    MediaStore index All videos uses) + an "All videos" link.
 *  - Bottom tab bar, Home active. Settings and About live under the
 *    Settings tab now.
 * Sections with nothing to show are hidden.
 */
/** Chunk of HomeActivity — split for size only; behavior identical to the
 *  original single file. See HomeActivity for the assembled class. */
abstract class HomeOpenChunk extends HomeScanChunk {
    protected void openInternal() {
        Intent i = new Intent(this, BrowserActivity.class);
        i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_INTERNAL);
        i.putExtra(BrowserActivity.EXTRA_URI, BottomNav.primaryStorageRoot(this));
        i.putExtra(BrowserActivity.EXTRA_TITLE, getString(R.string.home_internal_title));
        startActivity(i);
    }

    protected void openLocal() {
        Intent i = new Intent(this, BrowserActivity.class);
        i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_LOCAL);
        i.putExtra(BrowserActivity.EXTRA_TITLE, getString(R.string.home_local_title));
        startActivity(i);
    }

    // ---- Favorite -------------------------------------------------------------

    /** The first two pinned folders as equal cards; "See all" shows
     *  when there are more. A lone favourite keeps half the width. */
    /** 4.5.2: favourites as Home may show them — with hidden-folder
     *  privacy on, favourites pointing into dot folders are not
     *  shown (the favourite itself is kept and reappears when the
     *  toggle goes off). */
    protected List<String> visibleFavorites() {
        List<String> entries = prefs.favorites();
        if (!prefs.hiddenFoldersPrivate()) return entries;
        List<String> out = new ArrayList<>();
        for (String e : entries) {
            String uri = Prefs.favoriteUri(e);
            if (!HiddenPaths.isHidden(uri)) out.add(e);
        }
        return out;
    }

    protected void loadFavorites() {
        List<String> entries = visibleFavorites();
        if (entries.equals(shownFavEntries)) return; // already on screen
        shownFavEntries = new ArrayList<>(entries);
        favEntries.clear();
        favEntries.addAll(entries);
        findViewById(R.id.sectionFav).setVisibility(favEntries.isEmpty() ? View.GONE : View.VISIBLE);
        findViewById(R.id.favSeeAll).setVisibility(favEntries.size() > 2 ? View.VISIBLE : View.GONE);
        LinearLayout cards = findViewById(R.id.favCards);
        cards.removeAllViews();
        if (favEntries.isEmpty()) return;
        LayoutInflater inflater = LayoutInflater.from(this);
        int gap = Math.round(12 * getResources().getDisplayMetrics().density);
        for (int i = 0; i < 2; i++) {
            if (i == 1) {
                View sp = new View(this);
                sp.setLayoutParams(new LinearLayout.LayoutParams(gap, 1));
                cards.addView(sp);
            }
            View card = inflater.inflate(R.layout.item_home_fav, cards, false);
            cards.addView(card);
            if (i >= favEntries.size()) {
                card.setVisibility(View.INVISIBLE);
                continue;
            }
            final String entry = favEntries.get(i);
            final String label = Prefs.favoriteLabel(entry);
            final String uri = entry.equals(label) ? "" : Prefs.favoriteUri(entry);
            final String name = MediaItem.shortName(label);
            final boolean smb = uri.startsWith("smb://");
            final String where = smb ? SmbClient.hostOf(uri) : getString(R.string.home_internal_short);
            ((TextView) card.findViewById(R.id.favName)).setText(name);
            final TextView sub = card.findViewById(R.id.favSub);
            final View cardView = card;
            sub.setText(where);
            card.setContentDescription(label + ", " + where);
            card.setOnClickListener(v -> openFavorite(entry));
            if (!smb && !uri.isEmpty()) {
                // A local folder: count its videos off the UI thread.
                // (Network folders are not listed from Home — that
                // would mean a connection on every visit.)
                new Thread(new Runnable() {
                    @Override public void run() {
                        final int n = countLocalVideos(uri);
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (isFinishing() || isDestroyed()) return;
                                String s = where + " · "
                                        + getResources().getQuantityString(R.plurals.n_videos, n, n);
                                sub.setText(s);
                                cardView.setContentDescription(label + ", " + s);
                            }
                        });
                    }
                }).start();
            }
        }
    }

    protected int countLocalVideos(String dir) {
        File[] files = new File(dir).listFiles();
        if (files == null) return 0;
        boolean showHidden = prefs.showNomediaVideos();
        boolean privacy = prefs.hiddenFoldersPrivate();
        int n = 0;
        for (File f : files) {
            if ((!showHidden || privacy) && f.getName().startsWith(".")) continue;
            if (f.isFile() && new MediaItem(f.getName(), f.getAbsolutePath(), false, false, 0).isVideo()) n++;
        }
        return n;
    }

    /** Favourites picker: toast when empty, straight open when one,
     *  a list when several. */
    protected void openFavoriteCard() {
        final List<String> entries = visibleFavorites();
        if (entries.isEmpty()) {
            android.widget.Toast.makeText(this,
                    R.string.home_no_favourites,
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        if (entries.size() == 1) {
            openFavorite(entries.get(0));
            return;
        }
        final android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.setContentView(R.layout.dialog_favorites);
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable
                    .ColorDrawable(android.graphics.Color.TRANSPARENT));
        }
        dialog.setCanceledOnTouchOutside(true);
        LinearLayout favList = dialog.findViewById(R.id.favList);
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < entries.size(); i++) {
            final int which = i;
            String name = Prefs.favoriteLabel(entries.get(i));
            TextView row = (TextView) inflater.inflate(R.layout.dialog_favorite_row, favList, false);
            row.setText(name);
            row.setOnClickListener(v -> {
                dialog.dismiss();
                openFavorite(entries.get(which));
            });
            favList.addView(row);
        }
        dialog.findViewById(R.id.favCancel).setOnClickListener(v -> dialog.dismiss());
        dialog.show();
        if (window != null) {
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.92f);
            window.setLayout(width, android.view.WindowManager.LayoutParams.WRAP_CONTENT);
        }
        // Cap the dialog at 80% of the screen; the list scrolls inside.
        final android.widget.ScrollView favScroll = dialog.findViewById(R.id.favScroll);
        favScroll.post(new Runnable() {
            @Override public void run() {
                if (!dialog.isShowing()) return;
                android.view.Window w = dialog.getWindow();
                if (w == null) return;
                int maxDialogH = (int) (getResources().getDisplayMetrics().heightPixels * 0.80f);
                int dialogH = w.getDecorView().getHeight();
                if (dialogH > maxDialogH) {
                    int chrome = dialogH - favScroll.getHeight();
                    android.view.ViewGroup.LayoutParams lp = favScroll.getLayoutParams();
                    lp.height = Math.max(0, maxDialogH - chrome);
                    favScroll.setLayoutParams(lp);
                }
            }
        });
    }

    protected void openFavorite(String entry) {
        String label = Prefs.favoriteLabel(entry);
        String uri = entry.equals(label) ? "" : Prefs.favoriteUri(entry);
        Intent i = new Intent(this, BrowserActivity.class);
        if (uri.startsWith("smb://")) {
            i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_SMB);
            String[] creds = prefs.credsFor(SmbClient.hostOf(uri));
            if (creds != null) {
                i.putExtra(BrowserActivity.EXTRA_SMB_USER, creds[0]);
                i.putExtra(BrowserActivity.EXTRA_SMB_PASS, creds[1]);
            }
        } else {
            i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_INTERNAL);
        }
        i.putExtra(BrowserActivity.EXTRA_URI, uri);
        i.putExtra(BrowserActivity.EXTRA_TITLE, label);
        startActivity(i);
    }

    // ---- Continue watching ------------------------------------------------------

    /** 4.1 bug 16 + R12k: Continue watching candidates, newest
     *  first — VIDEOS only (an in-progress FLAC used to appear here
     *  with a Resume badge), part-way only. HistoryStore only
     *  exposes the single latest entry, which hid the whole section
     *  when that one file was deleted and let audio through; until
     *  it grows a list API, candidates are read from the same
     *  history JSON Prefs already exposes, with the same
     *  in-progress rule HistoryStore.latestInProgress uses
     *  (pos > 0, before the finish tail of min(3 min, dur/10),
     *  not watched). Returns {uri, pos, dur} rows. */
}
