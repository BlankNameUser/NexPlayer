package neel.nex.player;

import android.os.Build;
import android.view.PixelCopy;
import android.view.SurfaceView;


import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.util.VLCVideoLayout;

import java.io.File;
import java.util.ArrayList;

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
abstract class PlayerEngineChunk extends PlayerStateChunk {
    protected static int deblockingValue() {
        try {
            String cpuinfo = "";
            try {
                java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.FileReader("/proc/cpuinfo"));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line).append('\n');
                br.close();
                cpuinfo = sb.toString().toLowerCase(java.util.Locale.US);
            } catch (Exception ignored) {}
            if (cpuinfo.contains("armv6") || cpuinfo.contains("mips")) return 4;
            int cores = Runtime.getRuntime().availableProcessors();
            double maxMhz = 0;
            try {
                java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.FileReader(
                        "/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq"));
                String v = br.readLine();
                br.close();
                if (v != null) maxMhz = Double.parseDouble(v.trim()) / 1000.0;
            } catch (Exception ignored) {}
            if (maxMhz <= 0) {
                // Fall back to the largest "cpu MHz" line in /proc/cpuinfo.
                for (String line : cpuinfo.split("\n")) {
                    if (line.contains("cpu mhz")) {
                        try {
                            double mhz = Double.parseDouble(
                                    line.substring(line.indexOf(':') + 1).trim());
                            if (mhz > maxMhz) maxMhz = mhz;
                        } catch (Exception ignored) {}
                    }
                }
            }
            double bogo = 0;
            for (String line : cpuinfo.split("\n")) {
                if (line.contains("bogomips")) {
                    try {
                        double b = Double.parseDouble(
                                line.substring(line.indexOf(':') + 1).trim());
                        if (b > bogo) bogo = b;
                    } catch (Exception ignored) {}
                }
            }
            if (cores > 2 && (maxMhz >= 1200 || bogo >= 1200)) return 1;
            return 3;
        } catch (Exception ignored) {
            return 3;
        }
    }

    /** Build the LibVLC options for one playback attempt. forceV1 picks
     *  the SMB engine: true = libdsm (SMB1, --smb-force-v1 — stock VLC's
     *  "Prefer SMB 1"), false = libsmb2 (SMB2/3). */
    protected ArrayList<String> buildOptions(boolean forceV1) {
        ArrayList<String> options = new ArrayList<>();
        String hw = prefs.hwAccel();
        if ("full".equals(hw) || "decoding".equals(hw)) {
            options.add("--avcodec-hw=any");
        } else if ("disabled".equals(hw)) {
            options.add("--avcodec-hw=none");
        }
        // v7: AudioTrack is the default now (Prefs.audioOut); OpenSL ES
        // is still selectable in Settings for anyone who wants it.
        if ("opensles".equals(prefs.audioOut())) {
            options.add("--aout=opensles");
        } else {
            options.add("--aout=audiotrack");
        }
        // v1.0 FINAL — VLC's avcodec/audio options (VLCOptions.kt
        // libOptions in the cloned vlc-android source). All verified
        // REGISTERED in the libvlc 3.6.5 AAR before adding (v8 lesson):
        // each name occurs in libvlc.so (arm64-v8a, from the built APK):
        // avcodec-skiploopfilter x1, avcodec-skip-frame x1,
        // avcodec-skip-idct x1, audio-time-stretch x1, audio-resampler
        // x2, soxr present. VLC passes the skiploopfilter / skip-frame
        // / skip-idct values as SEPARATE argv elements after the option
        // name — same form here. Frame skip stays OFF (0/0, VLC's
        // default when its frame-skip pref is off): skipping frames
        // would trade picture for CPU on a 4K TV that does not need it.
        options.add("--avcodec-skiploopfilter");
        options.add(String.valueOf(deblockingValue()));
        options.add("--avcodec-skip-frame");
        options.add("0");
        options.add("--avcodec-skip-idct");
        options.add("0");
        options.add("--audio-time-stretch");
        options.add("--audio-resampler");
        options.add("soxr");
        // v8: playback caching is max(5000, pref) — the 5000 ms floor
        // from v7 stays (router USB-disk SMB reads are bursty), and a
        // larger Settings value is honoured.
        options.add("--network-caching=" + Math.max(5000, prefs.networkCachingMs()));
        options.add("--file-caching=3000");
        options.add("--no-video-title-show");
        // SMB credentials go to libVLC ONLY as options, raw and never
        // URL-encoded (v5 auth fix). The media URI below is stripped
        // of any userinfo, so a password with special characters can
        // no longer be mangled by URL parsing on its way to libsmb2/libdsm.
        if (!smbUser.isEmpty()) {
            options.add("--smb-user=" + smbUser);
            options.add("--smb-pwd=" + smbPass);
        }
        // v8 SMB1: --smb-force-v1 switches libVLC's SMB access to the
        // libdsm (SMB1) module. Playback must use the same engine that
        // browsed the folder successfully (forceSmb1, from the browser's
        // lastEngine or Prefer SMB 1).
        if (forceV1) options.add("--smb-force-v1");
        // v9 subtitle style — VLC's EXACT forms (VLCOptions.kt in the
        // cloned vlc-android source + subtitles_size_values in
        // arrays.xml: 40/32/25/19/16/13/10, default 16 = normal;
        // smaller number = BIGGER text). v8 passed 1/2/3 — far outside
        // VLC's own UI values — and "--freetype-bold=0", a form VLC
        // never passes (it passes the bare --freetype-bold flag only
        // when bold is on). One of those two was the prime suspect for
        // v8's "can't create LibVLC instance" (libvlc_new returns NULL
        // on a malformed/out-of-range option). Now exactly VLC's forms:
        // Small=19, Medium=16, Large=13; bold as a bare flag, or omitted.
        int relSize = "small".equals(prefs.subSize()) ? 19 : "large".equals(prefs.subSize()) ? 13 : 16;
        options.add("--freetype-rel-fontsize=" + relSize);
        if (prefs.subBold()) options.add("--freetype-bold");
        // v9: the SMB domain that browsed this folder successfully
        // (WORKGROUP or the server hostname), if any. Unlike
        // --smb-user/--smb-pwd, --smb-domain IS a registered option in
        // this AAR ("SMB domain" description exists in libvlc.so).
        if (smbDomain != null && !smbDomain.isEmpty()) {
            options.add("--smb-domain=" + smbDomain);
        }
        // v8 advanced: free-text custom libVLC options from Settings,
        // one per line, appended verbatim.
        String custom = prefs.customVlcOptions();
        if (custom != null && !custom.trim().isEmpty()) {
            for (String line : custom.split("\n")) {
                String opt = line.trim();
                // v9: a garbage line must never reach libvlc_new — only
                // lines that start with "-" are options.
                if (!opt.isEmpty() && opt.startsWith("-")) options.add(opt);
            }
        }
        // v8 advanced: verbose/debug logs to a file in the cache dir.
        // --file-logging is the switch, --logfile only names the file:
        // without the switch the file logger never loads and vlc.log
        // is never created (Share debug log then finds nothing).
        // --verbose=-1 is the load-bearing part: the Android logcat
        // logger outranks the file logger, and verbose=-1 makes it
        // refuse, so the file logger is the one selected;
        // --log-verbose=3 then sets the file log's own verbosity.
        addVerboseOptions(options);
        return options;
    }

    /** The verbose file-logging set (see buildOptions).
     *  Seeds vlc.log first so the file exists even if the
     *  native logger cannot create it. */
    protected void addVerboseOptions(ArrayList<String> options) {
        if (!prefs.verboseLogs()) return;
        DebugLog.ensureSeed(this);
        options.add("--verbose=-1");
        options.add("--file-logging");
        options.add("--logmode=text");
        options.add("--log-verbose=3");
        options.add("--logfile=" + new File(getCacheDir(), "vlc.log").getAbsolutePath());
    }

    /** v9 MINIMAL option set — the known-good v7 set, used as the
     *  fallback when the full option set fails to create a LibVLC
     *  instance (v8 regression: "can't create LibVLC instance" on
     *  every local file). NO smb-force-v1, NO freetype options, NO
     *  custom options. Verbose file-logging IS kept (6.0.3:
     *  dropping it made a fallback playback silently produce
     *  no vlc.log). --smb-user/--smb-pwd only
     *  when a username is set (v7 passed these and worked). v1.0 FINAL:
     *  the new VLC avcodec/audio options are deliberately NOT in the
     *  minimal set either — if the full set is ever rejected, the
     *  retry is the proven v7 set, unchanged. */
    protected ArrayList<String> buildMinimalOptions() {
        ArrayList<String> options = new ArrayList<>();
        options.add("--avcodec-hw=any");
        if ("opensles".equals(prefs.audioOut())) {
            options.add("--aout=opensles");
        } else {
            options.add("--aout=audiotrack");
        }
        options.add("--network-caching=5000");
        options.add("--file-caching=3000");
        options.add("--no-video-title-show");
        if (!smbUser.isEmpty()) {
            options.add("--smb-user=" + smbUser);
            options.add("--smb-pwd=" + smbPass);
        }
        addVerboseOptions(options);
        return options;
    }

    /** v9: create the LibVLC engine with the full option set; if
     *  libvlc_new rejects it (v8: "can't create LibVLC instance"),
     *  retry ONCE with the minimal known-good v7 set before giving
     *  up. Returns null only if BOTH fail — the caller then shows
     *  the ACTUAL exception message, not a generic string. */
    protected LibVLC createLibVLC(boolean forceV1) {
        libVlcError = null;
        try {
            return new LibVLC(this, buildOptions(forceV1));
        } catch (Exception full) {
            libVlcError = full.getMessage();
            NexLog.survived("full LibVLC options rejected, "
                    + "retrying minimal set", full);
            try {
                return new LibVLC(this, buildMinimalOptions());
            } catch (Exception minimal) {
                libVlcError = minimal.getMessage();
                return null;
            }
        }
    }

    /** (Re)create the VLC engine + player and start playback. Used once
     *  from onCreate and once more by the EncounteredError retry, which
     *  rebuilds with the OTHER SMB mode. Returns false if the engine
     *  could not start at all (error dialog already shown). */
}
