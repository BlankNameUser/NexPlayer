package neel.nex.player;

import android.content.Intent;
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
/** Chunk of PlaybackLauncher — split for size only; behavior identical to the
 *  original single file. See PlaybackLauncher for the assembled class. */
abstract class PlaybackClickChunk extends PlaybackChipChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract String subLineFor(MediaItem item);
    protected PlaybackClickChunk(BrowserActivity activity) { super(activity); }
    protected void onItemClick(MediaItem item) {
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
        if (item.sourceModuleId != null && item.isDirectory) {
            // 5.3: a module's Network row or folder (DLNA): its own
            // read-only browser level, like an SMB folder.
            Intent i = new Intent(activity, BrowserActivity.class);
            i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_MODULE);
            i.putExtra(BrowserActivity.EXTRA_URI, item.uri);
            i.putExtra(BrowserActivity.EXTRA_TITLE, item.name);
            i.putExtra(BrowserActivity.EXTRA_SOURCE_MODULE, item.sourceModuleId);
            // The line under the title is where you came from: empty at
            // the server's top level, then "Server", "Server › Videos"…
            String crumb = null;
            if (activity.mode == BrowserActivity.MODE_MODULE) {
                CharSequence here = ((TextView) activity.findViewById(R.id.tvTitle)).getText();
                crumb = BrowserActivity.childCrumb(activity.moduleCrumb, here == null ? "" : here.toString());
            }
            i.putExtra(BrowserActivity.EXTRA_MODULE_CRUMB, crumb);
            if (autoplayOnce) i.putExtra(BrowserActivity.EXTRA_AUTOPLAY, true);
            activity.startActivity(i);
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
            endedPrivateUri = null;
            String playUri = item.isSmb ? SmbClient.playUri(item.uri, activity.smbUser, activity.smbPass) : item.uri;
            Intent i = new Intent(activity, PlayerActivity.class);
            i.putExtra(PlayerActivity.EXTRA_URI, playUri);
            if (fromStartOnce) i.putExtra(PlayerActivity.EXTRA_FROM_START, true);
            // 4.1: the player's sub line and Next episode pill.
            MediaItem nextUp = PlaybackNextChunk.nextVideoAfter(activity.adapter.getItems(), item);
            if (nextUp != null) i.putExtra(PlayerActivity.EXTRA_NEXT_TITLE, PlaybackNextChunk.lastPlayedLabel(nextUp));
            i.putExtra(PlayerActivity.EXTRA_SUB_LINE, subLineFor(item));
            playNextRequested = false;
            i.putExtra(PlayerActivity.EXTRA_TITLE, item.name);
            i.putExtra(PlayerActivity.EXTRA_FILE_SIZE, item.size);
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
    protected List<MediaItem> audioInOrder() {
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

    protected ArrayList<String> collectAudioUris() {
        ArrayList<String> out = new ArrayList<>();
        for (MediaItem it : audioInOrder()) {
            out.add(it.isSmb ? SmbClient.playUri(it.uri, activity.smbUser, activity.smbPass) : it.uri);
        }
        return out;
    }

    protected ArrayList<String> collectAudioTitles() {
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
    protected ArrayList<String> collectSubtitles(MediaItem video) {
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
    protected static ArrayList<String> siblingSubtitles(MediaItem video) {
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

    protected static boolean isSubtitle(String name) {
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
}
