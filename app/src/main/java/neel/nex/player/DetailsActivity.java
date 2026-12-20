package neel.nex.player;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.core.widget.ImageViewCompat;

import java.io.File;
import java.text.DateFormat;
import java.util.Date;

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
            EXTRA_SMB_USER = "smb_user", EXTRA_SMB_PASS = "smb_pass",
            /* 5.3: a network-source module's item (DLNA) */
            EXTRA_KIND = "kind", EXTRA_SOURCE_MODULE = "source_module";
    /** Result extra: the uri the caller should play / open. */
    static final String RESULT_PLAY = "play_uri";

    private MediaItem item;
    private LinearLayout info;
    private TextView modifiedValue, contentsValue, sizeValue, durationValue, resolutionValue;
    /** Set in onDestroy: the background walk/metadata work checks
     *  it and stops instead of running on for a dead screen. */
    private volatile boolean destroyed = false;
    private boolean signInPrompted = false;

    @Override protected void onDestroy() {
        destroyed = true;
        super.onDestroy();
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_details);
        Intent in = getIntent();
        item = new MediaItem(in.getStringExtra(EXTRA_NAME), in.getStringExtra(EXTRA_URI),
                in.getBooleanExtra(EXTRA_IS_DIR, false), in.getBooleanExtra(EXTRA_IS_SMB, false),
                in.getLongExtra(EXTRA_SIZE, 0));
        if (item.uri == null || item.name == null) { finish(); return; }
        item.kind = in.getStringExtra(EXTRA_KIND);
        item.sourceModuleId = in.getStringExtra(EXTRA_SOURCE_MODULE);
        // 5.3: a module item (DLNA) shows what the listing gave: name,
        // type, size and length when known. No frame, no file facts,
        // no module part — those would read the file over HTTP.
        final boolean fromModule = item.sourceModuleId != null;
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
            // 4.1.4: 🎬 emoji on the accent-soft hero (like audio's
            // 🎵) until a real frame lands; the loader hides it then.
            // The play ring stays on top either way.
            hero.setBackgroundResource(R.drawable.hero_bg_soft);
            TextView emoji = addHeroEmoji(hero, "\uD83C\uDFAC"); // 🎬
            // While the light soft placeholder shows, the hero uses
            // the themed ripple and accent play ring from the layout;
            // once a real frame lands (emoji hidden by the loader),
            // swap back to the white ripple/ring that reads on video.
            // The loader also calls back with the emoji still visible
            // when only the resolution is known — keep the soft look
            // then, no frame is showing.
            if (!fromModule) new ThumbnailLoader(this).load(item, thumb,
                    in.getStringExtra(EXTRA_SMB_USER), in.getStringExtra(EXTRA_SMB_PASS),
                    () -> {
                        if (emoji.getVisibility() == View.VISIBLE) return;
                        hero.setForeground(getDrawable(R.drawable.ripple_white_r18));
                        ImageView play = findViewById(R.id.detailsPlay);
                        play.setBackgroundResource(R.drawable.play_ring);
                        ImageViewCompat.setImageTintList(play,
                                android.content.res.ColorStateList.valueOf(0xFFFFFFFF));
                    }, emoji);
            int pct = history.progressPercent(item.uri);
            ProgressBar pb = findViewById(R.id.detailsProgress);
            pb.setVisibility(pct > 0 ? View.VISIBLE : View.GONE);
            pb.setProgress(pct);
        } else if (!item.isDirectory && item.isAudio()) {
            // 4.1.3: 🎵 emoji as text, same as the rows — no vector
            // notes. The details layout is not ours to edit, so the
            // emoji is an overlay TextView in the hero frame, centred
            // where the icon sat (the play ring stays on top of it).
            hero.setBackgroundResource(R.drawable.hero_bg_soft);
            thumb.setImageDrawable(null);
            thumb.setPadding(0, 0, 0, 0);
            ImageViewCompat.setImageTintList(thumb, null);
            addHeroEmoji(hero, "\uD83C\uDFB5"); // 🎵
            findViewById(R.id.detailsPlay).setVisibility(View.VISIBLE);
        } else if (!item.isDirectory && item.isApk()) {
            // 4.1.4: real launcher icon over the generic fallback.
            // Tapping the hero still returns to the browser, whose
            // normal tap path runs the install prompt — so no play
            // ring here (it is not playback).
            hero.setBackgroundResource(R.drawable.hero_bg_soft);
            thumb.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            thumb.setImageResource(R.drawable.ic_apk);
            int pad = Math.round(60 * getResources().getDisplayMetrics().density);
            thumb.setPadding(pad, pad, pad, pad);
            ImageViewCompat.setImageTintList(thumb,
                    android.content.res.ColorStateList.valueOf(Themes.color(this, R.attr.nexAccentFg)));
            ApkIconLoader.load(this, item, thumb,
                    in.getStringExtra(EXTRA_SMB_USER), in.getStringExtra(EXTRA_SMB_PASS),
                    Math.round(48 * getResources().getDisplayMetrics().density));
            findViewById(R.id.detailsPlay).setVisibility(View.GONE);
        } else {
            hero.setBackgroundResource(R.drawable.hero_bg_soft);
            thumb.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            thumb.setImageResource(R.drawable.ic_folder);
            int pad = Math.round(60 * getResources().getDisplayMetrics().density);
            thumb.setPadding(pad, pad, pad, pad);
            ImageViewCompat.setImageTintList(thumb,
                    android.content.res.ColorStateList.valueOf(Themes.color(this, R.attr.nexAccentFg)));
            findViewById(R.id.detailsPlay).setVisibility(View.GONE);
        }
        hero.setContentDescription(item.isDirectory
                ? getString(R.string.details_open_folder)
                : item.isApk()
                        ? getString(R.string.apk_install_install) + " " + item.name
                        : getString(R.string.details_play_named, item.name));
        hero.setOnClickListener(v -> {
            setResult(Activity.RESULT_OK, new Intent().putExtra(RESULT_PLAY, item.uri));
            finish();
        });

        // Status line.
        long dur = history.durationMs(item.uri);
        long pos = history.resumePosition(item.uri);
        if (item.isDirectory) status.setText(R.string.fileops_folder);
        else if (history.isWatched(item.uri)) status.setText(R.string.details_watched);
        else if (pos > 0 && dur > 0) status.setText(getString(R.string.details_stopped_of,
                ItemMenu.clock(pos), ItemMenu.clock(dur), ItemMenu.minutes(dur - pos)));
        else if (pos > 0) status.setText(getString(R.string.details_stopped, ItemMenu.clock(pos)));
        else status.setText(video ? getString(R.string.details_not_played)
                : item.isAudio() ? getString(R.string.fileops_audio)
                : item.isApk() ? getString(R.string.row_apk) : "");

        // Info rows.
        row(R.string.details_location, locationOf(item));
        if (item.isDirectory) {
            contentsValue = row(R.string.details_contents, getString(R.string.details_counting));
        } else {
            row(R.string.details_type, typeOf(item.name));
            sizeValue = row(R.string.details_size, item.size > 0
                    ? MediaItem.formatSize(item.size) : getString(R.string.details_unknown));
            if (video || item.isAudio()) {
                durationValue = row(R.string.details_duration,
                        dur > 0 ? durationText(dur) : getString(R.string.details_unknown));
            }
            if (video) {
                String res = in.getStringExtra(EXTRA_RES);
                resolutionValue = row(R.string.details_resolution,
                        res != null ? res : getString(R.string.details_unknown));
            }
        }
        if (fromModule) return;
        modifiedValue = row(R.string.details_modified, "…");
        String remembered = rememberedTracks(item.uri);
        if (remembered != null) row(R.string.details_remembered, remembered);
        // 5.2: a Media Info module's part, under the host's rows.
        if (!item.isDirectory && (video || item.isAudio())) addModulePart(item);
        loadSlowFacts(in.getStringExtra(EXTRA_SMB_USER), in.getStringExtra(EXTRA_SMB_PASS));
    }

    /** Centred 64sp emoji overlay in the hero, above the thumb and
     *  below the play ring / progress (the details layout is not
     *  ours to edit, so this is added in code like 🎵 was). */
    private TextView addHeroEmoji(View hero, String emojiText) {
        TextView emoji = new TextView(this);
        emoji.setText(emojiText);
        emoji.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 64f);
        emoji.setGravity(android.view.Gravity.CENTER);
        emoji.setIncludeFontPadding(false);
        emoji.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ((android.widget.FrameLayout) hero).addView(emoji,
                1, // above the thumb, below the play ring / progress
                new android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
        return emoji;
    }

    /** 5.2: the serving NexModuleMediaInfo's view, right under the info
     *  card (same scroll). Nothing is added without such a module. */
    private void addModulePart(MediaItem item) {
        View part = MediaInfoSlots.detailsView(this, item.uri, item.isSmb, item.name);
        if (part == null || !(info.getParent() instanceof ViewGroup)) return;
        ViewGroup parent = (ViewGroup) info.getParent();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(14 * getResources().getDisplayMetrics().density);
        try {
            parent.addView(part, parent.indexOfChild(info) + 1, lp);
        } catch (RuntimeException e) {
            android.util.Log.w("NexModules", "media info part not added", e);
        }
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

    /** Modified date (+ folder contents, size, duration, resolution),
     *  off the UI thread — SMB is network I/O, and a big folder takes
     *  a moment to count. The folder walk is iterative, bounded
     *  (entries + depth + time) and cancellable on destroy, with a
     *  partial result shown honestly instead of an unbounded
     *  recursive walk that outlives the screen. */
    private void loadSlowFacts(final String user, final String pass) {
        final boolean needResolution = resolutionValue != null
                && getString(R.string.details_unknown)
                        .equals(resolutionValue.getText().toString());
        new Thread(() -> {
            long modified = 0;
            long size = item.size;
            String contents = null;
            long duration = 0;
            String resolution = null;
            boolean needsSignIn = false;
            try {
                if (item.isSmb) {
                    String[] c = FileOps.credsFor(this, item.uri, user, pass);
                    // No login anywhere: try guest first (a
                    // guest-readable share needs no prompt); only a
                    // logon/access failure earns the sign-in dialog.
                    if (c == null) c = new String[]{"", ""};
                    SmbClient smb = new SmbClient(this);
                    SmbFile f = smb.openFile(item.uri, c[0], c[1]);
                    modified = f.lastModified();
                    if (!item.isDirectory && size <= 0) size = f.length();
                    if (item.isDirectory) contents = walkSmbBounded(smb, c[0], c[1]);
                    if (!item.isDirectory && item.isVideo() && needResolution) {
                        int[] dims = VlcSmb.videoDimensions(this, item.uri, c[0], c[1]);
                        if (dims != null) resolution = ThumbnailLoader.resolutionLabel(dims[0], dims[1]);
                    }
                } else {
                    File f = new File(item.uri);
                    modified = f.lastModified();
                    if (!item.isDirectory && size <= 0) size = f.length();
                    if (item.isDirectory) contents = walkLocalBounded(f);
                    else if (item.isVideo() || item.isAudio()) {
                        // Local metadata straight from the file, so
                        // duration/resolution are not "Unknown" just
                        // because it was never played.
                        android.media.MediaMetadataRetriever r =
                                new android.media.MediaMetadataRetriever();
                        try {
                            r.setDataSource(item.uri);
                            String d = r.extractMetadata(
                                    android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
                            if (d != null) duration = Long.parseLong(d);
                            String w = r.extractMetadata(
                                    android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
                            String h = r.extractMetadata(
                                    android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
                            if (w != null && h != null) {
                                resolution = ThumbnailLoader.resolutionLabel(
                                        Integer.parseInt(w), Integer.parseInt(h));
                            }
                        } catch (Exception ignored) {
                        } finally {
                            try { r.release(); } catch (Exception ignored) {}
                        }
                    }
                }
            } catch (Throwable t) {
                NexLog.survived("details facts", t);
                String m = t.getMessage() == null ? "" : t.getMessage();
                needsSignIn = item.isSmb && (m.contains("LOGON_FAILURE")
                        || m.contains("ACCESS_DENIED") || m.contains("Access is denied"));
            }
            if (destroyed) return;
            final long fModified = modified, fSize = size, fDuration = duration;
            final String fContents = contents, fResolution = resolution;
            final boolean fNeedsSignIn = needsSignIn;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                modifiedValue.setText(fModified > 0 ? DateFormat.getDateTimeInstance(
                        DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(fModified))
                        : getString(R.string.details_unknown_value));
                if (contentsValue != null) {
                    contentsValue.setText(fContents != null ? fContents
                            : getString(R.string.details_unknown_value));
                }
                if (sizeValue != null && fSize > 0) sizeValue.setText(MediaItem.formatSize(fSize));
                if (durationValue != null && fDuration > 0) {
                    durationValue.setText(durationText(fDuration));
                }
                if (resolutionValue != null && fResolution != null) {
                    resolutionValue.setText(fResolution);
                }
                if (fNeedsSignIn && !signInPrompted) {
                    signInPrompted = true;
                    FileOps.showSignIn(this, SmbClient.hostOf(item.uri),
                            new FileOps.SignInListener() {
                        @Override public void onSignIn(String u, String p) {
                            loadSlowFacts(u, p);
                        }
                        @Override public void onCancelled() { /* Unknown stays, honestly */ }
                    });
                }
            });
        }, "nex-details").start();
    }

    private static final int WALK_MAX_ENTRIES = 5000;
    private static final int WALK_MAX_DEPTH = 32;
    private static final long WALK_DEADLINE_MS = 20_000;

    private static final class WalkResult {
        int videos, files, folders;
        long bytes;
        boolean partial;
    }

    private String walkLocalBounded(File root) {
        WalkResult r = new WalkResult();
        long deadline = System.currentTimeMillis() + WALK_DEADLINE_MS;
        java.util.ArrayDeque<Object[]> stack = new java.util.ArrayDeque<>();
        stack.push(new Object[]{root, 0});
        int seen = 0;
        while (!stack.isEmpty()) {
            if (destroyed) return null;
            Object[] cur = stack.pop();
            File dir = (File) cur[0];
            int depth = (Integer) cur[1];
            File[] kids = dir.listFiles();
            if (kids == null) continue;
            for (File f : kids) {
                if (++seen > WALK_MAX_ENTRIES || System.currentTimeMillis() > deadline) {
                    r.partial = true;
                    return summarize(r);
                }
                if (f.isDirectory()) {
                    r.folders++;
                    if (depth < WALK_MAX_DEPTH) stack.push(new Object[]{f, depth + 1});
                    else r.partial = true;
                } else {
                    r.files++;
                    r.bytes += f.length();
                    if (new MediaItem(f.getName(), f.getAbsolutePath(), false, false, 0).isVideo()) {
                        r.videos++;
                    }
                }
            }
        }
        return summarize(r);
    }

    private String walkSmbBounded(SmbClient smb, String user, String pass) throws Exception {
        WalkResult r = new WalkResult();
        long deadline = System.currentTimeMillis() + WALK_DEADLINE_MS;
        java.util.ArrayDeque<Object[]> stack = new java.util.ArrayDeque<>();
        stack.push(new Object[]{smb.openFile(item.uri, user, pass), 0});
        int seen = 0;
        while (!stack.isEmpty()) {
            if (destroyed) return null;
            Object[] cur = stack.pop();
            SmbFile dir = (SmbFile) cur[0];
            int depth = (Integer) cur[1];
            SmbFile[] kids = dir.listFiles();
            if (kids == null) continue;
            for (SmbFile f : kids) {
                if (++seen > WALK_MAX_ENTRIES || System.currentTimeMillis() > deadline) {
                    r.partial = true;
                    return summarize(r);
                }
                String name = f.getName();
                if (name == null || name.equals(".") || name.equals("..")) continue;
                if (f.isDirectory()) {
                    r.folders++;
                    if (depth < WALK_MAX_DEPTH) stack.push(new Object[]{f, depth + 1});
                    else r.partial = true;
                } else {
                    r.files++;
                    try { r.bytes += f.length(); } catch (Exception ignored) {}
                    if (new MediaItem(name, name, false, false, 0).isVideo()) r.videos++;
                }
            }
        }
        return summarize(r);
    }

    private String summarize(WalkResult r) {
        StringBuilder b = new StringBuilder();
        b.append(getString(r.videos == 1 ? R.string.details_video_count
                : R.string.details_videos_count, r.videos));
        if (r.files > r.videos) {
            b.append(getString(R.string.details_other_files, r.files - r.videos));
        }
        if (r.folders > 0) b.append(getString(R.string.details_in_folders, r.folders + 1));
        b.append(" · ").append(MediaItem.formatSize(r.bytes));
        if (r.partial) b.append(getString(R.string.details_contents_partial));
        return b.toString();
    }

    /** Parent folder, readable: "smb://NAS/TV/Severance" or a path. */
    private static String locationOf(MediaItem item) {
        String p = FileOps.parentOf(item);
        if (item.isSmb) p = android.net.Uri.decode(p);
        return p.length() > 1 && p.endsWith("/") ? p.substring(0, p.length() - 1) : p;
    }

    private String typeOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? getString(R.string.details_type_file,
                name.substring(dot + 1).toUpperCase(java.util.Locale.US))
                : getString(R.string.details_type_plain);
    }

    private String durationText(long ms) {
        long s = ms / 1000, h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        return h > 0 ? getString(R.string.details_duration_hm, h, m)
                : getString(R.string.details_duration_ms, m,
                        String.format(java.util.Locale.US, "%02d", sec));
    }

    /**
     * Remembered audio/subtitle picks with the player's precedence:
     * per-file first, else the folder-level pick (labelled as such).
     * For a folder, its own folder-level picks.
     */
    private String rememberedTracks(String uri) {
        String key = item.isSmb ? SmbClient.stripCredentials(uri) : uri;
        String fileAudio = null, fileSub = null;
        if (!item.isDirectory) {
            TrackPrefs tp = new TrackPrefs(this);
            fileAudio = tp.getAudio(key);
            fileSub = tp.getSub(key);
        }
        String folderKey = item.isDirectory ? key : FileOps.parentOf(item);
        String folderAudio = new FolderAudioPrefs(this).get(folderKey);
        String folderSub = new FolderSubtitlePrefs(this).get(folderKey);
        StringBuilder b = new StringBuilder();
        appendRemembered(b, R.string.details_remembered_audio, fileAudio, folderAudio,
                TrackPrefs.VALUE_OFF);
        appendRemembered(b, R.string.details_remembered_subs, fileSub, folderSub,
                TrackPrefs.VALUE_OFF);
        return b.length() == 0 ? null : b.toString();
    }

    private void appendRemembered(StringBuilder b, int labelRes, String filePick,
                                  String folderPick, String offValue) {
        String pick = filePick != null ? filePick : folderPick;
        if (pick == null) return;
        if (b.length() > 0) b.append(" · ");
        String value = offValue.equals(pick) ? getString(R.string.details_remembered_off) : pick;
        String text = getString(labelRes, value);
        if (filePick == null) text = getString(R.string.details_remembered_folder, text);
        b.append(text);
    }
}
