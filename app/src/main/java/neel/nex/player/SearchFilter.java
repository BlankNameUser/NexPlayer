package neel.nex.player;

import android.content.Context;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;

import java.util.ArrayList;
import java.util.List;

/** v4.0: the All Videos search half of the old god BrowserActivity —
 *  the live search query, the full unfiltered list, and the
 *  filtering. The activity owns the mode and the adapter; this
 *  class owns the query and the filter. Moved verbatim from
 *  BrowserActivity — same behaviour, only the home changed.
 *  Filtering never re-scans the disk; it filters the full list. */
final class SearchFilter {
    private final BrowserActivity activity;

    /** v2.5.8-phone: All Videos search — the full unfiltered list
     *  (set on every load) and the live query. */
    List<MediaItem> allVideosFull = null;
    String searchQuery = "";
    /** 4.1: All videos filter chip (design §4.9). */
    static final int FILTER_ALL = 0, FILTER_4K = 1, FILTER_UNWATCHED = 2, FILTER_IN_PROGRESS = 3;
    int filter = FILTER_ALL;
    private static final int[] CHIP_IDS = {R.id.chipAll, R.id.chip4k, R.id.chipUnwatched, R.id.chipInProgress};

    /** Show the chips and wire them (All videos only). */
    void bindChips() {
        if (activity.mode != BrowserActivity.MODE_ALL_VIDEOS) return;
        activity.findViewById(R.id.filterChips).setVisibility(View.VISIBLE);
        for (int i = 0; i < CHIP_IDS.length; i++) {
            final int f = i;
            activity.findViewById(CHIP_IDS[i]).setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    filter = f;
                    updateChips();
                    applySearchFilter();
                }
            });
        }
        updateChips();
    }

    private void updateChips() {
        for (int i = 0; i < CHIP_IDS.length; i++) {
            View c = activity.findViewById(CHIP_IDS[i]);
            c.setSelected(i == filter);
            CharSequence label = ((android.widget.TextView) c).getText();
            c.setContentDescription(i == filter
                    ? activity.getString(R.string.search_chip_selected, label) : label);
        }
    }

    /** Apply the chip on top of the search text. 4K is known once a
     *  video's thumbnail has been read (that is where the size comes
     *  from); videos not read yet are left out of the 4K view. */
    private List<MediaItem> applyChip(List<MediaItem> src) {
        if (filter == FILTER_ALL) return src;
        List<MediaItem> out = new ArrayList<>();
        HistoryStore h = activity.history;
        for (MediaItem it : src) {
            boolean keep;
            switch (filter) {
                case FILTER_4K:
                    keep = "4K".equals(activity.thumbs.resolutionFor(it.uri));
                    break;
                case FILTER_UNWATCHED:
                    keep = !h.isWatched(it.uri) && h.resumePosition(it.uri) <= 0;
                    break;
                default:
                    keep = h.resumePosition(it.uri) > 0;
            }
            if (keep) out.add(it);
        }
        return out;
    }

    /** "18 results in 2 folders". */
    private void showCount(List<MediaItem> shown) {
        android.widget.TextView tv = activity.findViewById(R.id.tvResultCount);
        if (tv == null || activity.mode != BrowserActivity.MODE_ALL_VIDEOS) return;
        java.util.HashSet<String> folders = new java.util.HashSet<>();
        for (MediaItem it : shown) {
            java.io.File p = it.uri == null ? null : new java.io.File(it.uri).getParentFile();
            if (p != null) folders.add(p.getAbsolutePath());
        }
        android.content.res.Resources r = activity.getResources();
        tv.setText(r.getQuantityString(R.plurals.n_results, shown.size(), shown.size())
                + " " + r.getQuantityString(R.plurals.in_n_folders, folders.size(), folders.size()));
        tv.setVisibility(View.VISIBLE);
    }

    SearchFilter(BrowserActivity activity) {
        this.activity = activity;
    }

    /** v2.5.8-phone: All Videos search — filter the full list by
     *  filename, live. Matches the raw name and the humanized
     *  display name (dots/underscores become spaces there), so
     *  "bleach s04" finds "Bleach.S04E10.mkv" too. Empty query
     *  returns the whole list. */
    static List<MediaItem> filterVideos(List<MediaItem> src, String query) {
        if (src == null) return new ArrayList<>();
        if (query == null || query.trim().isEmpty()) return new ArrayList<>(src);
        String q = query.trim().toLowerCase(java.util.Locale.US);
        List<MediaItem> out = new ArrayList<>();
        for (MediaItem it : src) {
            // Cached lowercase forms on the item — no per-keystroke
            // lowercase allocations; identical matches.
            if (it.nameLower().contains(q) || it.humanizedLower().contains(q)) {
                out.add(it);
            }
        }
        return out;
    }

    /** The list the activity shows for a fresh load: in All Videos
     *  mode the full list is kept for re-filtering on keystroke and
     *  the live filter is applied; otherwise the loaded list is
     *  shown as-is. (Was inline in BrowserActivity.load.) */
    List<MediaItem> shownItemsFor(int mode, List<MediaItem> items) {
        if (mode == BrowserActivity.MODE_ALL_VIDEOS) {
            // 4.5.2: privacy filter at the list boundary too, so a
            // full list loaded before the toggle changed can never
            // leak hidden-folder videos into search/chips.
            if (new Prefs(activity).hiddenFoldersPrivate()) {
                items = HiddenPaths.filterOut(items);
            }
            allVideosFull = new ArrayList<>(items);
            List<MediaItem> shown = applyChip(filterVideos(items, searchQuery));
            showCount(shown);
            return shown;
        }
        return items;
    }

    /** Set the live query (from the search field's TextWatcher) and
     *  re-apply the filter. */
    void setQuery(String q) {
        searchQuery = q == null ? "" : q;
        applySearchFilter();
    }

    /** v2.5.8-phone: re-apply the live search query to the full
     *  All Videos list (called on every keystroke and on every
     *  reload). Keeps badges/resume working — the adapter just
     *  gets a shorter list. */
    void applySearchFilter() {
        if (activity.mode != BrowserActivity.MODE_ALL_VIDEOS
                || allVideosFull == null || activity.adapter == null) return;
        List<MediaItem> base = new Prefs(activity).hiddenFoldersPrivate()
                ? HiddenPaths.filterOut(allVideosFull) : allVideosFull;
        List<MediaItem> filtered = applyChip(filterVideos(base, searchQuery));
        showCount(filtered);
        activity.adapter.setItems(filtered);
        activity.selection.pruneSelection();
        activity.emptyView.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
        if (filtered.isEmpty()) {
            activity.emptyView.setText(searchQuery == null || searchQuery.trim().isEmpty()
                    ? activity.getString(filter == FILTER_ALL
                            ? R.string.browser_nothing_here : R.string.search_no_filter_match)
                    : activity.getString(R.string.all_videos_no_match, searchQuery.trim()));
        }
        activity.playback.updateLastPlayedChip();
    }

    /** v2.5.8-phone: show/hide the search field. Hiding clears
     *  the query (TextWatcher re-shows the full list) and drops
     *  the keyboard. */
    void toggleSearchRow() {
        View row = activity.findViewById(R.id.searchRow);
        if (row == null) return;
        if (row.getVisibility() == View.VISIBLE) {
            row.setVisibility(View.GONE);
            EditText et = activity.findViewById(R.id.etSearch);
            if (et != null) et.setText("");
            hideKeyboard();
        } else {
            row.setVisibility(View.VISIBLE);
            EditText et = activity.findViewById(R.id.etSearch);
            if (et != null) {
                et.requestFocus();
                InputMethodManager imm = (InputMethodManager)
                        activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(et, InputMethodManager.SHOW_IMPLICIT);
            }
        }
    }

    void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager)
                activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        View v = activity.getCurrentFocus();
        if (imm != null && v != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }
}
