package neel.nex.player;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * List / grid adapter for folders + video/audio files.
 *
 * v6 polish — no more black rectangles or floating blue text:
 *  - Folders show a proper blue folder icon on a light tile (never the
 *    old dark navy thumb_placeholder, which rendered as an empty black
 *    box). Videos show a real extracted frame; when no frame can be
 *    extracted they keep a proper blue video icon on a light tile —
 *    never a black box (see ThumbnailLoader).
 *  - "Up next" / "Resume" / "Watched" are proper small PILL badges
 *    (rounded background, coloured per meaning), not floating blue
 *    bold text under the filename.
 *  - Subtitles are short and useful: "Folder", "Video", "Audio",
 *    "File" — the old " • Network" suffix added nothing.
 *  - The "Scan network for servers" pseudo-row gets a server icon and
 *    a real subtitle instead of looking like an empty folder.
 */
public class MediaAdapter extends RecyclerView.Adapter<MediaAdapter.VH> {
    public static final int MODE_LIST = 0;
    public static final int MODE_GRID = 1;
    /** v2.5.8-phone: Home's horizontal Favorite row — one pinned
     *  folder per card (item_favorite_card.xml). Same binding as
     *  the browser rows (folder icon + name), so a favourite
     *  looks identical everywhere.
     *  v2.5.9-phone: NO "Folder" subtitle on these cards — the
     *  subtitle view is GONE in MODE_FAV (see onBindViewHolder).
     *  Browser rows still show "Folder" for folders. */
    public static final int MODE_FAV = 2;
    /** 4.1 Phase 4: Copy/Move picker rows (item_pick_folder.xml,
     *  design §4.13): folder icon, name, "4 folders" / "12 videos" /
     *  "8 files" / "Empty", chevron. */
    public static final int MODE_PICK = 3;

    public interface Listener {
        void onClick(MediaItem item);
        void onLongClick(MediaItem item);
        /** 4.1: the row's ⋮ button. */
        default void onMore(MediaItem item) {}
        /** 4.1: does this row get a ⋮ button? */
        default boolean hasMore(MediaItem item) { return false; }
    }

    private final List<MediaItem> items = new ArrayList<>();
    private int mode = MODE_LIST;
    private int nextIndex = -1;
    private final HistoryStore history;
    private final ThumbnailLoader thumbs;
    private final Listener listener;
    private String smbUser, smbPass;
    /** v2.5-phone: multi-select — the URIs currently selected in
     *  this folder. The browser owns the set; the adapter only
     *  renders it (a blue check on selected rows). setItems() never
     *  clears it — the browser prunes it when the list reloads. */
    private final java.util.Set<String> selected = new java.util.HashSet<>();

    /** v2.5-phone: replace the selection (after a reload/prune). */
    public void setSelectedUris(java.util.Set<String> uris) {
        selected.clear();
        if (uris != null) selected.addAll(uris);
        notifyDataSetChanged();
    }

    /** v2.5-phone: toggle one row's selection, repainting only it. */
    public void setItemSelected(String uri, boolean sel) {
        if (sel) selected.add(uri); else selected.remove(uri);
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).uri.equals(uri)) { notifyItemChanged(i); return; }
        }
    }

    /** v2.5-phone: clear the selection (exiting selection mode). */
    public void clearSelection() {
        if (!selected.isEmpty()) {
            selected.clear();
            notifyDataSetChanged();
        }
    }

    /** v1.0 FINAL — badge colours as constants. Before this,
     *  onBindViewHolder called Color.parseColor("#...") for EVERY
     *  badged row on EVERY bind (string parse + allocation per row,
     *  per scroll). Same colours, zero per-bind work. */
    // 4.1: badge colours come from the theme (Up next = accent ink,
    // Watched = secondary text); Resume stays the fixed design green.

    public MediaAdapter(HistoryStore history, ThumbnailLoader thumbs, Listener listener) {
        this.history = history;
        this.thumbs = thumbs;
        this.listener = listener;
    }

    public void setItems(List<MediaItem> list) {
        items.clear();
        items.addAll(list);
        nextIndex = history.nextUnwatchedIndex(items);
        notifyDataSetChanged();
    }

    public List<MediaItem> getItems() { return items; }

    /** 4.1: set by BrowserActivity's selection mode — no ⋮ while selecting. */
    private boolean selectionActive = false;
    public void setSelectionActive(boolean on) { selectionActive = on; }

    public void setMode(int m) { mode = m; notifyDataSetChanged(); }
    public int getMode() { return mode; }
    public int getNextIndex() { return nextIndex; }
    public void setSmbCreds(String u, String p) { smbUser = u; smbPass = p; }

    @Override public int getItemViewType(int position) { return mode; }

    @NonNull
    @Override public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        int layout;
        if (viewType == MODE_GRID) layout = R.layout.item_media_grid;
        else if (viewType == MODE_FAV) layout = R.layout.item_favorite_card;
        else if (viewType == MODE_PICK) layout = R.layout.item_pick_folder;
        else layout = R.layout.item_media_list;
        View v = LayoutInflater.from(parent.getContext()).inflate(layout, parent, false);
        return new VH(v, listener);
    }

    private static int dp(View v, int dp) {
        return (int) (dp * v.getResources().getDisplayMetrics().density + 0.5f);
    }

    /** Show a vector icon centred on the light tile (for folders / scan / audio). */
    private void setIcon(VH h, int res) {
        h.thumb.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int pad = dp(h.itemView, mode == MODE_LIST ? 12 : mode == MODE_GRID ? 24 : 12);
        h.thumb.setPadding(pad, pad, pad, pad);
        h.thumb.setImageResource(res);
        // 4.1: folder / audio tiles are accent-soft with an accent icon.
        if (mode != MODE_FAV) {
            h.thumb.setBackgroundResource(mode == MODE_GRID ? R.drawable.thumb_bg_tile : R.drawable.thumb_bg_light);
        }
        androidx.core.widget.ImageViewCompat.setImageTintList(h.thumb,
                android.content.res.ColorStateList.valueOf(Themes.color(h.itemView.getContext(), R.attr.nexAccentFg)));
    }

    /** Prepare the thumb for a real video frame (full-bleed, cropped). */
    private void setFrame(VH h) {
        h.thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        h.thumb.setPadding(0, 0, 0, 0);
        // 4.1: video frames sit on the fixed #1B2A3D placeholder, untinted.
        androidx.core.widget.ImageViewCompat.setImageTintList(h.thumb, null);
        if (mode != MODE_FAV) {
            h.thumb.setBackgroundResource(mode == MODE_GRID ? R.drawable.thumb_bg_tile_video : R.drawable.thumb_bg_video);
        }
    }

    // ---- 4.1: folder video counts ---------------------------------------
    private final java.util.Map<String, Integer> folderCounts = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Set<String> counting = java.util.Collections.newSetFromMap(
            new java.util.concurrent.ConcurrentHashMap<String, Boolean>());
    private static final java.util.concurrent.ExecutorService COUNTER =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private final android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());

    private String folderSub(final MediaItem item) {
        if (item.isSmb || item.uri == null || item.uri.isEmpty() || mode == MODE_FAV) return "Folder";
        Integer n = folderCounts.get(item.uri);
        if (n != null) return n == 0 ? "Folder" : n + (n == 1 ? " video" : " videos");
        if (counting.add(item.uri)) {
            COUNTER.execute(new Runnable() {
                @Override public void run() {
                    int c = 0;
                    java.io.File[] files = new java.io.File(item.uri).listFiles();
                    if (files != null) {
                        for (java.io.File f : files) {
                            if (f.isFile() && new MediaItem(f.getName(), f.getAbsolutePath(), false, false, 0).isVideo()) c++;
                        }
                    }
                    folderCounts.put(item.uri, c);
                    counting.remove(item.uri);
                    mainHandler.post(new Runnable() {
                        @Override public void run() {
                            int pos = items.indexOf(item);
                            if (pos >= 0) notifyItemChanged(pos);
                        }
                    });
                }
            });
        }
        return "Folder";
    }

    @Override public void onBindViewHolder(@NonNull VH h, int position) {
        final MediaItem item = items.get(position);
        if (mode == MODE_PICK) { bindPick(h, item); return; }
        h.name.setText(item.displayName());
        // v12: recycled rows must not keep a previous video's badge.
        h.resBadge.setVisibility(View.GONE);
        String sub;
        // v3.3-phone: the "nexplayer://scan" row is gone (removed
        // from BrowserActivity.loadItems — port of TV 3.0.1). No
        // special case here any more; a server row is a directory
        // and takes the Folder branch below.
        if (item.isDirectory) {
            // 4.1: local folders show their video count ("12 videos",
            // design §4.5), counted once in the background and cached.
            sub = folderSub(item);
            setIcon(h, R.drawable.ic_folder);
        } else if (item.isApk()) {
            // v1.2: APK rows are distinct, never playable. Package
            // icon, name + size, NO video frame, NO resolution badge,
            // NO thumbnail/parse attempt (thumbs.load is only called
            // for video below). No history badge either — the badge
            // block is gated on isVideo().
            sub = item.size > 0 ? "APK • " + MediaItem.formatSize(item.size) : "APK";
            setIcon(h, R.drawable.ic_apk);
        } else if (item.isVideo()) {
            sub = videoSub(item);
            setFrame(h);
            // v12: resolution badge, bottom-right of the thumbnail.
            // Shown from the cache when already known, and again when
            // the thumbnail load finishes (the load is what extracts
            // the resolution). Never a wrong badge: no label, no badge.
            String res = thumbs.resolutionFor(item.uri);
            if (res != null) {
                h.resBadge.setText(res);
                h.resBadge.setVisibility(View.VISIBLE);
            }
            thumbs.load(item, h.thumb, smbUser, smbPass, new Runnable() {
                @Override public void run() {
                    String r = thumbs.resolutionFor(item.uri);
                    if (r != null && item.uri.equals(h.thumb.getTag())) {
                        h.resBadge.setText(r);
                        h.resBadge.setVisibility(View.VISIBLE);
                    }
                }
            });
        } else if (item.isAudio()) {
            sub = "Audio";
            setIcon(h, R.drawable.ic_audio);
        } else {
            sub = "File";
            setIcon(h, R.drawable.ic_video);
        }
        h.sub.setText(sub);
        // v2.5.9-phone: the Home Favorite cards show icon + name
        // ONLY — the "Folder" subtitle is gone there (Neel: "it
        // says Folder, shouldn't say"). The view stays in the
        // layout (the ViewHolder binds every id) but is GONE in
        // MODE_FAV. Browser rows are untouched: folders there
        // still show "Folder" like everywhere else.
        if (mode == MODE_FAV) h.sub.setVisibility(View.GONE);
        else h.sub.setVisibility(View.VISIBLE);
        // v2.5-phone: multi-select — a blue check on selected rows.
        if (h.check != null) {
            h.check.setVisibility(selected.contains(item.uri) ? View.VISIBLE : View.GONE);
        }
        // 4.1: a selected row also gets the accent fill + border.
        h.itemView.setActivated(selected.contains(item.uri));
        // 4.1: 3dp watched-progress bar under video thumbnails.
        if (h.progress != null) {
            int pct = (!item.isDirectory && item.isVideo()) ? history.progressPercent(item.uri) : 0;
            h.progress.setVisibility(pct > 0 ? View.VISIBLE : View.GONE);
            h.progress.setProgress(pct);
        }
        // Badge: a proper small pill, coloured by meaning.
        h.badge.setVisibility(View.GONE);
        android.content.Context ctx = h.itemView.getContext();
        if (!item.isDirectory && item.isVideo()) {
            if (position == nextIndex) {
                h.badge.setVisibility(View.VISIBLE);
                h.badge.setText("Up next");
                h.badge.setBackgroundResource(R.drawable.badge_bg);
                h.badge.setTextColor(Themes.color(ctx, R.attr.nexAccentInk));
            } else if (history.resumePosition(item.uri) > 0) {
                h.badge.setVisibility(View.VISIBLE);
                h.badge.setText("Resume");
                h.badge.setBackgroundResource(R.drawable.badge_bg_green);
                h.badge.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.nex_green_ink));
            } else if (history.isWatched(item.uri)) {
                h.badge.setVisibility(View.VISIBLE);
                h.badge.setText("Watched");
                h.badge.setBackgroundResource(R.drawable.badge_bg_grey);
                h.badge.setTextColor(Themes.color(ctx, R.attr.nexText2));
            }
        }
        // v1.0 FINAL: the click listeners live on the ViewHolder
        // (set once in its constructor) and read its current item —
        // before this, onBindViewHolder allocated a new OnClickListener
        // AND a new OnLongClickListener for every row on every bind.
        // Same callback, same item; only the allocation is gone.
        h.current = item;
        // 4.1: ⋮ button (not in selection mode — there a tap selects).
        if (h.more != null) {
            boolean show = selected.isEmpty() && !selectionActive && listener.hasMore(item);
            h.more.setVisibility(show ? View.VISIBLE : View.GONE);
            if (show) h.more.setContentDescription("More options for " + item.name);
        }
    }

    // ---- 4.1 Phase 4: Copy/Move picker rows ----------------------------
    /** Set by the picker: what the rows are ("" folders, "share",
     *  "drive"), so the sub line says "Shared folder" / "USB drive". */
    private String pickKind = "";
    public void setPickKind(String kind) { pickKind = kind == null ? "" : kind; }
    private final java.util.Map<String, String> pickSubs = new java.util.concurrent.ConcurrentHashMap<>();

    private void bindPick(final VH h, final MediaItem item) {
        h.current = item;
        h.name.setText(item.displayName());
        android.content.Context ctx = h.itemView.getContext();
        if ("drive".equals(pickKind)) {
            h.thumb.setImageResource(R.drawable.ic_usb);
            h.sub.setText(R.string.pick_sub_drive);
            return;
        }
        h.thumb.setImageResource(R.drawable.ic_folder);
        if ("share".equals(pickKind)) { h.sub.setText(R.string.pick_sub_share); return; }
        if (item.isSmb || item.uri == null) { h.sub.setText("Folder"); return; }
        String sub = pickSubs.get(item.uri);
        h.sub.setText(sub == null ? "" : sub);
        if (sub != null || !counting.add("pick:" + item.uri)) return;
        final android.content.res.Resources res = ctx.getResources();
        COUNTER.execute(new Runnable() {
            @Override public void run() {
                int dirs = 0, videos = 0, files = 0;
                java.io.File[] list = new java.io.File(item.uri).listFiles();
                if (list != null) {
                    for (java.io.File f : list) {
                        if (f.getName().startsWith(".")) continue;
                        if (f.isDirectory()) dirs++;
                        else if (new MediaItem(f.getName(), f.getAbsolutePath(), false, false, 0).isVideo()) videos++;
                        else files++;
                    }
                }
                // Like the design: videos first, else folders, else files.
                String text = videos > 0 ? res.getQuantityString(R.plurals.n_videos, videos, videos)
                        : dirs > 0 ? res.getQuantityString(R.plurals.n_folders, dirs, dirs)
                        : files > 0 ? res.getQuantityString(R.plurals.n_files, files, files)
                        : res.getString(R.string.pick_sub_empty);
                pickSubs.put(item.uri, text);
                counting.remove("pick:" + item.uri);
                mainHandler.post(new Runnable() {
                    @Override public void run() {
                        int pos = items.indexOf(item);
                        if (pos >= 0) notifyItemChanged(pos);
                    }
                });
            }
        });
    }

    /** 4.1: video row meta, like the design: "57 min · 2.1 GB", or
     *  "17 min left · 1.8 GB" when partly watched. The length is only
     *  known once the video has played (history); size when listed.
     *  Falls back to "Video" when neither is known. */
    private String videoSub(MediaItem item) {
        StringBuilder b = new StringBuilder();
        long dur = history.durationMs(item.uri);
        long pos = history.resumePosition(item.uri);
        if (dur > 0 && pos > 0) b.append(formatMinutes(dur - pos)).append(" left");
        else if (dur > 0) b.append(formatMinutes(dur));
        if (item.size > 0) {
            if (b.length() > 0) b.append(" \u00B7 ");
            b.append(MediaItem.formatSize(item.size));
        }
        return b.length() == 0 ? "Video" : b.toString();
    }

    private static String formatMinutes(long ms) {
        long min = Math.max(1, Math.round(ms / 60000.0));
        return min >= 60 ? (min / 60) + " h " + (min % 60) + " min" : min + " min";
    }

    @Override public int getItemCount() { return items.size(); }

    static class VH extends RecyclerView.ViewHolder {
        ImageView thumb, check;
        android.widget.ProgressBar progress;
        View more;
        TextView name, sub, badge, resBadge;
        /** Item this holder is currently bound to (set in onBind). */
        MediaItem current;
        VH(View v, final Listener listener) {
            super(v);
            thumb = v.findViewById(R.id.itemThumb);
            check = v.findViewById(R.id.itemCheck);
            name = v.findViewById(R.id.itemName);
            sub = v.findViewById(R.id.itemSub);
            badge = v.findViewById(R.id.itemBadge);
            resBadge = v.findViewById(R.id.itemResBadge);
            progress = v.findViewById(R.id.itemProgress);
            more = v.findViewById(R.id.itemMore);
            if (more != null) more.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    if (current != null) listener.onMore(current);
                }
            });
            // 4.1: thumbnails clip to their rounded background.
            thumb.setClipToOutline(true);
            v.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    if (current != null) listener.onClick(current);
                }
            });
            v.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View view) {
                    if (current != null) listener.onLongClick(current);
                    return true;
                }
            });
        }
    }
}
