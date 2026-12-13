package neel.nex.player;

import android.view.PixelCopy;
import android.view.SurfaceView;


import org.videolan.libvlc.Media;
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
abstract class PlayerTracksChunk extends PlayerLayoutChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract boolean currentTrackMatchesLang(boolean audio, String langCode);
    protected abstract boolean hasExternalSubtitles();
    protected abstract String rememberedAudioPref();
    protected abstract String rememberedSubPref();
    protected void applyPreferredTracks() {
        if (player == null) return;
        prefTracksApplied = true;
        try {
            if (!applyFileAudioPref() && !applyFolderAudioPref()) {
                String audioLang = prefs.prefAudioLang();
                if ("none".equals(audioLang)) {
                    setAudioTrackIfDifferent(-1, "turn audio off");
                } else if (!currentTrackMatchesLang(true, audioLang)) {
                    // 4.1.3: :audio-language preselected a track of
                    // the preferred language already (checked above)
                    // — keep it, no switch, no decoder restart. Only
                    // when the current track is NOT that language
                    // (preselect unavailable/ignored) fall back to
                    // the first matching track, as before.
                    int id = PlayerTrackMatchChunk.findTrack(player.getAudioTracks(), audioLang);
                    if (id >= 0) setAudioTrackIfDifferent(id, "switch to preferred audio track");
                }
            }
            // v1.3: a subtitle track the user picked in THIS
            // folder before wins over the global language default —
            // even over "none": picking a track in a folder is an
            // explicit choice for that folder. v4.0.2: a subtitle
            // track picked for THIS FILE wins over the folder pick.
            // No stored pick (or the picked track missing in this
            // episode) -> the next level down, exactly as before.
            if (!applyFileSubPref() && !applyFolderSubtitlePref()) {
                String subLang = prefs.prefSubLang();
                if ("none".equals(subLang)) {
                    setSpuTrackIfDifferent(-1, "turn subtitles off");
                } else if (!currentTrackMatchesLang(false, subLang)) {
                    int id = PlayerTrackMatchChunk.findTrack(player.getSpuTracks(), subLang);
                    if (id >= 0) setSpuTrackIfDifferent(id, "switch to preferred subtitle track");
                }
            }
        } catch (Exception e) { NexLog.survived("apply preferred tracks", e); }
    }

    /** v4.0.2: apply the audio track the user picked for THIS file
     *  before (see TrackPrefs). Returns true when a stored preference
     *  existed AND was applied — including VALUE_OFF (audio stays
     *  off). Returns false when there is no preference for this file
     *  or when the stored track name is missing in this file — the
     *  caller then falls back to the preferred-language default.
     *  Matches by exact track NAME (case-insensitive, trimmed), never
     *  by index: track order/count varies between files, so an index
     *  would pick the wrong audio. */
    protected boolean applyFileAudioPref() {
        if (historyKey == null || historyKey.isEmpty()) return false;
        if (trackPrefs == null) return false;
        String pref = trackPrefs.getAudio(historyKey);
        if (pref == null) return false;
        try {
            if (TrackPrefs.VALUE_OFF.equals(pref)) {
                return setAudioTrackIfDifferent(-1, "turn audio off");
            }
            int id = PlayerTrackMatchChunk.findTrackByName(player.getAudioTracks(), pref);
            if (id < 0) return false;
            return setAudioTrackIfDifferent(id, "switch to remembered audio track");
        } catch (Exception ignored) {
            return false;
        }
    }

    /** v4.0.3: apply the audio track the user picked in
     *  this folder before (see FolderAudioPrefs) — the mirror of
     *  applyFolderSubtitlePref. Returns true when a stored
     *  preference existed AND was applied — including VALUE_OFF
     *  (audio stays off). Returns false when there is no
     *  preference for this folder or when the stored track name
     *  is missing in this episode — the caller then falls back to
     *  the preferred-language default. Matches by exact track
     *  NAME (case-insensitive, trimmed), never by index: track
     *  order/count varies between episodes, so an index would
     *  pick the wrong audio. */
    protected boolean applyFolderAudioPref() {
        if (folderUri == null || folderUri.isEmpty()) return false;
        if (folderAudio == null) return false;
        String pref = folderAudio.get(folderUri);
        if (pref == null) return false;
        try {
            if (FolderAudioPrefs.VALUE_OFF.equals(pref)) {
                return setAudioTrackIfDifferent(-1, "turn audio off");
            }
            int id = PlayerTrackMatchChunk.findTrackByName(player.getAudioTracks(), pref);
            if (id < 0) return false;
            return setAudioTrackIfDifferent(id, "switch to remembered audio track");
        } catch (Exception ignored) {
            return false;
        }
    }

    /** v4.0.2: apply the subtitle track the user picked for THIS
     *  file before (see TrackPrefs). Same contract as
     *  applyFileAudioPref: true when applied (including VALUE_OFF),
     *  false when there is no preference or the stored track name
     *  is missing — the caller then tries the folder preference. */
    protected boolean applyFileSubPref() {
        if (historyKey == null || historyKey.isEmpty()) return false;
        if (trackPrefs == null) return false;
        String pref = trackPrefs.getSub(historyKey);
        if (pref == null) return false;
        try {
            if (TrackPrefs.VALUE_OFF.equals(pref)) {
                return setSpuTrackIfDifferent(-1, "turn subtitles off");
            }
            int id = PlayerTrackMatchChunk.findTrackByName(player.getSpuTracks(), pref);
            if (id < 0) return false;
            return setSpuTrackIfDifferent(id, "switch to remembered subtitle track");
        } catch (Exception ignored) {
            return false;
        }
    }

    /** v1.3: apply the subtitle track the user picked in
     *  this folder before (see FolderSubtitlePrefs). Returns true
     *  when a stored preference existed AND was applied — including
     *  VALUE_OFF (subtitles stay off). Returns false when there is
     *  no preference for this folder or when the stored track name
     *  is missing in this episode — the caller then falls back to
     *  the preferred-language default. v2.1-phone: the TV-only gate
     *  is gone — the phone applies the same memory.
     *  Matches by exact track NAME (case-insensitive, trimmed), never
     *  by index: track order/count varies between episodes, so an
     *  index would pick the wrong subtitle. */
    protected boolean applyFolderSubtitlePref() {
        if (folderUri == null || folderUri.isEmpty()) return false;
        if (folderSubs == null) return false;
        String pref = folderSubs.get(folderUri);
        if (pref == null) return false;
        try {
            if (FolderSubtitlePrefs.VALUE_OFF.equals(pref)) {
                return setSpuTrackIfDifferent(-1, "turn subtitles off");
            }
            int id = PlayerTrackMatchChunk.findTrackByName(player.getSpuTracks(), pref);
            if (id < 0) return false;
            return setSpuTrackIfDifferent(id, "switch to remembered subtitle track");
        } catch (Exception ignored) {
            return false;
        }
    }

    /** 4.1.3: switch the audio track ONLY if it is not already the
     *  current one (id -1 = off, likewise only if not already off).
     *  setAudioTrack on the already-current track restarted the
     *  audio decoder — a brief jitter / missing decode at every
     *  start and resume. Returns true when the target is in force
     *  (already current, or the switch call succeeded), false when
     *  the switch failed, so remembered-pref callers still fall
     *  through to the next level exactly as before. trackSwitching
     *  is armed only for a real switch. */
    protected boolean setAudioTrackIfDifferent(int id, String what) {
        if (player == null) return false;
        try {
            if (player.getAudioTrack() == id) return true;
        } catch (Exception ignored) {}
        trackSwitching = true;
        try {
            player.setAudioTrack(id);
            return true;
        } catch (Exception e) {
            NexLog.survived(what, e);
            return false;
        }
    }

    /** Subtitle twin of setAudioTrackIfDifferent. */
    protected boolean setSpuTrackIfDifferent(int id, String what) {
        if (player == null) return false;
        try {
            if (player.getSpuTrack() == id) return true;
        } catch (Exception ignored) {}
        trackSwitching = true;
        try {
            player.setSpuTrack(id);
            return true;
        } catch (Exception e) {
            NexLog.survived(what, e);
            return false;
        }
    }

    /** 4.1.3: preselect audio/subtitle LANGUAGE via media options
     *  before play (:audio-language / :sub-language, both verified
     *  registered in this libvlc build), following the same
     *  precedence as applyPreferredTracks: per-file pick, then
     *  per-folder pick, then the global preferred language;
     *  __disabled__ / "none" preselects off via the core's "none"
     *  language (no fallback to another language) — deliberately
     *  NOT :no-audio/:no-spu, which would also block re-enabling
     *  the track from the panel later.
     *
     *  Honest limit: remembered picks are stored by track NAME, and
     *  exact track IDs/names only exist once playback starts
     *  (a pre-play parse would add network delay over SMB, and
     *  parsed track names are not the names the panel shows), so a
     *  remembered pick can only be preselected by the language in
     *  its name, when it has one. applyPreferredTracks then runs
     *  once on the first Playing event and switches ONLY if the
     *  exact remembered track is not already current — in the
     *  common case (one track of that language) nothing switches
     *  at all. Returns true when a remembered/global-off audio
     *  pick is in force and playback should start muted until
     *  that exact check has run, so a wrong-track blip is never
     *  audible. Subtitle preselection is skipped when external
     *  subtitle files are attached: their language is unknown to
     *  the core, and a language filter must never suppress the
     *  slave the user expects; the post-start check handles them
     *  exactly as before. */
    protected boolean addTrackPreselectOptions(Media media) {
        boolean muteForExactAudio = false;
        try {
            String audioPref = rememberedAudioPref();
            if (audioPref != null) {
                muteForExactAudio = true;
                if (TrackPrefs.VALUE_OFF.equals(audioPref)) {
                    media.addOption(":audio-language=none");
                } else {
                    String code = PlayerTrackMatchChunk.languageCodeFromTrackName(audioPref);
                    if (code != null) media.addOption(":audio-language=" + code);
                }
            } else {
                String lang = prefs == null ? null : prefs.prefAudioLang();
                if ("none".equals(lang)) {
                    media.addOption(":audio-language=none");
                    muteForExactAudio = true;
                } else if (PlayerTrackMatchChunk.isLangCode(lang)) {
                    // Plain code: if that language is absent the
                    // core falls back to another audio track —
                    // never silence (the old post-start behaviour).
                    media.addOption(":audio-language=" + lang);
                }
            }
            if (!hasExternalSubtitles()) {
                String subPref = rememberedSubPref();
                if (subPref != null) {
                    if (TrackPrefs.VALUE_OFF.equals(subPref)) {
                        media.addOption(":sub-language=none");
                    } else {
                        String code = PlayerTrackMatchChunk.languageCodeFromTrackName(subPref);
                        // ",none": no fallback — a subtitle in the
                        // wrong language must not appear unasked;
                        // the post-start chain can still switch one
                        // on if a lower level wants it.
                        if (code != null) media.addOption(":sub-language=" + code + ",none");
                    }
                } else {
                    String lang = prefs == null ? null : prefs.prefSubLang();
                    if ("none".equals(lang)) {
                        media.addOption(":sub-language=none");
                    } else if (PlayerTrackMatchChunk.isLangCode(lang)) {
                        media.addOption(":sub-language=" + lang + ",none");
                    }
                }
            }
        } catch (Exception e) {
            NexLog.survived("preselect preferred tracks", e);
        }
        return muteForExactAudio;
    }

    /** Remembered audio pick by precedence (per-file, then
     *  per-folder): a track name, VALUE_OFF, or null. */
}
