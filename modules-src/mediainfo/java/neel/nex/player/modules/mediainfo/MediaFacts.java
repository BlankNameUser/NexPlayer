package neel.nex.player.modules.mediainfo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import neel.nex.player.modules.host.ModuleHost;

/** Plain facts from the host's MediaDetails: friendly codec names, the
 *  1080p-style label, bit depth (only when the profile says it), the
 *  summary line, the sheet's sections and the copied text. Unknown
 *  values are left out, never shown as 0. */
final class MediaFacts {
    private MediaFacts() {}

    static final String DOT = " \u00b7 ";

    /** One card of the sheet: a title and its lines. */
    static final class Section {
        final String title;
        final List<String> lines;
        Section(String title, List<String> lines) {
            this.title = title;
            this.lines = Collections.unmodifiableList(lines);
        }
    }

    private static final Map<String, String> NAMES = new HashMap<>();
    private static final Map<String, String> MIMES = new HashMap<>();
    private static final Map<String, String> FORMATS = new HashMap<>();
    static final Set<String> MEDIA_EXT = new HashSet<>(Arrays.asList(
            "mp4", "mkv", "avi", "mov", "webm", "m4v", "ts", "m2ts", "mts", "wmv", "flv",
            "3gp", "mpg", "mpeg", "vob", "ogv", "mp3", "m4a", "aac", "flac", "wav", "ogg",
            "opus", "wma", "ac3", "eac3", "dts", "mka", "alac", "aiff"));

    private static void name(String name, String... codes) {
        for (String c : codes) NAMES.put(c, name);
    }

    static {
        name("H.264", "h264", "avc1");
        name("HEVC", "hevc", "h265", "hvc1");
        name("AV1", "av01");
        name("VP9", "vp90", "vp09");
        name("VP8", "vp80");
        name("MPEG-2", "mpgv", "mp2v");
        name("MPEG-4", "mp4v");
        name("WMV9", "wmv3");
        name("VC-1", "wvc1");
        name("AAC", "mp4a");
        name("AC-3", "a52", "ac-3");
        name("E-AC-3", "eac3");
        name("DTS", "dts", "dtsh");
        name("TrueHD", "mlp", "trhd");
        name("FLAC", "flac");
        name("Opus", "opus");
        name("Vorbis", "vorb");
        name("MP3", "mpga", "mp3");
        name("ALAC", "alac");
        name("PCM", "araw", "s16l", "s24l");
        name("SRT", "subt");
        name("ASS", "ssa", "ass");
        name("Timed text", "tx3g");
        name("VobSub", "spu", "dvds");
        name("PGS", "pgs", "pgss");
        name("WebVTT", "webv", "wvtt");

        MIMES.put("H.264", "video/avc");
        MIMES.put("HEVC", "video/hevc");
        MIMES.put("AV1", "video/av01");
        MIMES.put("VP9", "video/x-vnd.on2.vp9");
        MIMES.put("VP8", "video/x-vnd.on2.vp8");
        MIMES.put("MPEG-2", "video/mpeg2");
        MIMES.put("MPEG-4", "video/mp4v-es");

        FORMATS.put("MKV", "Matroska");
        FORMATS.put("MKA", "Matroska");
        FORMATS.put("WEBM", "WebM");
        FORMATS.put("MP4", "MP4");
        FORMATS.put("M4V", "MP4");
        FORMATS.put("M4A", "MP4");
        FORMATS.put("MOV", "QuickTime");
        FORMATS.put("TS", "MPEG-TS");
        FORMATS.put("M2TS", "MPEG-TS");
        FORMATS.put("MTS", "MPEG-TS");
        FORMATS.put("MPG", "MPEG-PS");
        FORMATS.put("MPEG", "MPEG-PS");
        FORMATS.put("VOB", "MPEG-PS");
        FORMATS.put("OGG", "Ogg");
        FORMATS.put("OGV", "Ogg");
    }

    private static String key(String code) {
        return code == null ? "" : code.trim().toLowerCase(Locale.ROOT);
    }

    static String codecName(String code) {
        String k = key(code);
        String n = NAMES.get(k);
        return n != null ? n : k.toUpperCase(Locale.ROOT);
    }

    static String mime(String code) {
        return MIMES.get(codecName(code));
    }

    static String format(String container) {
        if (container == null || container.isEmpty()) return null;
        String f = FORMATS.get(container.toUpperCase(Locale.ROOT));
        return f != null ? f : container.toUpperCase(Locale.ROOT);
    }

    // {libVLC profile, Android CodecProfileLevel, bits}; index by codec name
    private static final Map<String, int[][]> PROFILES = new HashMap<>();
    private static final Map<String, String[]> PROFILE_NAMES = new HashMap<>();
    static {
        PROFILES.put("HEVC", new int[][]{{1, 1, 8}, {2, 2, 10}});
        PROFILES.put("H.264", new int[][]{{66, 1, 8}, {77, 2, 8}, {100, 8, 8}, {110, 16, 10}});
        PROFILES.put("VP9", new int[][]{{0, 1, 8}, {1, 2, 8}, {2, 4, 10}, {3, 8, 10}});
        PROFILE_NAMES.put("HEVC", new String[]{"1", "Main", "2", "Main 10"});
        PROFILE_NAMES.put("H.264", new String[]{"66", "Baseline", "77", "Main",
                "100", "High", "110", "High 10"});
    }

    private static int[] profileRow(String code, int profile) {
        String n = codecName(code);
        int[][] rows = PROFILES.get(n);
        if (rows == null || profile < 0) return null;
        // libVLC reports 0 as "unknown" for H.264 and HEVC; VP9 has a real profile 0
        if (profile == 0 && !"VP9".equals(n)) return null;
        for (int[] r : rows) if (r[0] == profile) return r;
        return null;
    }

    static String bitDepth(String code, int profile) {
        int[] r = profileRow(code, profile);
        return r == null ? null : r[2] + "-bit";
    }

    static int androidProfile(String code, int profile) {
        int[] r = profileRow(code, profile);
        return r == null ? -1 : r[1];
    }

    static String profileName(String code, int profile) {
        if (profileRow(code, profile) == null) return null;
        String n = codecName(code);
        if ("VP9".equals(n)) return "Profile " + profile;
        String[] names = PROFILE_NAMES.get(n);
        for (int i = 0; names != null && i < names.length; i += 2) {
            if (names[i].equals(String.valueOf(profile))) return names[i + 1];
        }
        return null;
    }

    static String resLabel(int w, int h) {
        int m = Math.max(w, h);
        if (m >= 3840) return "2160p";
        if (m >= 2560) return "1440p";
        if (m >= 1920) return "1080p";
        if (m >= 1280) return "720p";
        if (m >= 854) return "480p";
        return m > 0 ? "SD" : null;
    }

    static String channels(int n) {
        switch (n) {
            case 1: return "Mono";
            case 2: return "Stereo";
            case 6: return "5.1";
            case 8: return "7.1";
            default: return n > 0 ? n + " ch" : null;
        }
    }

    static String fps(int num, int den) {
        if (num <= 0 || den <= 0) return null;
        if (num % den == 0) return (num / den) + " fps";
        return String.format(Locale.ROOT, "%.3f fps", num / (double) den);
    }

    private static String oneDecimal(double v) {
        String s = String.format(Locale.ROOT, "%.1f", v);
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }

    static String kHz(int rate) {
        return rate > 0 ? oneDecimal(rate / 1000.0) + " kHz" : null;
    }

    static String size(long bytes) {
        if (bytes <= 0) return null;
        if (bytes < 1024) return bytes + " B";
        String[] units = {"KB", "MB", "GB", "TB"};
        double v = bytes / 1024.0;
        int u = 0;
        while (v >= 1024 && u < units.length - 1) { v /= 1024; u++; }
        return String.format(Locale.ROOT, "%.1f %s", v, units[u]);
    }

    static String rate(long bps) {
        if (bps <= 0) return null;
        if (bps < 1_000_000) return Math.round(bps / 1000.0) + " kb/s";
        return String.format(Locale.ROOT, "%.1f Mb/s", bps / 1_000_000.0);
    }

    static String clock(long ms) {
        if (ms <= 0) return null;
        long s = ms / 1000, h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        return h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec)
                : String.format(Locale.ROOT, "%d:%02d", m, sec);
    }

    static boolean isMedia(String displayName) {
        if (displayName == null) return false;
        int dot = displayName.lastIndexOf('.');
        if (dot < 0 || dot == displayName.length() - 1) return false;
        return MEDIA_EXT.contains(displayName.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    /** Non-empty parts joined with " · ". */
    static String join(String... parts) {
        StringBuilder b = new StringBuilder();
        for (String p : parts) {
            if (p == null || p.trim().isEmpty()) continue;
            if (b.length() > 0) b.append(DOT);
            b.append(p.trim());
        }
        return b.toString();
    }

    private static String spaced(String a, String b) {
        if (a == null || a.isEmpty()) return b;
        if (b == null || b.isEmpty()) return a;
        return a + " " + b;
    }

    private static List<ModuleHost.Track> of(ModuleHost.MediaDetails d, String kind) {
        List<ModuleHost.Track> out = new ArrayList<>();
        for (ModuleHost.Track t : d.tracks) if (kind.equals(t.kind)) out.add(t);
        return out;
    }

    static ModuleHost.Track firstVideo(ModuleHost.MediaDetails d) {
        List<ModuleHost.Track> v = of(d, "video");
        return v.isEmpty() ? null : v.get(0);
    }

    static String summary(ModuleHost.MediaDetails d) {
        ModuleHost.Track v = firstVideo(d);
        List<ModuleHost.Track> a = of(d, "audio");
        ModuleHost.Track a0 = a.isEmpty() ? null : a.get(0);
        if (v != null) {
            return join(resLabel(v.width, v.height),
                    spaced(codecName(v.codec), bitDepth(v.codec, v.profile)),
                    a0 == null ? null : spaced(channels(a0.channels), codecName(a0.codec)));
        }
        if (a0 != null) return join(codecName(a0.codec), channels(a0.channels), kHz(a0.sampleRate));
        return "";
    }

    static List<Section> sections(ModuleHost.MediaDetails d) {
        List<Section> out = new ArrayList<>();
        List<String> file = new ArrayList<>();
        addLabelled(file, "Format", format(d.container));
        addLabelled(file, "Size", size(d.sizeBytes));
        addLabelled(file, "Length", clock(d.durationMs));
        addLabelled(file, "Bitrate", rate(d.bitrate));
        add(out, "File", file);

        List<ModuleHost.Track> vids = of(d, "video");
        for (int i = 0; i < vids.size(); i++) {
            ModuleHost.Track v = vids.get(i);
            String sar = v.sarNum > 0 && v.sarDen > 0 && v.sarNum != v.sarDen
                    ? "SAR " + v.sarNum + ":" + v.sarDen : null;
            String dims = v.width > 0 && v.height > 0 ? v.width + "\u00d7" + v.height : null;
            add(out, vids.size() == 1 ? "Video" : "Video " + (i + 1), Collections.singletonList(
                    join(spaced(codecName(v.codec), profileName(v.codec, v.profile)),
                            dims, fps(v.frameRateNum, v.frameRateDen), sar)));
        }

        List<ModuleHost.Track> auds = of(d, "audio");
        for (int i = 0; i < auds.size(); i++) {
            ModuleHost.Track a = auds.get(i);
            String title = join("Audio " + (i + 1), a.language);
            add(out, title, Collections.singletonList(join(codecName(a.codec),
                    channels(a.channels), kHz(a.sampleRate), rate(a.bitrate), a.description)));
        }

        List<String> subs = new ArrayList<>();
        for (ModuleHost.Track s : of(d, "subtitle")) {
            String lang = s.language.trim().isEmpty() ? s.description.trim() : s.language.trim();
            subs.add(lang.isEmpty() ? codecName(s.codec) : lang + " (" + codecName(s.codec) + ")");
        }
        if (!subs.isEmpty()) add(out, "Subtitles", Collections.singletonList(String.join(", ", subs)));
        return out;
    }

    private static void addLabelled(List<String> lines, String label, String value) {
        if (value != null && !value.isEmpty()) lines.add(label + " " + value);
    }

    private static void add(List<Section> out, String title, List<String> lines) {
        List<String> kept = new ArrayList<>();
        for (String l : lines) if (l != null && !l.isEmpty()) kept.add(l);
        if (!kept.isEmpty()) out.add(new Section(title, kept));
    }

    /** What Copy puts on the clipboard: the file name (never a path),
     *  the summary, the hardware line, then each section. */
    static String copyText(String name, String summary, String hwLine, List<Section> sections) {
        StringBuilder b = new StringBuilder();
        b.append(name == null ? "" : name).append('\n');
        if (summary != null && !summary.isEmpty()) b.append(summary).append('\n');
        if (hwLine != null && !hwLine.isEmpty()) b.append(hwLine).append('\n');
        for (Section s : sections) {
            b.append('\n').append(s.title.toUpperCase(Locale.ROOT)).append('\n');
            for (String l : s.lines) b.append(l).append('\n');
        }
        return b.toString();
    }
}
