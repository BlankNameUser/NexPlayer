package neel.nex.player;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.ViewGroup;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;


import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.util.VLCVideoLayout;


/**
 * Video player powered by prebuilt libVLC (VLC 3.6.x).
 * Defaults from spec: Hardware Acceleration = Full, Audio Output =
 * AudioTrack since v7 (was OpenSL ES — see Prefs.audioOut).
 * Subtitles work exactly like VLC: embedded tracks + external .srt/.ass/.vtt
 * next to the video, passed in by BrowserActivity (EXTRA_SUBTITLES).
 *
 * v7 PLAYBACK-QUALITY FIXES (root causes, from the v6 test recording +
 * the libVLC 3.6.5 AAR, verified by decompiling it):
 *  1. REDUNDANT SUBTITLE SURFACE — v6 added its own full-screen
 *     translucent subtitle SurfaceView AND called
 *     getVLCVout().setSubtitlesView() on it. But MediaPlayer.attachViews
 *     takes a DisplayManager as its 2nd argument, not a subtitle view:
 *     VideoHelper (bytecode-verified) creates its OWN video AND subtitle
 *     SurfaceViews inside the VLCVideoLayout and calls
 *     IVLCVout.setVideoView + setSubtitlesView itself. Two full-screen
 *     translucent SurfaceViews forced SurfaceFlinger into GPU composition
 *     instead of the hardware overlay plane for the video -> dropped /
 *     stuck frames and a softer picture than stock VLC on the same file.
 *     FIX: the standalone subtitleView is DELETED (layout + code) and
 *     the setSubtitlesView call is gone; attachViews(..., true, false)
 *     lets VideoHelper own both surfaces inside VLCVideoLayout, exactly
 *     like stock VLC. (Bytecode check, VideoHelper.init: attachViews'
 *     3rd boolean (A) gates the subtitle-surface inflation; its 4th
 *     boolean (B) is NEGATED on the way into init, and init inflates a
 *     video SurfaceView when !B is true and a TextureView when !B is
 *     false — so B=false means SurfaceView (hardware overlay plane),
 *     B=true would mean TextureView (GPU composition). v6 already
 *     passed (true, false), i.e. SurfaceView + VideoHelper subtitle
 *     surface; the v6 bug was ONLY the extra standalone subtitleView
 *     and the setSubtitlesView call on top of it. A first v7 draft
 *     wrongly "fixed" this to (true, true) — TextureView — and was
 *     corrected back to (true, false) before delivery.) No other
 *     surface/view sits over the video.
 *  2. PLAY/PAUSE BACK TO BOTTOM CENTRE — small circle in the middle of
 *     the bottom icon row, like vlc_85. The centre placement was a
 *     workaround for the subtitle overlap; VideoHelper's own subtitle
 *     surface renders subtitles at the bottom of the video frame above
 *     the seek bar, as in VLC, so nothing collides any more.
 *  3. UI-THREAD BLOCK AT PLAYBACK START — v6's attachExternalSubtitles
 *     did a full SMB folder listing synchronously on the UI thread in
 *     onCreate before play() — seconds of network I/O blocking the main
 *     thread at the exact moment playback should start (the black 0:00
 *     screen in the v6 recording). FIX: BrowserActivity already lists
 *     the folder before opening the player, so it passes matching
 *     subtitle file URIs via EXTRA_SUBTITLES and the player attaches
 *     ONLY those as slaves before play. No extras -> no external
 *     subtitles (embedded tracks still work). PlayerActivity NEVER does
 *     a network folder listing any more.
 *  4. CACHING — was --network-caching=1500; router USB-disk SMB reads
 *     are bursty and 1500 ms underruns -> stalls/skips. Now
 *     --network-caching=5000 and --file-caching=3000. VlcSmb browsing
 *     is raised to 3000 ms too.
 *  5. AUDIO OUTPUT — was --aout=opensles (spec default), but stock VLC
 *     Android's default is AudioTrack and OpenSL ES is deprecated on
 *     modern Android; its clock jitter can make libVLC drop video
 *     frames to stay in sync. Prefs.audioOut() now defaults to
 *     "audiotrack" (fresh installs only; a saved choice is untouched),
 *     and Settings shows AudioTrack checked by default. OpenSL ES stays
 *     selectable. Deliberate deviation from spec point 7, recorded here.
 *  6. VIDEO STOPS ON INTERRUPT — onPause() pauses promptly and
 *     NOTHING auto-resumes it (4.1.2 Fix 4): backgroundPaused is set,
 *     the exact position is captured and the frozen frame is retained
 *     (PixelCopy overlay) so returning from Home/lock/recents shows
 *     the paused scene immediately, with a muted same-position
 *     preview redraw underneath. Playback restarts only when the
 *     user presses Play. (This supersedes the old autoPaused
 *     auto-resume.)
 *  7. TRACK-SWITCH WATCHDOG REMOVED — the v6 +150 ms seek nudge caused
 *     a visible frame skip. Only the transient-Paused auto-resume
 *     within the 300 ms switch window remains, and only when the user
 *     did not pause deliberately. No watchdog or seek runs during
 *     normal playback.
 *  8. KEPT: --avcodec-hw=any (Full acceleration), setVideoScale() only
 *     for aspect (never updateVideoSurfaces), 3 s auto-hide, tap to
 *     toggle, immersive fullscreen, no toasts.
 *  9. 4.1.3 START/RESUME JITTER — playback used to start the default
 *     track at 0:00, then switch tracks (unconditionally, even to
 *     the already-current track: decoder restart) and seek to the
 *     resume point on the first Playing event. Now :start-time and
 *     :audio-language/:sub-language media options preselect the
 *     resume point and preferred tracks before play; the post-start
 *     check switches only a track that is not already current
 *     (exact remembered name still wins), and a remembered audio
 *     pick starts muted until that check unmutes it, so no
 *     wrong-track blip is audible. See addTrackPreselectOptions
 *     for why exact-name preselection is not possible pre-play.
 *
 * v7 PLAYER UI — stock VLC faithfully (vlc_85.jpg), NexPlayer blue seek
 * bar instead of VLC orange: filename centred at top (2 lines); bottom
 * row [CC] [audio] [aspect + live Fit/Fill/16:9 label] ... centre small
 * play/pause circle ... [fullscreen-exit] [...] menu. "..." menu is a
 * dark scrollable popup with ONLY working entries (no dead Equalizer /
 * Play as audio / Pop-Up / Bookmarks / A-B repeat / chapter entries —
 * not feasible with the libVLC Java API, so they are omitted, not
 * faked). Audio & Subtitles is ONE panel with TWO COLUMNS, like VLC.
 * Double-tap seek shows "-10s (16:14)" / "+10s (16:34)" — target time
 * included. Video never moves, controls overlay with gradient scrims,
 * auto-hide after 3 s, tap to toggle, immersive fullscreen, no toasts.
 */
/** Chunk of PlayerActivity — split for size only; behavior identical to the
 *  original single file. See PlayerActivity for the assembled class. */
abstract class PlayerPanelChunk extends PlayerDialogsChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void hideSystemUi();
    protected abstract void pokeControls();
    /** 5.1: module rows (NexModuleTrackActions) under the subtitle
     *  tracks; a tap closes the panel first. */
    protected abstract void addModuleSubtitleRows(LinearLayout col, Runnable closePanel);
    protected void showAudioSubtitlesPanel() {
        if (player == null) return;
        try {
            final MediaPlayer.TrackDescription[] audioTracks = player.getAudioTracks();
            final MediaPlayer.TrackDescription[] spuTracks = player.getSpuTracks();
            final int currentAudio = player.getAudioTrack();
            final int currentSpu = player.getSpuTrack();

            // 4.1: the design's right-hand panel (§4.16) instead of a
            // two-column AlertDialog. Same behaviour: a tap applies the
            // track at once, remembers it (file + folder), and closes.
            final android.app.Dialog dialog = new android.app.Dialog(this, R.style.NexPlayerPanel);
            View root = getLayoutInflater().inflate(R.layout.dialog_tracks, null);
            dialog.setContentView(root);
            if (dialog.getWindow() != null) {
                dialog.getWindow().setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT);
            }
            root.findViewById(R.id.tracksScrim).setOnClickListener(v -> dialog.dismiss());
            // Narrow screens: the panel never gets wider than 90% of the window.
            View panel = root.findViewById(R.id.tracksPanel);
            int maxW = (int) (getResources().getDisplayMetrics().widthPixels * 0.9f);
            if (panel.getLayoutParams().width > maxW) panel.getLayoutParams().width = maxW;

            LinearLayout audioCol = root.findViewById(R.id.tracksAudio);
            LinearLayout subCol = root.findViewById(R.id.tracksSubs);
            boolean anyAudio = false;
            if (audioTracks != null) {
                for (MediaPlayer.TrackDescription t : audioTracks) {
                    if (t == null || t.id == -1) continue;
                    final int id = t.id;
                    addTrackRow(audioCol, trackLabel(t), id == currentAudio, () -> {
                        pickAudio(id);
                        dialog.dismiss();
                    });
                    anyAudio = true;
                }
            }
            if (!anyAudio) addTrackNote(audioCol, getString(R.string.player_no_audio_tracks));
            addTrackRow(audioCol, getString(R.string.player_disable_track), currentAudio == -1, () -> {
                pickAudio(-1);
                dialog.dismiss();
            });
            boolean anySub = false;
            if (spuTracks != null) {
                for (MediaPlayer.TrackDescription t : spuTracks) {
                    if (t == null || t.id == -1) continue;
                    final int id = t.id;
                    addTrackRow(subCol, trackLabel(t), id == currentSpu, () -> {
                        pickSub(id);
                        dialog.dismiss();
                    });
                    anySub = true;
                }
            }
            if (!anySub) addTrackNote(subCol, getString(R.string.player_no_subtitles));
            addTrackRow(subCol, getString(R.string.player_off), currentSpu == -1, () -> {
                pickSub(-1);
                dialog.dismiss();
            });
            addModuleSubtitleRows(subCol, dialog::dismiss);
            dialog.setOnShowListener(d -> hideSystemUi());
            dialog.show();
        } catch (Exception e) {
            showErrorDialog(getString(R.string.player_error_list_tracks));
        }
    }

    protected static String trackLabel(MediaPlayer.TrackDescription t) {
        return (t.name == null || t.name.isEmpty()) ? "Track " + t.id : t.name;
    }

    protected void addTrackRow(LinearLayout col, String name, boolean selected, final Runnable onPick) {
        View row = getLayoutInflater().inflate(R.layout.item_track_row, col, false);
        TextView n = row.findViewById(R.id.trackName);
        n.setText(name);
        TextView check = row.findViewById(R.id.trackCheck);
        check.setText(selected ? "\u2713" : "");
        row.setActivated(selected);
        boolean dimm = prefs != null && Themes.DIMM.equals(prefs.theme());
        if (dimm) {
            row.setBackgroundResource(R.drawable.player_track_row_dimm);
            check.setTextColor(androidx.core.content.ContextCompat.getColor(
                    this, R.color.player_track_on_fg_dimm));
        }
        if (selected) n.setTextColor(androidx.core.content.ContextCompat.getColor(this,
                dimm ? R.color.player_track_on_fg_dimm : R.color.player_track_on_fg));
        row.setContentDescription(selected ? getString(R.string.player_track_selected_desc, name) : name);
        row.setOnClickListener(v -> onPick.run());
        col.addView(row);
    }

    protected void addTrackNote(LinearLayout col, String text) {
        TextView none = new TextView(this);
        none.setText(text);
        none.setTextSize(13);
        none.setTextColor(0xFFAAAAAA);
        int p = Math.round(10 * getResources().getDisplayMetrics().density);
        none.setPadding(p, p / 2, p, p);
        col.addView(none);
    }

    protected void pickAudio(int id) {
        if (player == null) return;
        // Capture the picked track's name BEFORE switching, so the
        // memory below never depends on the post-switch track list.
        String name = id == -1 ? null : trackName(player.getAudioTracks(), id);
        // Re-picking the already-current track (or Disable while
        // already off) must not restart the decoder; the pick is
        // still remembered below either way.
        setAudioTrackIfDifferent(id, "switch audio track");
        // v4.0.2: remember for the file; v4.0.3: and for the folder
        // (the folder write is what carries the pick to the next
        // episodes — mirror of pickSub).
        saveFileAudioPick(id, name);
        saveFolderAudioPick(id, name);
        pokeControls();
    }

    protected void pickSub(int id) {
        if (player == null) return;
        String name = id == -1 ? null : trackName(player.getSpuTracks(), id);
        setSpuTrackIfDifferent(id, "switch subtitle track");
        // v1.3: remember for the folder; v4.0.2: and for the file.
        saveFolderSubtitlePick(id, name);
        saveFileSubPick(id, name);
        pokeControls();
    }

    /** v4.0.2: remember the audio track the user just picked, by
     *  NAME, for this file — reopening the file will auto-select the
     *  same-named track. "Disable track" is remembered as VALUE_OFF.
     *  A track with no real name is NOT stored: the "Track N"
     *  fallback is really an index, and track indices differ between
     *  files, so storing it would mis-select later. */
    protected void saveFileAudioPick(int trackId, String pickedName) {
        if (historyKey == null || historyKey.isEmpty()) return;
        if (trackPrefs == null || player == null) return;
        try {
            if (trackId == -1) {
                trackPrefs.setAudio(historyKey, TrackPrefs.VALUE_OFF);
                return;
            }
            if (isNamelessTrackName(pickedName)) return;
            String name = pickedName.trim();
            trackPrefs.setAudio(historyKey, name);
        } catch (Exception e) { NexLog.survived("remember file audio choice", e); }
    }

    /** v4.0.3: remember the audio track the user just picked, by
     *  NAME, for this folder — the next episodes in this folder
     *  will auto-select the same-named track. "Disable track" is
     *  remembered as VALUE_OFF. A track with no real name is NOT
     *  stored: the "Track N" fallback is really an index, and
     *  track indices differ between episodes, so storing it would
     *  mis-select later. The mirror of saveFolderSubtitlePick. */
    protected void saveFolderAudioPick(int trackId, String pickedName) {
        if (folderUri == null || folderUri.isEmpty()) return;
        if (prefs != null && prefs.hiddenFoldersPrivate()
                && HiddenPaths.isHidden(historyKey)) return; // 4.5.2: record nothing
        if (folderAudio == null || player == null) return;
        try {
            if (trackId == -1) {
                folderAudio.set(folderUri, FolderAudioPrefs.VALUE_OFF);
                return;
            }
            if (isNamelessTrackName(pickedName)) return;
            String name = pickedName.trim();
            folderAudio.set(folderUri, name);
        } catch (Exception e) { NexLog.survived("remember folder audio choice", e); }
    }

    /** v4.0.2: remember the subtitle track the user just picked, by
     *  NAME, for this file — same rules as saveFileAudioPick. The
     *  per-folder memory (saveFolderSubtitlePick) is still written
     *  too, so a later episode in the same folder still inherits
     *  the pick when it has no per-file pick of its own. */
    protected void saveFileSubPick(int trackId, String pickedName) {
        if (historyKey == null || historyKey.isEmpty()) return;
        if (trackPrefs == null || player == null) return;
        try {
            if (trackId == -1) {
                trackPrefs.setSub(historyKey, TrackPrefs.VALUE_OFF);
                return;
            }
            if (isNamelessTrackName(pickedName)) return;
            String name = pickedName.trim();
            trackPrefs.setSub(historyKey, name);
        } catch (Exception e) { NexLog.survived("remember file subtitle choice", e); }
    }

    /** v1.3: remember the subtitle track the user just
     *  picked, by NAME, for this folder — the next episodes in this
     *  folder will auto-select the same-named track. "Disable track"
     *  is remembered as VALUE_OFF. A track with no real name is NOT
     *  stored: the "Track N" fallback is really an index, and track
     *  indices differ between episodes, so storing it would
     *  mis-select later. v2.1-phone: the TV-only gate is gone — the
     *  phone remembers the same way. */
    protected void saveFolderSubtitlePick(int trackId, String pickedName) {
        if (folderUri == null || folderUri.isEmpty()) return;
        if (prefs != null && prefs.hiddenFoldersPrivate()
                && HiddenPaths.isHidden(historyKey)) return; // 4.5.2: record nothing
        if (folderSubs == null || player == null) return;
        try {
            if (trackId == -1) {
                folderSubs.set(folderUri, FolderSubtitlePrefs.VALUE_OFF);
                return;
            }
            if (isNamelessTrackName(pickedName)) return;
            String name = pickedName.trim();
            folderSubs.set(folderUri, name);
        } catch (Exception e) { NexLog.survived("remember folder subtitle choice", e); }
    }

    protected void showErrorDialog(String message) {
        if (isFinishing() || isDestroyed()) return;
        if (backgrounded) {
            // No dialog in the background; onResume shows it over
            // the paused return frame.
            pendingErrorMessage = message;
            backgroundPaused = true;
            setPlayIcon(false);
            return;
        }
        clearReturnFrame();
        try {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.app_name)
                    .setMessage(message)
                    .setPositiveButton(R.string.player_ok, new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int which) { finish(); }
                    })
                    .setOnCancelListener(new DialogInterface.OnCancelListener() {
                        @Override public void onCancel(DialogInterface d) { finish(); }
                    })
                    .show();
        } catch (Exception ignored) {
            finish();
        }
    }

    /** Hide status + navigation bars, immersive sticky. Called always —
     *  the player never shows system UI, so the top bar is never clipped. */
}
