package neel.nex.player;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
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
final class PlaybackLauncher {
    private final BrowserActivity activity;

    /** v1.3: URI of the video just opened in the player.
     *  When the user comes back to this folder, the next episode in
     *  this folder is offered once (see maybeShowUpNext). Cleared the
     *  first time the reloaded list is shown after the return — so the
     *  offer appears at most once per return, and never when a folder
     *  is simply opened. Set only for videos (never APKs/audio). */
    String returningFromPlayerUri = null;
    /** v1-tv3: the item the chip currently points at, if any. */
    private MediaItem lastPlayedItem;
    /** v1-tv3: the "Last played" chip (null only if the layout has
     *  no chip view — the phone layout has one since v2.1-phone). */
    View lastPlayedChip;

    PlaybackLauncher(BrowserActivity activity) {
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

    /** 4.1: one-shot flags for the ⋮ menu — the next video opened
     *  starts at 0:00 / the next folder opened plays its next video. */
    private boolean fromStartOnce = false, autoplayOnce = false;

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

    void onItemClick(MediaItem item) {
        // v2.4-phone: inside the destination picker a tap navigates
        // in-place (no new activities) — files are not openable
        // here, only folders can be entered or picked.
        if (activity.pickMode) { activity.onPickItemClick(item); return; }
        // v2.5-phone: in selection mode a tap TOGGLES the row — it
        // never opens, plays, installs or navigates. Rows that
        // cannot be selected ignore the tap.
        if (activity.selection.selectionMode) {
            if (activity.selection.isSelectable(item)) activity.selection.toggleSelection(item);
            return;
        }
        if (activity.mode == BrowserActivity.MODE_LOCAL && activity.showingShares) {
            // Tapped a share -> open it as an SMB folder.
            Intent i = new Intent(activity, BrowserActivity.class);
            i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_SMB);
            i.putExtra(BrowserActivity.EXTRA_URI, item.uri);
            i.putExtra(BrowserActivity.EXTRA_TITLE, item.name);
            i.putExtra(BrowserActivity.EXTRA_SMB_USER, activity.smbUser);
            i.putExtra(BrowserActivity.EXTRA_SMB_PASS, activity.smbPass);
            activity.startActivity(i);
            return;
        }
        if (activity.mode == BrowserActivity.MODE_LOCAL && !activity.showingShares) {
            // Tapped a server -> show its shares in this list.
            // v3: if no credentials are saved for this server, ASK for
            // them first. v2 silently tried guest here, the router
            // rejected it, and the share list came back empty with no
            // explanation — that is the "user/pass doesn't work" path
            // when opening Local Network from Home.
            activity.sharesHost = SmbClient.hostOf(item.uri);
            String[] saved = new Prefs(activity).credsFor(activity.sharesHost);
            boolean haveSaved = saved != null;
            if (haveSaved) { activity.smbUser = saved[0]; activity.smbPass = saved[1]; }
            if (!haveSaved) {
                // v8 guest-first (like VLC): no saved login does NOT mean
                // "ask immediately". Try GUEST in the background first —
                // if the server allows it, its shares appear with no
                // sign-in dialog at all. Only a guest auth failure brings
                // up the dialog (in loadShares()).
                activity.credPromptShown = false;
                activity.guestFirstAttempt = true;
                activity.smbUser = "";
                activity.smbPass = "";
                activity.showingShares = true;
                ((TextView) activity.findViewById(R.id.tvTitle)).setText(
                        activity.getString(R.string.browser_shares_on, activity.sharesHost));
                activity.loadShares(activity.sharesHost);
                return;
            }
            activity.credPromptShown = false;
            activity.showingShares = true;
            ((TextView) activity.findViewById(R.id.tvTitle)).setText(
                        activity.getString(R.string.browser_shares_on, activity.sharesHost));
            activity.loadShares(activity.sharesHost);
            return;
        }
        if (item.isDirectory) {
            Intent i = new Intent(activity, BrowserActivity.class);
            i.putExtra(BrowserActivity.EXTRA_MODE, activity.mode);
            i.putExtra(BrowserActivity.EXTRA_URI, item.uri);
            i.putExtra(BrowserActivity.EXTRA_TITLE, item.name);
            i.putExtra(BrowserActivity.EXTRA_SMB_USER, activity.smbUser);
            i.putExtra(BrowserActivity.EXTRA_SMB_PASS, activity.smbPass);
            if (autoplayOnce) i.putExtra(BrowserActivity.EXTRA_AUTOPLAY, true);
            activity.startActivity(i);
            return;
        }
        if (item.isApk()) {
            // v1.2: an .apk row is NEVER played — it opens the
            // install flow (confirm dialog -> download -> system
            // installer).
            // v2.0: APKs now also appear in LOCAL folders (internal
            // storage and USB volumes) — for those there is no server
            // and no login at all, so the SMB credential dance below
            // is skipped entirely and ApkInstaller copies the local
            // file straight to Downloads instead of JCIFS.
            if (item.isSmb) {
                // v1.4: the login that makes BROWSING work is not always
                // in smbUser/smbPass — libVLC keeps a successful login in
                // its own keystore (VlcSmb postLogin store=true), so a
                // folder opened through it browses fine while these fields
                // are still empty, and the JCIFS download then fails as
                // guest ("Size: Unknown", then "Could not download").
                // Resolve the saved login for this host first; if there
                // is none on file at all, ASK to sign in BEFORE any
                // download is attempted — never fail with a generic toast.
                if (activity.smbUser == null || activity.smbUser.isEmpty()) {
                    String[] saved = new Prefs(activity).credsFor(SmbClient.hostOf(item.uri));
                    if (saved != null) {
                        activity.smbUser = saved[0];
                        activity.smbPass = saved[1];
                        activity.syncAdapterCreds();
                    }
                }
                if (activity.smbUser == null || activity.smbUser.isEmpty()) {
                    activity.pendingApkItem = item;
                    activity.askCredentialsForServer(SmbClient.hostOf(item.uri));
                    return;
                }
            }
            ApkInstaller.promptInstall(activity, item, activity.smbUser, activity.smbPass, activity.smb);
            return;
        }
        if (item.isAudio()) {
            // v2.2-phone: audio opens the DEDICATED audio player, never
            // the video player (black screen + landscape shift). The
            // queue is this folder's audio files in folder order.
            // Audio never sets returningFromPlayerUri — it never gets
            // the Up-next offer (that is video-only, as before).
            Intent i = new Intent(activity, AudioPlayerActivity.class);
            i.putExtra(AudioPlayerActivity.EXTRA_URI,
                    item.isSmb ? SmbClient.playUri(item.uri, activity.smbUser, activity.smbPass) : item.uri);
            i.putExtra(AudioPlayerActivity.EXTRA_TITLE, item.name);
            i.putStringArrayListExtra(AudioPlayerActivity.EXTRA_QUEUE_URIS, collectAudioUris());
            i.putStringArrayListExtra(AudioPlayerActivity.EXTRA_QUEUE_TITLES, collectAudioTitles());
            i.putExtra(AudioPlayerActivity.EXTRA_FOLDER_URI, activity.currentUri);
            i.putExtra(AudioPlayerActivity.EXTRA_SMB_USER, activity.smbUser);
            i.putExtra(AudioPlayerActivity.EXTRA_SMB_PASS, activity.smbPass);
            i.putExtra(AudioPlayerActivity.EXTRA_SMB_FORCE_V1, "smb1".equals(activity.smb.lastEngine()));
            i.putExtra(AudioPlayerActivity.EXTRA_SMB_DOMAIN, activity.smb.lastDomain());
            // v2.3-phone: the SERVICE plays, the activity only shows
            // it — start the foreground service first (so playback
            // survives screen-off / minimise), then open the screen.
            AudioPlaybackService.startQueue(activity, AudioPlaybackService.newQueueIntent(
                    activity,
                    item.isSmb ? SmbClient.playUri(item.uri, activity.smbUser, activity.smbPass) : item.uri,
                    item.name,
                    collectAudioUris(), collectAudioTitles(), activity.currentUri,
                    activity.smbUser, activity.smbPass, "smb1".equals(activity.smb.lastEngine()), activity.smb.lastDomain()));
            activity.startActivity(i);
            return;
        }
        if (item.isVideo()) {
            // v1.3: remember which video was opened, so the folder
            // can offer the NEXT episode when the player closes and
            // the user comes back here. Videos only — an APK never
            // reaches the player, and audio never gets the offer.
            returningFromPlayerUri = item.uri;
            String playUri = item.isSmb ? SmbClient.playUri(item.uri, activity.smbUser, activity.smbPass) : item.uri;
            Intent i = new Intent(activity, PlayerActivity.class);
            i.putExtra(PlayerActivity.EXTRA_URI, playUri);
            if (fromStartOnce) i.putExtra(PlayerActivity.EXTRA_FROM_START, true);
            // 4.1: the player's sub line and Next episode pill.
            MediaItem nextUp = nextVideoAfter(activity.adapter.getItems(), item);
            if (nextUp != null) i.putExtra(PlayerActivity.EXTRA_NEXT_TITLE, lastPlayedLabel(nextUp));
            i.putExtra(PlayerActivity.EXTRA_SUB_LINE, subLineFor(item));
            playNextRequested = false;
            i.putExtra(PlayerActivity.EXTRA_TITLE, item.name);
            // v7: the player used to do a full SMB folder listing on
            // the UI thread in onCreate to find external subtitles —
            // seconds of network I/O blocking the main thread at the
            // exact moment playback should start (black 0:00 screen).
            // This activity ALREADY listed this folder (adapter items),
            // so pass the matching subtitle files along and the player
            // attaches only those, with no network call of its own.
            i.putStringArrayListExtra(PlayerActivity.EXTRA_SUBTITLES, collectSubtitles(item));
            i.putExtra(PlayerActivity.EXTRA_SMB_USER, activity.smbUser);
            i.putExtra(PlayerActivity.EXTRA_SMB_PASS, activity.smbPass);
            // v8: playback must use the same engine that browsed
            // successfully — SMB1 (libdsm) if that is what listed the
            // folder, SMB2 (libsmb2) otherwise.
            i.putExtra(PlayerActivity.EXTRA_SMB_FORCE_V1, "smb1".equals(activity.smb.lastEngine()));
            // v9: playback must use the SMB domain that browsed
            // successfully (WORKGROUP / server hostname), if any.
            i.putExtra(PlayerActivity.EXTRA_SMB_DOMAIN, activity.smb.lastDomain());
            // v1.3: the folder this video was opened from —
            // the player keys its per-folder subtitle memory by it.
            // v2.5.8-phone: in All Videos mode currentUri is the
            // storage root, NOT the video's folder — the video's own
            // parent folder is the key, or every video would share
            // one folder's subtitle memory.
            String folderUri = activity.currentUri;
            if (activity.mode == BrowserActivity.MODE_ALL_VIDEOS && item.uri != null && !item.isSmb) {
                File parent = new File(item.uri).getParentFile();
                if (parent != null) folderUri = parent.getAbsolutePath();
            }
            i.putExtra(PlayerActivity.EXTRA_FOLDER_URI, folderUri);
            if (activity.mode == BrowserActivity.MODE_ALL_VIDEOS && !item.isSmb && item.uri != null) {
                // v3.4: All Videos has no folder listing to search, so
                // the video's folder is read from disk — on a
                // background thread, never the UI thread (a big folder
                // or slow storage used to stutter the tap).
                final Intent fi = i;
                final MediaItem video = item;
                final ArrayList<String> listed = collectSubtitles(item); // UI thread: reads the adapter
                new Thread(new Runnable() {
                    @Override public void run() {
                        final ArrayList<String> subs = new ArrayList<>(listed);
                        for (String u : siblingSubtitles(video)) {
                            if (!subs.contains(u)) subs.add(u);
                        }
                        activity.runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (activity.isFinishing() || activity.isDestroyed()) return;
                                fi.putStringArrayListExtra(PlayerActivity.EXTRA_SUBTITLES, subs);
                                activity.startActivity(fi);
                            }
                        });
                    }
                }, "nex-subs").start();
                return;
            }
            activity.startActivity(i);
        }
    }

    /** v2.2-phone: this folder's AUDIO files, in folder order — the
     *  audio player's queue. Same shape as collectSubtitles: the list
     *  this activity already has, no network call. URIs are play URIs
     *  (credentials in for SMB), titles are the raw filenames. */
    /** This folder's audio files in natural (track) order — the
     *  queue must not follow the display sort (R4), or Z-A would
     *  play the album backwards. */
    private List<MediaItem> audioInOrder() {
        List<MediaItem> out = new ArrayList<>();
        try {
            for (MediaItem it : activity.adapter.getItems()) {
                if (!it.isDirectory && it.isAudio()) out.add(it);
            }
        } catch (Exception ignored) {}
        java.util.Collections.sort(out, new java.util.Comparator<MediaItem>() {
            @Override public int compare(MediaItem a, MediaItem b) {
                return ItemSource.naturalCompare(a.name, b.name);
            }
        });
        return out;
    }

    private ArrayList<String> collectAudioUris() {
        ArrayList<String> out = new ArrayList<>();
        for (MediaItem it : audioInOrder()) {
            out.add(it.isSmb ? SmbClient.playUri(it.uri, activity.smbUser, activity.smbPass) : it.uri);
        }
        return out;
    }

    private ArrayList<String> collectAudioTitles() {
        ArrayList<String> out = new ArrayList<>();
        for (MediaItem it : audioInOrder()) out.add(it.name);
        return out;
    }

    /** External subtitle files in the current folder whose name starts
     *  with the video's base name (e.g. "Monster E01.srt" for
     *  "Monster E01.mkv"). Uses the folder listing this activity
     *  already has — no network call. Returns URIs the player can
     *  attach as slaves (credentials stripped for SMB; the player
     *  passes them via --smb-user/--smb-pwd). */
    private ArrayList<String> collectSubtitles(MediaItem video) {
        ArrayList<String> out = new ArrayList<>();
        try {
            String base = video.name;
            int dot = base.lastIndexOf('.');
            if (dot > 0) base = base.substring(0, dot);
            for (MediaItem it : activity.adapter.getItems()) {
                if (it.isDirectory || !isSubtitle(it.name)) continue;
                if (!it.name.startsWith(base)) continue;
                out.add(it.isSmb ? SmbClient.playUri(it.uri, activity.smbUser, activity.smbPass) : it.uri);
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** v2.5.8-phone: All Videos mode has no folder listing in the
     *  adapter (the list is flat, from many folders), so subtitles
     *  are found by reading the video's own folder on disk — local
     *  videos only. Disk I/O: call it off the UI thread (v3.4). */
    private static ArrayList<String> siblingSubtitles(MediaItem video) {
        ArrayList<String> out = new ArrayList<>();
        if (video.isSmb || video.uri == null) return out;
        String base = video.name;
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        File parent = new File(video.uri).getParentFile();
        File[] sibs = parent == null ? null : parent.listFiles();
        if (sibs == null) return out;
        for (File s : sibs) {
            if (s.isDirectory() || !isSubtitle(s.getName())) continue;
            if (!s.getName().startsWith(base)) continue;
            out.add(s.getAbsolutePath());
        }
        return out;
    }

    private static boolean isSubtitle(String name) {
        String n = name.toLowerCase(java.util.Locale.US);
        return n.endsWith(".srt") || n.endsWith(".ass") || n.endsWith(".ssa") || n.endsWith(".vtt");
    }

    /** v1.3: the next VIDEO after the given item — same folder only,
     *  never another folder. Used by the Up-next prompt, the
     *  Up-next chip, the player's Next-episode pill and autoplay.
     *  Returns null when there is no next video (last episode, or
     *  one-video folder). Generic: derived from the actual folder
     *  contents at runtime — no folder name, episode number or
     *  count is assumed.
     *  4.1 R4: "next" is computed in natural (episode) name order,
     *  NOT the displayed list order — under Z-A / Largest / Newest
     *  sorting the old code offered the wrong episode. The
     *  same-folder test also matters in All videos, whose flat
     *  list mixes folders. */
    static MediaItem nextVideoAfter(List<MediaItem> items, MediaItem item) {
        if (items == null || item == null || item.uri == null) return null;
        String parent = parentKey(item.uri);
        List<MediaItem> videos = new ArrayList<>();
        for (MediaItem it : items) {
            if (it.isDirectory || !it.isVideo() || it.uri == null) continue;
            if (parentKey(it.uri).equals(parent)) videos.add(it);
        }
        java.util.Collections.sort(videos, new java.util.Comparator<MediaItem>() {
            @Override public int compare(MediaItem a, MediaItem b) {
                return ItemSource.naturalCompare(a.name, b.name);
            }
        });
        for (int i = 0; i < videos.size(); i++) {
            if (item.uri.equals(videos.get(i).uri)) {
                return i + 1 < videos.size() ? videos.get(i + 1) : null;
            }
        }
        return null;
    }

    /** Folder identity of a video URI/path (credentials stripped for
     *  SMB), for the same-folder test above. */
    private static String parentKey(String uri) {
        String u = uri.startsWith("smb://") ? SmbClient.stripCredentials(uri) : uri;
        int slash = u.lastIndexOf('/');
        return slash >= 0 ? u.substring(0, slash + 1) : u;
    }

    /** v1-tv3: show the "Last played" chip when this folder
     *  has a last-played episode, hide it otherwise. v1.3: when the
     *  last-played episode is WATCHED, the chip points at the NEXT
     *  episode instead and says "Up next" — tapping it plays that
     *  next episode. When the last episode was only stopped part-way
     *  (not watched), the chip keeps saying "Last played" and resumes
     *  it. When the watched episode is the last one in the folder
     *  there is no next episode, so the chip stays "Last played" on
     *  it. v2.1-phone: the chip view now exists in the phone layout
     *  too (44dp, 14sp), so this works on phone as well as TV. */
    void updateLastPlayedChip() {
        // v2.4-phone: the picker is not a media folder — never
        // show the Last-played chip there.
        if (activity.pickMode) {
            if (lastPlayedChip != null) lastPlayedChip.setVisibility(View.GONE);
            return;
        }
        if (lastPlayedChip == null) return;
        MediaItem last = activity.history.lastPlayed(activity.adapter.getItems());
        if (last == null) {
            lastPlayedItem = null;
            lastPlayedChip.setVisibility(View.GONE);
            return;
        }
        MediaItem target = last;
        boolean upNext = false;
        if (activity.history.isWatched(last.uri)) {
            MediaItem next = nextVideoAfter(activity.adapter.getItems(), last);
            if (next != null) {
                target = next;
                upNext = true;
            }
        }
        lastPlayedItem = target;
        TextView prefix = activity.findViewById(R.id.lastPlayedLabel);
        if (prefix != null) {
            // 4.1: "Up next · S01E05" (design §4.5).
            prefix.setText(activity.getString(upNext ? R.string.up_next_title
                    : R.string.chip_last_played) + " \u00B7");
        }
        lastPlayedChip.setContentDescription(activity.getString(upNext
                ? R.string.chip_up_next_desc : R.string.chip_last_played_desc));
        TextView label = activity.findViewById(R.id.lastPlayedText);
        if (label != null) label.setText(lastPlayedLabel(target));
        lastPlayedChip.setVisibility(View.VISIBLE);
    }

    /** Chip label: short name + the episode token, so the episode
     *  number is always visible ("Example Show S01E06"). shortName()
     *  alone drops the episode token; humanizedName() keeps the whole
     *  release string. Movies (no episode token) show just the short
     *  name. */
    /** 4.1: "Severance · 1080p" — the folder name, plus the
     *  resolution once the thumbnail has been read. */
    private String subLineFor(MediaItem item) {
        String folder = "";
        String parent = FileOps.parentOf(item);
        String p = parent.endsWith("/") ? parent.substring(0, parent.length() - 1) : parent;
        int slash = p.lastIndexOf('/');
        folder = slash >= 0 ? p.substring(slash + 1) : p;
        try { folder = java.net.URLDecoder.decode(folder.replace("+", "%2B"), "UTF-8"); } catch (Exception ignored) {}
        String res = activity.thumbs != null ? activity.thumbs.resolutionFor(item.uri) : null;
        if (res == null) return folder;
        return folder.isEmpty() ? res : folder + " \u00B7 " + res;
    }

    private static String lastPlayedLabel(MediaItem item) {
        String shortName = MediaItem.shortName(item.name);
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?i)\\bS\\d+E\\d+\\b|\\bE\\d+\\b")
                .matcher(item.humanizedName());
        if (m.find()) {
            String ep = m.group().toUpperCase(java.util.Locale.US);
            if (!shortName.toUpperCase(java.util.Locale.US).contains(ep)) {
                return shortName + " " + ep;
            }
        }
        return shortName;
    }

    /** v1.3: "Up next" offer after the player closes.
     *  Runs on the UI thread, once per return, after the folder list
     *  has reloaded (so the order is the folder's real order). The
     *  next episode is the next VIDEO in this folder's existing order
     *  after the one just played — same folder only, never another
     *  folder, and never an APK / audio / subfolder. No next video
     *  (last episode, or a one-video folder) -> no offer at all.
     *  The flag is cleared here whatever happens, so a second load
     *  (rotation, coming back from a subfolder) never re-shows it.
     *  v2.1-phone: the TV-only gate is gone — the phone shows the
     *  same offer (touch-friendly AlertDialog); the dialog's sizes
     *  are scaled down on phone in showUpNextDialog(). */
    void maybeShowUpNext() {
        String playedUri = returningFromPlayerUri;
        returningFromPlayerUri = null;
        boolean playNow = playNextRequested;
        playNextRequested = false;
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
        if (!activity.history.isWatched(playedUri)) return;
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
    private void showUpNextDialog(final MediaItem next) {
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
    private void wireUpNextButton(final Button b, String focusedName,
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
