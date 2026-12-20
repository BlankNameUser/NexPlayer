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
 *  - "Up next" / "Resume" / "Watched" are proper small PILL badges.
 *  - Subtitles are short and useful: "Folder", "Video", "Audio", "File".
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

    /** Prefs booleans + theme colours, read once per list instead
     *  of per bind. setItems marks them dirty; the first bind
     *  after it refreshes them from that row's context. */
    private boolean cacheDirty = true, cachedPrivacy, cachedShowHidden;
    private android.content.res.ColorStateList cachedAccentFg;
    private int cachedAccentInk, cachedText2, cachedGreenInk;
    /** URIs in the current list (drops queued counts for folders no longer bound). */
    private volatile java.util.Set<String> boundUris = java.util.Collections.emptySet();

    private void refreshCached(android.content.Context ctx) {
        if (!cacheDirty) return;
        cacheDirty = false; // refreshed once, then per-bind free
        Prefs prefs = new Prefs(ctx);
        cachedPrivacy = prefs.hiddenFoldersPrivate();
        cachedShowHidden = prefs.showNomediaVideos();
        cachedAccentFg = android.content.res.ColorStateList.valueOf(Themes.color(ctx, R.attr.nexAccentFg));
        cachedAccentInk = Themes.color(ctx, R.attr.nexAccentInk);
        cachedText2 = Themes.color(ctx, R.attr.nexText2);
        cachedGreenInk = androidx.core.content.ContextCompat.getColor(ctx, R.color.nex_green_ink);
    }

    public void setItems(List<MediaItem> list) {
        items.clear();
        items.addAll(list);
        cacheDirty = true;
        java.util.Set<String> uris = new java.util.HashSet<>();
        for (MediaItem it : list) if (it.uri != null) uris.add(it.uri);
        boundUris = uris;
        nextIndex = nextUnwatchedDisplayIndex();
        notifyDataSetChanged();
    }

    /** 4.1 R4: the "Up next" episode is decided in natural
     *  (episode) order, never display order — with Z-A / Largest /
     *  Newest sorting, the old code highlighted whatever happened
     *  to sit after the last watched row on screen. Returns the
     *  DISPLAY index of that episode (for the badge/scroll), or -1. */
    private int nextUnwatchedDisplayIndex() {
        List<MediaItem> videos = new ArrayList<>();
        for (MediaItem it : items) if (!it.isDirectory && it.isVideo()) videos.add(it);
        java.util.Collections.sort(videos, new java.util.Comparator<MediaItem>() {
            @Override public int compare(MediaItem a, MediaItem b) {
                return ItemSource.naturalCompare(a.name, b.name);
            }
        });
        int lastWatched = -1;
        for (int i = 0; i < videos.size(); i++) {
            if (history.isWatched(videos.get(i).uri)) lastWatched = i;
        }
        if (lastWatched + 1 >= videos.size()) return -1;
        return items.indexOf(videos.get(lastWatched + 1));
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

    /** 4.1.3/4.1.4: audio files show the 🎵 emoji and videos
     *  without a frame show the 🎬 emoji, as centred text on the
     *  same accent-soft tile the other file icons use — no vector
     *  notes / video glyph. The ImageView keeps only the tile
     *  background; clearing its tag also cancels any thumbnail or
     *  APK-icon load still in flight for the recycled row. */
    private void setEmojiTile(VH h, String emoji) {
        h.thumb.setTag(null);
        h.thumb.setImageDrawable(null);
        h.thumb.setPadding(0, 0, 0, 0);
        androidx.core.widget.ImageViewCompat.setImageTintList(h.thumb, null);
        if (mode != MODE_FAV) {
            h.thumb.setBackgroundResource(mode == MODE_GRID ? R.drawable.thumb_bg_tile : R.drawable.thumb_bg_light);
        }
        if (h.emojiView != null) {
            h.emojiView.setText(emoji);
            h.emojiView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP,
                    mode == MODE_GRID ? 44f : 28f);
            h.emojiView.setVisibility(View.VISIBLE);
        }
    }

    private void hideEmoji(VH h) {
        if (h.emojiView != null) {
            h.emojiView.setVisibility(View.GONE);
            h.emojiView.setText("");
        }
    }

    /** Show a vector icon centred on the light tile (for folders / scan). */
    private void setIcon(VH h, int res) {
        hideEmoji(h);
        h.thumb.setTag(null); // cancel any in-flight thumb for a recycled row
        h.thumb.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int pad = dp(h.itemView, mode == MODE_LIST ? 12 : mode == MODE_GRID ? 24 : 12);
        h.thumb.setPadding(pad, pad, pad, pad);
        h.thumb.setImageResource(res);
        // 4.1: folder / audio tiles are accent-soft with an accent icon.
        if (mode != MODE_FAV) {
            h.thumb.setBackgroundResource(mode == MODE_GRID ? R.drawable.thumb_bg_tile : R.drawable.thumb_bg_light);
        }
        androidx.core.widget.ImageViewCompat.setImageTintList(h.thumb, cachedAccentFg);
    }

    /** Prepare the thumb for a video: 🎬 emoji on the accent-soft
     *  tile (exactly like audio's 🎵) until ThumbnailLoader swaps in
     *  a real frame, full-bleed. Layouts without an emoji view
     *  (favourite cards) keep the old dark placeholder + glyph. */
    private void setFrame(VH h) {
        if (h.emojiView != null) {
            setEmojiTile(h, "\uD83C\uDFAC"); // 🎬
            h.thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            return;
        }
        hideEmoji(h);
        h.thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        h.thumb.setPadding(0, 0, 0, 0);
        // 4.1: video frames sit on the fixed #1B2A3D placeholder, untinted.
        androidx.core.widget.ImageViewCompat.setImageTintList(h.thumb, null);
        if (mode != MODE_FAV) {
            h.thumb.setBackgroundResource(mode == MODE_GRID ? R.drawable.thumb_bg_tile_video : R.drawable.thumb_bg_video);
        }
    }

    // ---- 4.1: folder video counts ---------------------------------------
    // uri -> {count, countedAtMs}; count -1 = the count failed.
    // 4.1 R12k: entries expire (a folder that gained videos showed a
    // stale count forever), and a failure clears the "counting"
    // flag in a finally (an exception used to leave the URI marked
    // counting for the life of the adapter, so it never retried).
    /** 4.5.0: static so Settings > Clear cache can really clear
     *  them (they were per-adapter and unreachable). Local-folder
     *  counts only — SMB rows never enter these caches — and the
     *  TTL below still bounds staleness across screens. */
    private static final java.util.Map<String, long[]> folderCounts = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, long[]> pickSubsAt = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Set<String> counting = java.util.Collections.newSetFromMap(
            new java.util.concurrent.ConcurrentHashMap<String, Boolean>());
    private static final java.util.Map<String, String> pickSubs = new java.util.concurrent.ConcurrentHashMap<>();

    /** 4.5.0: Settings > Clear cache — folder-count memory. */
    static void clearMemoryCaches() {
        folderCounts.clear();
        pickSubsAt.clear();
        pickSubs.clear();
        counting.clear();
    }
    private static final java.util.concurrent.ExecutorService COUNTER =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private final android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private static final long COUNT_TTL_MS = 2 * 60 * 1000L;
    private static final long COUNT_FAIL_TTL_MS = 30 * 1000L;

    private static boolean fresh(long[] e) {
        if (e == null) return false;
        long age = System.currentTimeMillis() - e[1];
        return age < (e[0] < 0 ? COUNT_FAIL_TTL_MS : COUNT_TTL_MS);
    }

    /** Repaint the row for a URI in the CURRENT list (the queued
     *  item object may have been replaced by a reload). */
    private void notifyUri(final String uri) {
        mainHandler.post(() -> {
            for (int i = 0; i < items.size(); i++) {
                if (uri != null && uri.equals(items.get(i).uri)) { notifyItemChanged(i); return; }
            }
        });
    }

    /** Cap the static count caches: sweep expired past 512, clear past 1000. */
    private static void trimCountCaches() {
        if (folderCounts.size() <= 512 && pickSubsAt.size() <= 512) return;
        for (java.util.Map.Entry<String, long[]> e : folderCounts.entrySet())
            if (!fresh(e.getValue())) folderCounts.remove(e.getKey());
        for (java.util.Map.Entry<String, long[]> e : pickSubsAt.entrySet())
            if (!fresh(e.getValue())) { pickSubsAt.remove(e.getKey()); pickSubs.remove(e.getKey()); }
        if (folderCounts.size() > 1000) folderCounts.clear();
        if (pickSubsAt.size() > 1000) { pickSubsAt.clear(); pickSubs.clear(); }
    }

    private String folderSub(final MediaItem item, android.content.Context ctx) {
        String folder = ctx.getString(R.string.row_folder);
        if (item.isSmb || item.uri == null || item.uri.isEmpty() || mode == MODE_FAV) return folder;
        // 4.5.2: privacy state is part of the count identity, so a
        // count taken before the toggle changed is never served.
        final boolean privacy = cachedPrivacy;
        final String countKey = item.uri + (privacy ? "|priv" : "");
        long[] e = folderCounts.get(countKey);
        if (fresh(e)) {
            return e[0] <= 0 ? folder
                    : ctx.getResources().getQuantityString(R.plurals.n_videos, (int) e[0], (int) e[0]);
        }
        if (counting.add(countKey)) {
            final boolean showHidden = cachedShowHidden;
            COUNTER.execute(new Runnable() {
                @Override public void run() {
                    // Queued while the user navigated away / another
                    // adapter counted it: skip the disk walk.
                    if (!boundUris.contains(item.uri) || fresh(folderCounts.get(countKey))) {
                        counting.remove(countKey);
                        if (boundUris.contains(item.uri)) notifyUri(item.uri);
                        return;
                    } // else: count below
                    int c = -1;
                    try {
                        java.io.File[] files = new java.io.File(item.uri).listFiles();
                        if (files != null) {
                            c = 0;
                            for (java.io.File f : files) {
                                if ((!showHidden || privacy) && f.getName().startsWith(".")) continue;
                                if (f.isFile() && new MediaItem(f.getName(), f.getAbsolutePath(), false, false, 0).isVideo()) c++;
                            }
                        }
                    } catch (Exception ignored) {
                        c = -1;
                    } finally {
                        folderCounts.put(countKey,
                                new long[]{c, System.currentTimeMillis()});
                        counting.remove(countKey);
                        trimCountCaches();
                    }
                    notifyUri(item.uri);
                }
            });
        }
        // Stale-but-known count beats a flicker back to "Folder".
        return e != null && e[0] > 0
                ? ctx.getResources().getQuantityString(R.plurals.n_videos, (int) e[0], (int) e[0])
                : folder;
    }

    @Override public void onBindViewHolder(@NonNull VH h, int position) {
        refreshCached(h.itemView.getContext());
        final MediaItem item = items.get(position);
        if (mode == MODE_PICK) { bindPick(h, item); return; }
        h.name.setText(item.displayName());
        // Recycled rows must not keep a previous row's 🎵/🎬 emoji.
        hideEmoji(h);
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
            // 5.3: a module's Network row (DLNA server) says what it is.
            sub = item.subLine != null ? item.subLine : folderSub(item, h.itemView.getContext());
            setIcon(h, R.drawable.ic_folder);
        } else if (item.isApk()) {
            // v1.2: APK rows are distinct, never playable. Package
            // icon, name + size, NO video frame, NO resolution badge,
            // NO thumbnail/parse attempt (thumbs.load is only called
            // for video below). No history badge either — the badge
            // block is gated on isVideo().
            sub = item.size > 0 ? h.itemView.getContext().getString(R.string.row_apk_size,
                        MediaItem.formatSize(item.size))
                    : h.itemView.getContext().getString(R.string.row_apk);
            // 4.1.4: generic package icon first (the clean fallback),
            // then the APK's real launcher icon replaces it when
            // ApkIconLoader extracts one (async, cached, tag-guarded).
            setIcon(h, R.drawable.ic_apk);
            ApkIconLoader.load(h.itemView.getContext(), item, h.thumb,
                    smbUser, smbPass, dp(h.itemView, mode == MODE_GRID ? 16 : 6));
        } else if (item.isVideo()) {
            sub = videoSub(item, h.itemView.getContext());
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
            // 🎬 placeholder (set by setFrame) until a real frame
            // lands; the loader hides it then, badges untouched.
            // 5.3: no frame for a module item (DLNA): reading it would
            // be Java-side HTTP; the 🎬 tile from setFrame stays.
            if (item.sourceModuleId == null) thumbs.load(item, h.thumb, smbUser, smbPass, new Runnable() {
                @Override public void run() {
                    String r = thumbs.resolutionFor(item.uri);
                    if (r != null && item.uri.equals(h.thumb.getTag())) {
                        h.resBadge.setText(r);
                        h.resBadge.setVisibility(View.VISIBLE);
                    }
                }
            }, h.emojiView);
        } else if (item.isAudio()) {
            sub = h.itemView.getContext().getString(R.string.row_audio);
            setEmojiTile(h, "\uD83C\uDFB5"); // 🎵
        } else {
            sub = h.itemView.getContext().getString(R.string.row_file);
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
                h.badge.setText(R.string.row_badge_up_next);
                h.badge.setBackgroundResource(R.drawable.badge_bg);
                h.badge.setTextColor(cachedAccentInk);
            } else if (history.resumePosition(item.uri) > 0) {
                h.badge.setVisibility(View.VISIBLE);
                h.badge.setText(R.string.row_badge_resume);
                h.badge.setBackgroundResource(R.drawable.badge_bg_green);
                h.badge.setTextColor(cachedGreenInk);
            } else if (history.isWatched(item.uri)) {
                h.badge.setVisibility(View.VISIBLE);
                h.badge.setText(R.string.row_badge_watched);
                h.badge.setBackgroundResource(R.drawable.badge_bg_grey);
                h.badge.setTextColor(cachedText2);
            }
        }
        // 5.1: a module's badge (NexModuleBrowser) when the host has
        // none of its own for this row.
        if (h.badge.getVisibility() != View.VISIBLE && item.moduleBadge != null) {
            h.badge.setVisibility(View.VISIBLE);
            h.badge.setText(item.moduleBadge);
            h.badge.setBackgroundResource(R.drawable.badge_bg_grey);
            h.badge.setTextColor(cachedText2);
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
            if (show) h.more.setContentDescription(ctx.getString(R.string.row_more_options, item.name));
        }
    }

    // ---- 4.1 Phase 4: Copy/Move picker rows ----------------------------
    /** Set by the picker: what the rows are ("" folders, "share",
     *  "drive"), so the sub line says "Shared folder" / "USB drive". */
    private String pickKind = "";
    public void setPickKind(String kind) { pickKind = kind == null ? "" : kind; }

    private void bindPick(final VH h, final MediaItem item) {
        hideEmoji(h);
        h.thumb.setTag(null);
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
        if (item.isSmb || item.uri == null) { h.sub.setText(R.string.row_folder); return; }
        final boolean privacy = cachedPrivacy;
        final String pickKey = item.uri + (privacy ? "|priv" : "");
        String sub = pickSubs.get(pickKey);
        h.sub.setText(sub == null ? "" : sub);
        long[] at = pickSubsAt.get(pickKey);
        if ((sub != null && fresh(at)) || !counting.add("pick:" + pickKey)) return;
        final android.content.res.Resources res = ctx.getResources();
        final boolean showHidden = cachedShowHidden;
        COUNTER.execute(new Runnable() {
            @Override public void run() {
                if (!boundUris.contains(item.uri) || fresh(pickSubsAt.get(pickKey))) {
                    counting.remove("pick:" + pickKey);
                    if (boundUris.contains(item.uri)) notifyUri(item.uri);
                    return;
                } // else: count below
                String text = null;
                try {
                    int dirs = 0, videos = 0, files = 0;
                    java.io.File[] list = new java.io.File(item.uri).listFiles();
                    if (list == null) throw new java.io.IOException("unreadable");
                    for (java.io.File f : list) {
                        if ((!showHidden || privacy) && f.getName().startsWith(".")) continue;
                        if (f.isDirectory()) dirs++;
                        else if (new MediaItem(f.getName(), f.getAbsolutePath(), false, false, 0).isVideo()) videos++;
                        else files++;
                    }
                    // Like the design: videos first, else folders, else files.
                    text = videos > 0 ? res.getQuantityString(R.plurals.n_videos, videos, videos)
                            : dirs > 0 ? res.getQuantityString(R.plurals.n_folders, dirs, dirs)
                            : files > 0 ? res.getQuantityString(R.plurals.n_files, files, files)
                            : res.getString(R.string.pick_sub_empty);
                } catch (Exception ignored) {
                    text = null; // failed: retry after the fail TTL, never stuck
                } finally {
                    if (text != null) pickSubs.put(pickKey, text);
                    pickSubsAt.put(pickKey, new long[]{text == null ? -1 : 0,
                            System.currentTimeMillis()});
                    counting.remove("pick:" + pickKey);
                    trimCountCaches();
                }
                notifyUri(item.uri);
            }
        });
    }

    /** 4.1: video row meta, like the design: "57 min · 2.1 GB", or
     *  "17 min left · 1.8 GB" when partly watched. The length is only
     *  known once the video has played (history); size when listed.
     *  Falls back to "Video" when neither is known. */
    private String videoSub(MediaItem item, android.content.Context ctx) {
        StringBuilder b = new StringBuilder();
        long dur = history.durationMs(item.uri);
        long pos = history.resumePosition(item.uri);
        if (dur > 0 && pos > 0) b.append(ctx.getString(R.string.row_left, formatMinutes(ctx, dur - pos)));
        else if (dur > 0) b.append(formatMinutes(ctx, dur));
        if (item.size > 0) {
            if (b.length() > 0) b.append(" \u00B7 ");
            b.append(MediaItem.formatSize(item.size));
        }
        return b.length() == 0 ? ctx.getString(R.string.row_video) : b.toString();
    }

    private static String formatMinutes(android.content.Context ctx, long ms) {
        long min = Math.max(1, Math.round(ms / 60000.0));
        return min >= 60 ? ctx.getString(R.string.row_hours_minutes, (int) (min / 60), (int) (min % 60))
                : ctx.getString(R.string.row_minutes, (int) min);
    }

    @Override public int getItemCount() { return items.size(); }

    static class VH extends RecyclerView.ViewHolder {
        ImageView thumb, check;
        android.widget.ProgressBar progress;
        View more;
        TextView name, sub, badge, resBadge, emojiView;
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
            emojiView = v.findViewById(R.id.itemTypeEmoji); // list/grid only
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
