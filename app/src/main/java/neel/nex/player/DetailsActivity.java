package neel.nex.player;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.core.widget.ImageViewCompat;

import java.io.File;
import java.text.DateFormat;
import java.util.Date;
import java.util.List;

import jcifs.smb.SmbFile;

/**
 * 4.1: Details (⋮ › Details, design §4.10) for a video, audio file or
 * folder. Shows only what NexPlayer really knows: where it is, size,
 * date modified, length and resolution (once it has been played /
 * thumbnailed), how far you got, and the remembered audio/subtitle
 * picks. Folders show what is inside (videos, total size), counted in
 * the background.
 *
 * Tapping the hero returns RESULT_OK with RESULT_PLAY: the folder
 * screen then plays / opens the item through its usual path, so SMB
 * logins, subtitles and Up next all behave as from a normal tap.
 */
public class DetailsActivity extends ThemedActivity {
    static final int REQ_DETAILS = 7301;
    static final String EXTRA_NAME = "name", EXTRA_URI = "uri", EXTRA_IS_DIR = "is_dir",
            EXTRA_IS_SMB = "is_smb", EXTRA_SIZE = "size", EXTRA_RES = "res",
            EXTRA_SMB_USER = "smb_user", EXTRA_SMB_PASS = "smb_pass";
    /** Result extra: the uri the caller should play / open. */
    static final String RESULT_PLAY = "play_uri";

    private MediaItem item;
    private LinearLayout info;
    private TextView modifiedValue, contentsValue;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_details);
        Intent in = getIntent();
        item = new MediaItem(in.getStringExtra(EXTRA_NAME), in.getStringExtra(EXTRA_URI),
                in.getBooleanExtra(EXTRA_IS_DIR, false), in.getBooleanExtra(EXTRA_IS_SMB, false),
                in.getLongExtra(EXTRA_SIZE, 0));
        if (item.uri == null || item.name == null) { finish(); return; }
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        info = findViewById(R.id.detailsInfo);
        HistoryStore history = new HistoryStore(this);
        boolean video = !item.isDirectory && item.isVideo();

        ((TextView) findViewById(R.id.detailsName)).setText(item.name);
        TextView status = findViewById(R.id.detailsStatus);

        // Hero.
        ImageView thumb = findViewById(R.id.detailsThumb);
        View hero = findViewById(R.id.detailsHero);
        if (video) {
            new ThumbnailLoader(this).load(item, thumb,
                    in.getStringExtra(EXTRA_SMB_USER), in.getStringExtra(EXTRA_SMB_PASS));
            int pct = history.progressPercent(item.uri);
            ProgressBar pb = findViewById(R.id.detailsProgress);
            pb.setVisibility(pct > 0 ? View.VISIBLE : View.GONE);
            pb.setProgress(pct);
        } else {
            hero.setBackgroundResource(R.drawable.hero_bg_soft);
            thumb.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            thumb.setImageResource(item.isDirectory ? R.drawable.ic_folder : R.drawable.ic_audio);
            int pad = Math.round(60 * getResources().getDisplayMetrics().density);
            thumb.setPadding(pad, pad, pad, pad);
            ImageViewCompat.setImageTintList(thumb,
                    android.content.res.ColorStateList.valueOf(Themes.color(this, R.attr.nexAccentFg)));
            findViewById(R.id.detailsPlay).setVisibility(item.isDirectory ? View.GONE : View.VISIBLE);
        }
        hero.setContentDescription(item.isDirectory ? "Open folder" : "Play " + item.name);
        hero.setOnClickListener(v -> {
            setResult(Activity.RESULT_OK, new Intent().putExtra(RESULT_PLAY, item.uri));
            finish();
        });

        // Status line.
        long dur = history.durationMs(item.uri);
        long pos = history.resumePosition(item.uri);
        if (item.isDirectory) status.setText("Folder");
        else if (history.isWatched(item.uri)) status.setText("Watched");
        else if (pos > 0 && dur > 0) status.setText("Stopped at " + ItemMenu.clock(pos) + " of "
                + ItemMenu.clock(dur) + " · " + ItemMenu.minutes(dur - pos) + " left");
        else if (pos > 0) status.setText("Stopped at " + ItemMenu.clock(pos));
        else status.setText(video ? "Not played yet" : item.isAudio() ? "Audio" : "");

        // Info rows.
        row(R.string.details_location, locationOf(item));
        if (item.isDirectory) {
            contentsValue = row(R.string.details_contents, getString(R.string.details_counting));
        } else {
            row(R.string.details_type, typeOf(item.name));
            if (item.size > 0) row(R.string.details_size, MediaItem.formatSize(item.size));
            if (video || item.isAudio()) {
                row(R.string.details_duration, dur > 0 ? durationText(dur) : getString(R.string.details_unknown));
            }
            String res = in.getStringExtra(EXTRA_RES);
            if (video && res != null) row(R.string.details_resolution, res);
        }
        modifiedValue = row(R.string.details_modified, "…");
        if (!item.isDirectory) {
            String remembered = rememberedTracks(item.uri);
            if (remembered != null) row(R.string.details_remembered, remembered);
        }
        loadSlowFacts(in.getStringExtra(EXTRA_SMB_USER), in.getStringExtra(EXTRA_SMB_PASS));
    }

    private TextView row(int key, String value) {
        if (info.getChildCount() > 0) {
            View rule = new View(this);
            rule.setBackgroundColor(Themes.color(this, R.attr.nexDivider));
            info.addView(rule, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1,
                    Math.round(getResources().getDisplayMetrics().density))));
        }
        View r = LayoutInflater.from(this).inflate(R.layout.item_details_row, info, false);
        ((TextView) r.findViewById(R.id.detailsKey)).setText(key);
        TextView v = r.findViewById(R.id.detailsValue);
        v.setText(value);
        info.addView(r);
        return v;
    }

    /** Modified date (+ folder contents), off the UI thread — SMB is
     *  network I/O, and a big folder takes a moment to count. */
    private void loadSlowFacts(final String user, final String pass) {
        new Thread(() -> {
            long modified = 0;
            String contents = null;
            try {
                if (item.isSmb) {
                    String[] c = FileOps.credsFor(this, item.uri, user, pass);
                    if (c != null) {
                        SmbClient smb = new SmbClient();
                        SmbFile f = smb.openFile(item.uri, c[0], c[1]);
                        modified = f.lastModified();
                        if (item.isDirectory) contents = summarize(FolderTree.walkSmb(smb, item.uri, c[0], c[1]));
                    }
                } else {
                    File f = new File(item.uri);
                    modified = f.lastModified();
                    if (item.isDirectory) contents = summarize(FolderTree.walkLocal(f));
                }
            } catch (Throwable t) {
                NexLog.survived("details facts", t);
            }
            final long fModified = modified;
            final String fContents = contents;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                modifiedValue.setText(fModified > 0 ? DateFormat.getDateTimeInstance(
                        DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(fModified)) : "Unknown");
                if (contentsValue != null) contentsValue.setText(fContents != null ? fContents : "Unknown");
            });
        }, "nex-details").start();
    }

    private static String summarize(List<FolderTree.Entry> entries) {
        int videos = 0, files = 0, folders = 0;
        long bytes = 0;
        for (FolderTree.Entry e : entries) {
            if (e.isDir) { folders++; continue; }
            files++;
            bytes += e.size;
            if (new MediaItem(e.name, e.uri, false, false, 0).isVideo()) videos++;
        }
        StringBuilder b = new StringBuilder();
        b.append(videos).append(videos == 1 ? " video" : " videos");
        if (files > videos) b.append(", ").append(files - videos).append(" other files");
        if (folders > 0) b.append(" in ").append(folders + 1).append(" folders");
        b.append(" · ").append(MediaItem.formatSize(bytes));
        return b.toString();
    }

    /** Parent folder, readable: "smb://NAS/TV/Severance" or a path. */
    private static String locationOf(MediaItem item) {
        String p = FileOps.parentOf(item);
        if (item.isSmb) {
            try { p = java.net.URLDecoder.decode(p.replace("+", "%2B"), "UTF-8"); } catch (Exception ignored) {}
        }
        return p.length() > 1 && p.endsWith("/") ? p.substring(0, p.length() - 1) : p;
    }

    private static String typeOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(dot + 1).toUpperCase(java.util.Locale.US) + " file" : "File";
    }

    private static String durationText(long ms) {
        long s = ms / 1000, h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        return h > 0 ? h + " h " + m + " min" : m + " min " + String.format(java.util.Locale.US, "%02d s", sec);
    }

    private String rememberedTracks(String uri) {
        TrackPrefs tp = new TrackPrefs(this);
        String key = item.isSmb ? SmbClient.stripCredentials(uri) : uri;
        String a = tp.getAudio(key), s = tp.getSub(key);
        if (a == null && s == null) return null;
        StringBuilder b = new StringBuilder();
        if (a != null) b.append("Audio: ").append(TrackPrefs.VALUE_OFF.equals(a) ? "Off" : a);
        if (s != null) {
            if (b.length() > 0) b.append(" · ");
            b.append("Subtitles: ").append(TrackPrefs.VALUE_OFF.equals(s) ? "Off" : s);
        }
        return b.toString();
    }
}
