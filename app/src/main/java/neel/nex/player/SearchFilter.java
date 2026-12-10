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
            String name = it.name == null ? "" : it.name.toLowerCase(java.util.Locale.US);
            if (name.contains(q) || it.displayName().toLowerCase(java.util.Locale.US).contains(q)) {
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
            allVideosFull = new ArrayList<>(items);
            return filterVideos(items, searchQuery);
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
        List<MediaItem> filtered = filterVideos(allVideosFull, searchQuery);
        activity.adapter.setItems(filtered);
        activity.selection.pruneSelection();
        activity.emptyView.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
        if (filtered.isEmpty()) {
            activity.emptyView.setText(searchQuery == null || searchQuery.trim().isEmpty()
                    ? "Nothing here yet"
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
