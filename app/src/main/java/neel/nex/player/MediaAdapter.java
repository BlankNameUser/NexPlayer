package neel.nex.player;

import android.graphics.Color;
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

    public interface Listener {
        void onClick(MediaItem item);
        void onLongClick(MediaItem item);
    }

    private final List<MediaItem> items = new ArrayList<>();
    private int mode = MODE_LIST;
    private int nextIndex = -1;
    private final HistoryStore history;
    private final ThumbnailLoader thumbs;
    private final Listener listener;
    private String smbUser, smbPass;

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

    public void setMode(int m) { mode = m; notifyDataSetChanged(); }
    public int getMode() { return mode; }
    public int getNextIndex() { return nextIndex; }
    public void setSmbCreds(String u, String p) { smbUser = u; smbPass = p; }

    @Override public int getItemViewType(int position) { return mode; }

    @NonNull
    @Override public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        int layout = viewType == MODE_GRID ? R.layout.item_media_grid : R.layout.item_media_list;
        View v = LayoutInflater.from(parent.getContext()).inflate(layout, parent, false);
        return new VH(v);
    }

    private static int dp(View v, int dp) {
        return (int) (dp * v.getResources().getDisplayMetrics().density + 0.5f);
    }

    /** Show a vector icon centred on the light tile (for folders / scan / audio). */
    private void setIcon(VH h, int res) {
        h.thumb.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int pad = dp(h.itemView, 12);
        h.thumb.setPadding(pad, pad, pad, pad);
        h.thumb.setImageResource(res);
    }

    /** Prepare the thumb for a real video frame (full-bleed, cropped). */
    private void setFrame(VH h) {
        h.thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        h.thumb.setPadding(0, 0, 0, 0);
    }

    @Override public void onBindViewHolder(@NonNull VH h, int position) {
        final MediaItem item = items.get(position);
        h.name.setText(item.displayName());
        // v12: recycled rows must not keep a previous video's badge.
        h.resBadge.setVisibility(View.GONE);
        String sub;
        if ("nexplayer://scan".equals(item.uri)) {
            sub = "Find SMB servers on your Wi-Fi";
            setIcon(h, R.drawable.ic_server);
        } else if (item.isDirectory) {
            sub = "Folder";
            setIcon(h, R.drawable.ic_folder);
        } else if (item.isVideo()) {
            sub = "Video";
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
        // Badge: a proper small pill, coloured by meaning.
        h.badge.setVisibility(View.GONE);
        if (!item.isDirectory && item.isVideo()) {
            if (position == nextIndex) {
                h.badge.setVisibility(View.VISIBLE);
                h.badge.setText("Up next");
                h.badge.setBackgroundResource(R.drawable.badge_bg);
                h.badge.setTextColor(Color.parseColor("#0084FF"));
            } else if (history.resumePosition(item.uri) > 0) {
                h.badge.setVisibility(View.VISIBLE);
                h.badge.setText("Resume");
                h.badge.setBackgroundResource(R.drawable.badge_bg_green);
                h.badge.setTextColor(Color.parseColor("#1E8E3E"));
            } else if (history.isWatched(item.uri)) {
                h.badge.setVisibility(View.VISIBLE);
                h.badge.setText("Watched");
                h.badge.setBackgroundResource(R.drawable.badge_bg_grey);
                h.badge.setTextColor(Color.parseColor("#65676B"));
            }
        }
        h.itemView.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { listener.onClick(item); }
        });
        h.itemView.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { listener.onLongClick(item); return true; }
        });
    }

    @Override public int getItemCount() { return items.size(); }

    static class VH extends RecyclerView.ViewHolder {
        ImageView thumb;
        TextView name, sub, badge, resBadge;
        VH(View v) {
            super(v);
            thumb = v.findViewById(R.id.itemThumb);
            name = v.findViewById(R.id.itemName);
            sub = v.findViewById(R.id.itemSub);
            badge = v.findViewById(R.id.itemBadge);
            resBadge = v.findViewById(R.id.itemResBadge);
        }
    }
}
