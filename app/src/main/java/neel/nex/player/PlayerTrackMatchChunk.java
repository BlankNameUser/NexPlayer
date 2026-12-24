package neel.nex.player;

import android.view.PixelCopy;
import android.view.SurfaceView;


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
abstract class PlayerTrackMatchChunk extends PlayerTracksChunk {
    protected abstract String trackName(MediaPlayer.TrackDescription[] tracks, int current);
    protected String rememberedAudioPref() {
        try {
            if (trackPrefs != null && historyKey != null && !historyKey.isEmpty()) {
                String pref = trackPrefs.getAudio(historyKey);
                if (pref != null) return pref;
            }
            if (folderAudio != null && folderUri != null && !folderUri.isEmpty()) {
                return folderAudio.get(folderUri);
            }
        } catch (Exception ignored) {}
        return null;
    }

    /** Remembered subtitle pick by precedence (per-file, then
     *  per-folder): a track name, VALUE_OFF, or null. */
    protected String rememberedSubPref() {
        try {
            if (trackPrefs != null && historyKey != null && !historyKey.isEmpty()) {
                String pref = trackPrefs.getSub(historyKey);
                if (pref != null) return pref;
            }
            if (folderSubs != null && folderUri != null && !folderUri.isEmpty()) {
                return folderSubs.get(folderUri);
            }
        } catch (Exception ignored) {}
        return null;
    }

    protected boolean hasExternalSubtitles() {
        if (subtitleUris == null) return false;
        for (String sub : subtitleUris) {
            if (sub != null && !sub.isEmpty()) return true;
        }
        return false;
    }

    protected static boolean isLangCode(String lang) {
        return lang != null && lang.matches("[a-z]{2,3}");
    }

    /** Language code named in a remembered track name
     *  ("Track 2 - [Korean]" -> "kor", "[English]" -> "eng"), or
     *  null when the name carries no recognisable language
     *  (e.g. "Director's Commentary") — then no preselection is
     *  possible and the post-start exact-name switch does it.
     *  Earliest mention in the name wins. */
    protected static String languageCodeFromTrackName(String name) {
        if (name == null) return null;
        String lower = name.toLowerCase(java.util.Locale.US);
        String[][] langs = {
                {"english", "eng"}, {"japanese", "jpn"}, {"korean", "kor"},
                {"hindi", "hin"}, {"bengali", "ben"}, {"bangla", "ben"},
                {"spanish", "spa"}, {"french", "fra"}, {"german", "deu"},
                {"italian", "ita"}, {"portuguese", "por"}, {"russian", "rus"},
                {"chinese", "zho"}, {"mandarin", "zho"}, {"cantonese", "yue"},
                {"arabic", "ara"}, {"tamil", "tam"}, {"telugu", "tel"},
                {"malayalam", "mal"}, {"kannada", "kan"}, {"marathi", "mar"},
                {"urdu", "urd"}, {"punjabi", "pan"}, {"gujarati", "guj"},
                {"thai", "tha"}, {"indonesian", "ind"}, {"turkish", "tur"},
                {"dutch", "nld"}, {"polish", "pol"}, {"vietnamese", "vie"},
                {"ukrainian", "ukr"}, {"persian", "fas"}, {"farsi", "fas"},
                {"hebrew", "heb"}, {"greek", "ell"}, {"czech", "ces"},
                {"hungarian", "hun"}, {"romanian", "ron"}, {"swedish", "swe"},
                {"norwegian", "nor"}, {"danish", "dan"}, {"finnish", "fin"},
                {"malay", "msa"},
        };
        String best = null;
        int bestIdx = Integer.MAX_VALUE;
        for (String[] lang : langs) {
            int idx = lower.indexOf(lang[0]);
            // Bracketed/parenthesised code: "[kor]", "(eng)".
            int codeIdx = Math.min(
                    indexOrMax(lower, "[" + lang[1] + "]"),
                    indexOrMax(lower, "(" + lang[1] + ")"));
            idx = Math.min(idx < 0 ? Integer.MAX_VALUE : idx, codeIdx);
            if (idx < bestIdx) {
                bestIdx = idx;
                best = lang[1];
            }
        }
        if (best != null) return best;
        // Bracketed two-letter code: "[en]", "(ja)".
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("[\\[(](en|ja|ko|hi|bn|es|fr|de|it|pt|ru|zh|ar|ta|te)[\\])]")
                .matcher(lower);
        return m.find() ? m.group(1) : null;
    }

    protected static int indexOrMax(String s, String needle) {
        int idx = s.indexOf(needle);
        return idx < 0 ? Integer.MAX_VALUE : idx;
    }

    /** 4.1.3: restore the volume muted for the exact-track check.
     *  Idempotent; called from the first Playing event after
     *  applyPreferredTracks, so volume is back before the first
     *  audible frames of the settled track. */
    protected void restoreStartupVolume() {
        if (!startupMuted) return;
        startupMuted = false;
        if (player == null) return;
        // 5.3.1 (TV 5.0.4 fix ported): re-assert 100 on Playing
        // (in-app volume is always 100, no user volume control)
        // unless audio is deliberately off — a remembered
        // VALUE_OFF or the global preferred language "none" with
        // no remembered pick. startupVolume is never 0 now
        // (capture guard); this is belt-and-braces.
        String pref = rememberedAudioPref();
        boolean audioOff = TrackPrefs.VALUE_OFF.equals(pref)
                || FolderAudioPrefs.VALUE_OFF.equals(pref)
                || (pref == null && prefs != null
                        && "none".equals(prefs.prefAudioLang()));
        int target = audioOff ? startupVolume : 100;
        try { player.setVolume(target); } catch (Exception ignored) {}
    }

    /** True when the currently selected track already is the
     *  preferred language (preselection worked) — then the global
     *  default must not switch to a different same-language track. */
    protected boolean currentTrackMatchesLang(boolean audio, String langCode) {
        if (player == null) return false;
        try {
            int current = audio ? player.getAudioTrack() : player.getSpuTrack();
            if (current < 0) return false;
            String name = trackName(
                    audio ? player.getAudioTracks() : player.getSpuTracks(), current);
            return name != null && nameMatchesLang(name, langCode);
        } catch (Exception ignored) {
            return false;
        }
    }

    protected static boolean nameMatchesLang(String name, String langCode) {
        String n = name.toLowerCase(java.util.Locale.US);
        for (String needle : langNeedles(langCode)) {
            if (n.contains(needle)) return true;
        }
        return false;
    }

    /** First track whose name equals the given name (case-insensitive,
     *  trimmed), or -1. Tracks with no name never match. Second pass
     *  ignores a leading "Track N - " prefix on both sides: libVLC
     *  names audio tracks that way ("Track 2 - [Korean]") and the
     *  number can differ between episodes while the language part
     *  is the same — the carry-forward must still land. */
    protected static int findTrackByName(MediaPlayer.TrackDescription[] tracks, String name) {
        if (tracks == null || name == null) return -1;
        String want = name.trim().toLowerCase(java.util.Locale.US);
        if (want.isEmpty()) return -1;
        for (MediaPlayer.TrackDescription t : tracks) {
            if (t == null || t.name == null) continue;
            if (t.name.trim().toLowerCase(java.util.Locale.US).equals(want)) return t.id;
        }
        String wantCore = trackNameCore(want);
        if (wantCore.isEmpty() || wantCore.equals(want)) return -1;
        for (MediaPlayer.TrackDescription t : tracks) {
            if (t == null || t.name == null) continue;
            if (trackNameCore(t.name.trim().toLowerCase(java.util.Locale.US)).equals(wantCore)) {
                return t.id;
            }
        }
        return -1;
    }

    /** "track 2 - [korean]" -> "[korean]"; anything else unchanged. */
    protected static String trackNameCore(String lowerName) {
        return lowerName.replaceFirst("^track\\s+\\d+\\s*[-:\\u2013]\\s*", "");
    }

    /** True only for a NAMELESS track label: exactly "Track N"
     *  (the fallback this class invents for a track with no name).
     *  A real libVLC name like "Track 2 - [Korean]" is NOT
     *  nameless and must be remembered — the old startsWith("Track ")
     *  test threw those picks away, so a picked audio track never
     *  carried to the next episode (subtitles, whose names do not
     *  start that way, carried fine). */
    protected static boolean isNamelessTrackName(String name) {
        return name == null || name.trim().isEmpty()
                || name.trim().matches("(?i)track\\s+\\d+");
    }

    /** First track whose name contains the language name or code, or -1. */
    protected static int findTrack(MediaPlayer.TrackDescription[] tracks, String langCode) {
        if (tracks == null) return -1;
        for (MediaPlayer.TrackDescription t : tracks) {
            if (t == null || t.name == null) continue;
            if (nameMatchesLang(t.name, langCode)) return t.id;
        }
        return -1;
    }

    /** Language name + ISO code needles for a stored preference code. */
    protected static String[] langNeedles(String code) {
        if ("ja".equals(code)) return new String[]{"japanese", "jpn"};
        if ("de".equals(code)) return new String[]{"german", "deu", "ger"};
        if ("fr".equals(code)) return new String[]{"french", "fra", "fre"};
        if ("es".equals(code)) return new String[]{"spanish", "spa"};
        return new String[]{"english", "eng"}; // "en" default
    }
}
