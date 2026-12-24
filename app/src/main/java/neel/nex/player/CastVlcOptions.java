package neel.nex.player;

import java.util.ArrayList;
import java.util.List;

/** Options for the dedicated cast LibVLC instance
 *  (docs/CAST_HARD_PLAN.md §4/§22, 5.4.9): VLC Android's
 *  Chromecast options from VLCOptions.libOptions —
 *  --no-sout-chromecast-audio-passthrough (instance pref
 *  default false), --sout-chromecast-conversion-quality=2,
 *  --sout-keep, and the keystore pair (--keystore
 *  file_crypt,none + --keystore-file <app keystore dir>/file)
 *  VLC always passes — plus the player prefs that do not
 *  fight the sout chain.
 *
 *  5.4.9 sout err9 fix (portrait 1220x2712 screen
 *  recording): the quality/passthrough/sout-keep/http-8010
 *  chain was already exact VLC; the divergences were ours.
 *  No --avcodec-hw force (VLC AUTOMATIC: forcing "any" ends
 *  the codec list in ",none" and MediaCodec direct-render
 *  frames cannot feed the transcode scaler), no forced
 *  --aout (the receiver is the output; a local aout choice
 *  must not pin the sout audio path), no caching floors
 *  (network-caching only when the pref is >0, exactly as
 *  VLC passes it, and no --file-caching at all).
 *  --smb-force-v1 only when the Prefer SMB1 pref is on.
 *  File logging is ALWAYS on for the cast instance, to its
 *  own cache/cast-vlc.log (PlayerEngineChunk pattern:
 *  --verbose=-1 makes the Android logcat logger refuse so
 *  the file logger is selected, --file-logging is the
 *  switch, --logfile only names the file) — there is no
 *  Java log API in these bindings, and an EncounteredError
 *  without the native sout/chromecast lines is undiagnosable
 *  (CastLogTail). Per-playback SMB user/pass/domain options
 *  are NOT mirrored: a cast SMB URI carries its saved login
 *  as userinfo, which libVLC reads itself. Pure, tested. */
final class CastVlcOptions {
    private CastVlcOptions() {}

    /** The prefs/paths the options read, as plain values so
     *  this stays pure and testable. */
    static final class Params {
        int networkCachingMs = 1500;
        int deblocking = 1;
        String subSize = "medium";
        boolean subBold;
        String customOptions = "";
        boolean preferSmb1;
        String keystoreFile = "";
        String logFile = "";
        int audiotrackSessionId;
    }

    static ArrayList<String> libOptions(Params p) {
        ArrayList<String> options = new ArrayList<>();
        // No --avcodec-hw, no --aout: see class doc (err9).
        // Order/content mirror VLC libOptions defaults
        // (5.4.9 line-by-line diff, docs §22) except where
        // a NexPlayer pref or the cast log deliberately
        // differs, noted inline.
        options.add("--audio-time-stretch");
        options.add("--avcodec-skiploopfilter");
        options.add(String.valueOf(p.deblocking));
        options.add("--avcodec-skip-frame");
        options.add("0");
        options.add("--avcodec-skip-idct");
        options.add("0");
        options.add("--subsdec-encoding");
        options.add("");
        options.add("--stats");
        // VLC passes network-caching only when its pref > 0
        // (its default pref is 0; NexPlayer's is 1500, a
        // user setting). No caching floors, no file-caching.
        if (p.networkCachingMs > 0)
            options.add("--network-caching=" + p.networkCachingMs);
        options.add("--audio-resampler");
        options.add("soxr");
        // VLC always passes a generated audiotrack session
        // id (shared with external equalizers).
        if (p.audiotrackSessionId != 0)
            options.add("--audiotrack-session-id="
                    + p.audiotrackSessionId);
        options.add("--no-video-title-show");
        int relSize = "small".equals(p.subSize) ? 19
                : "large".equals(p.subSize) ? 13 : 16;
        options.add("--freetype-rel-fontsize=" + relSize);
        if (p.subBold) options.add("--freetype-bold");
        // VLC freetype defaults, always passed there; they
        // govern burned-in subtitles in the sout transcode.
        options.add("--freetype-color=16777215");
        options.add("--freetype-opacity=255");
        options.add("--freetype-background-opacity=0");
        options.add("--freetype-shadow-color=0");
        options.add("--freetype-shadow-opacity=128");
        options.add("--freetype-outline-thickness=4");
        options.add("--freetype-outline-color=0");
        options.add("--freetype-outline-opacity=255");
        if (p.keystoreFile != null && !p.keystoreFile.isEmpty()) {
            options.add("--keystore");
            options.add("file_crypt,none");
            options.add("--keystore-file");
            options.add(p.keystoreFile);
        }
        // VLC passes -vv here (verbose pref default on);
        // cast instead file-logs at log-verbose 2 below —
        // same verbosity, captured where diagnostics can
        // read it (no Java log API in these bindings).
        options.add("--no-sout-chromecast-audio-passthrough");
        options.add("--sout-chromecast-conversion-quality=2");
        options.add("--sout-keep");
        // Custom options after sout-keep, VLC's order (a
        // user line may override an earlier default there).
        if (p.customOptions != null
                && !p.customOptions.trim().isEmpty()) {
            for (String line : p.customOptions.split("\n")) {
                String opt = line.trim();
                if (!opt.isEmpty() && opt.startsWith("-"))
                    options.add(opt);
            }
        }
        // VLC default is prefer-SMB1 ON; NexPlayer's pref is
        // a deliberate product choice (SMB1 off, measured
        // SMB3 router; toggle is the escape hatch), so cast
        // follows the pref instead of forcing v1 — forcing
        // it would diverge from the browsing engine that
        // already succeeded on the same share.
        if (p.preferSmb1) options.add("--smb-force-v1");
        // VLC always passes preferred-resolution (default
        // -1 = no preference); NexPlayer has no such pref.
        options.add("--preferred-resolution=-1");
        // Always-on cast file logging (separate file, never
        // the local player's vlc.log): PlayerEngineChunk's
        // pattern at log-verbose 2, last so a custom line
        // cannot switch diagnostics off. The engine
        // truncates the file at instance creation and reads
        // its tail on EncounteredError (CastLogTail).
        if (p.logFile != null && !p.logFile.isEmpty()) {
            options.add("--verbose=-1");
            options.add("--file-logging");
            options.add("--logmode=text");
            options.add("--log-verbose=2");
            options.add("--logfile=" + p.logFile);
        }
        return options;
    }

    /** VLCOptions.setMediaOptions(hasRenderer=true) copied:
     *  HW acceleration from the pref (VLC AUTOMATIC = no
     *  call, FULL/DECODING = setHWDecoderEnabled(true,true)
     *  in the engine, DECODING also adds the :no-*-dr pair,
     *  DISABLED = (false,false)), passthrough=true at media
     *  level (VLC media pref default), conversion quality 2,
     *  :start-time always (PlaybackController adds it
     *  unconditionally, even 0). :meta-title is the one
     *  NexPlayer addition (bindings have no setMeta; without
     *  a title the receiver showed the raw MRL). */
    static List<String> mediaOptions(long startPositionMs,
                                     String title) {
        return mediaOptions(startPositionMs, title, "auto");
    }

    static List<String> mediaOptions(long startPositionMs,
                                     String title,
                                     String hwMode) {
        List<String> options = new ArrayList<>();
        options.add(":sout-chromecast-audio-passthrough=true");
        options.add(":sout-chromecast-conversion-quality=2");
        String metaTitle = metaTitleOption(title);
        if (!metaTitle.isEmpty()) options.add(metaTitle);
        // VLC setMediaOptions: :no-*-dr only in DECODING
        // mode. 5.4.14 added it always (with forced HW);
        // 5.4.15 returns to VLC-exact automatic.
        if ("decoding".equals(hwMode)) {
            options.add(":no-mediacodec-dr");
            options.add(":no-omxil-dr");
        }
        options.add(":start-time="
                + Math.max(0, startPositionMs) / 1000L);
        return options;
    }

    /** ":meta-title=..." for a display title, or "" when the
     *  title carries nothing usable. Control characters
     *  become spaces (an option value must stay one line); the
     *  value is capped so a pathological name cannot bloat
     *  the media options. Pure, tested. */
    static String metaTitleOption(String title) {
        if (title == null) return "";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < title.length(); i++) {
            char c = title.charAt(i);
            out.append(c >= 0x20 && c != 0x7f ? c : ' ');
        }
        String clean = out.toString().trim();
        if (clean.length() > 200)
            clean = clean.substring(0, 200).trim();
        return clean.isEmpty() ? "" : ":meta-title=" + clean;
    }
}
