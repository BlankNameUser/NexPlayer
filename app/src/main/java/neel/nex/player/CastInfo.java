package neel.nex.player;

import java.util.Locale;

/** Cast file/network information for the portrait cast
 *  screen (5.4.18): real values only — track data from the
 *  parsed media, size from the resolved local file (or an
 *  honest "~" estimate from duration × bitrate for SMB),
 *  sending speed from libVLC stats sentBytes deltas.
 *  Formatting is pure and unit-tested; unknown values stay
 *  "—", never invented. */
final class CastInfo {
    String format = "";        // container, e.g. MKV
    long fileSizeBytes;        // 0 = unknown
    boolean fileSizeApprox;
    String videoCodec = "";
    int width, height;
    double fps;
    long videoBitrateBps;
    String audioCodec = "";
    long audioBitrateBps;
    int audioChannels, audioRateHz;
    long durationMs;
    long overallBitrateBps;
    long sentBytes;
    double sendBytesPerSec = -1; // -1 = not measured yet

    boolean isEmpty() {
        return format.isEmpty() && fileSizeBytes <= 0
                && videoCodec.isEmpty() && audioCodec.isEmpty()
                && sendBytesPerSec < 0;
    }

    /** Bit-unit sending speed (Neel, 24 Dec): b/s under
     *  1024 bits, Kb/s up to 1024 Kb, then Mb/s.
     *  Input is bytes/second. */
    static String speed(double bytesPerSec) {
        if (bytesPerSec < 0 || Double.isNaN(bytesPerSec))
            return "—";
        double bits = bytesPerSec * 8;
        if (bits < 1024)
            return Math.round(bits) + " b/s";
        double kb = bits / 1024;
        if (kb < 1024)
            return trim1(kb) + " Kb/s";
        return trim1(kb / 1024) + " Mb/s";
    }

    static String fileSize(long bytes, boolean approx) {
        if (bytes <= 0) return "—";
        String core;
        if (bytes < 1024) core = bytes + " B";
        else if (bytes < 1024L * 1024)
            core = trim1(bytes / 1024.0) + " KB";
        else if (bytes < 1024L * 1024 * 1024)
            core = trim1(bytes / (1024.0 * 1024)) + " MB";
        else core = trim2(bytes / (1024.0 * 1024 * 1024)) + " GB";
        return approx ? "~" + core : core;
    }

    /** Track bitrate (bit/s from libVLC) as Mb/s or kb/s. */
    static String bitrate(long bps) {
        if (bps <= 0) return "—";
        if (bps >= 1_000_000)
            return trim2(bps / 1_000_000.0) + " Mb/s";
        return Math.round(bps / 1000.0) + " kb/s";
    }

    static String fps(double fps) {
        if (fps <= 0 || Double.isNaN(fps)) return "—";
        return trim2(fps) + " fps";
    }

    /** Container from a file name/title extension, upper. */
    static String containerOf(String name) {
        if (name == null) return "";
        String n = name.trim();
        int q = n.indexOf('?');
        if (q >= 0) n = n.substring(0, q);
        int dot = n.lastIndexOf('.');
        if (dot < 0 || dot == n.length() - 1) return "";
        String ext = n.substring(dot + 1);
        if (ext.length() > 5 || !ext.matches("[A-Za-z0-9]+"))
            return "";
        return ext.toUpperCase(Locale.ROOT);
    }

    /** Clean codec tech name: libVLC descriptions like
     *  "H264 - MPEG-4 AVC (PART 10)" / "MPEG AAC AUDIO"
     *  become "H.264 (AVC)" / "AAC" (Neel: no unnecessary
     *  info, show the actual technology). */
    static String cleanCodec(String raw) {
        if (raw == null) return "";
        String s = raw.trim().toUpperCase(Locale.ROOT);
        if (s.isEmpty()) return "";
        if (s.contains("H265") || s.contains("HEVC")
                || s.contains("H.265")) return "H.265 (HEVC)";
        if (s.contains("H264") || s.contains("AVC")
                || s.contains("H.264")) return "H.264 (AVC)";
        if (s.contains("AV1")) return "AV1";
        if (s.contains("VP9")) return "VP9";
        if (s.contains("VP8")) return "VP8";
        if (s.contains("MPEG-4") || s.contains("MP4V")
                || s.contains("DIVX") || s.contains("XVID"))
            return "MPEG-4";
        if (s.contains("EAC3") || s.contains("E-AC-3")
                || s.contains("DOLBY DIGITAL PLUS"))
            return "E-AC-3 (Dolby Digital+)";
        if (s.contains("AC3") || s.contains("AC-3")
                || s.contains("DOLBY")) return "AC-3 (Dolby Digital)";
        if (s.contains("AAC")) return "AAC";
        if (s.contains("MP3") || s.contains("MPEG AUDIO"))
            return "MP3";
        if (s.contains("FLAC")) return "FLAC";
        if (s.contains("OPUS")) return "Opus";
        if (s.contains("VORBIS")) return "Vorbis";
        if (s.contains("DTS")) return "DTS";
        if (s.contains("TRUEHD")) return "TrueHD";
        if (s.contains("PCM")) return "PCM";
        // Unknown: first token, stripped of parentheticals.
        s = s.replaceAll("\\(.*\\)", "").trim();
        int dash = s.indexOf(" - ");
        if (dash > 0) s = s.substring(0, dash).trim();
        return s.length() > 24 ? s.substring(0, 24).trim() : s;
    }

    /** "1920×1080 · 1080p" / "3840×2160 · 4K". */
    static String resolution(int w, int h) {
        if (w <= 0 || h <= 0) return "—";
        int shortSide = Math.min(w, h);
        String label = shortSide >= 2000 ? "4K"
                : shortSide >= 1400 ? "1440p"
                : shortSide >= 1000 ? "1080p"
                : shortSide >= 700 ? "720p"
                : shortSide >= 460 ? "480p" : "";
        return w + "×" + h
                + (label.isEmpty() ? "" : " · " + label);
    }

    static String duration(long ms) {
        if (ms <= 0) return "—";
        long sec = ms / 1000;
        long h = sec / 3600, m = (sec % 3600) / 60, s = sec % 60;
        return h > 0
                ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
                : String.format(Locale.ROOT, "%d:%02d", m, s);
    }

    /** Derive bitrates from size+duration when track
     *  bitrates are missing (MKV over SMB reports 0):
     *  overall = size×8/duration; video = overall-audio
     *  when audio is known. Honest arithmetic, labelled
     *  by the caller as calculated where needed. */
    void deriveBitrates() {
        if (overallBitrateBps <= 0 && fileSizeBytes > 0
                && durationMs > 0)
            overallBitrateBps =
                    fileSizeBytes * 8 * 1000 / durationMs;
        if (fileSizeBytes <= 0 && overallBitrateBps > 0
                && durationMs > 0) {
            fileSizeBytes = overallBitrateBps / 8
                    * (durationMs / 1000);
            fileSizeApprox = true;
        }
        if (videoBitrateBps <= 0 && overallBitrateBps > 0
                && audioBitrateBps > 0
                && overallBitrateBps > audioBitrateBps)
            videoBitrateBps =
                    overallBitrateBps - audioBitrateBps;
    }

    /** Professional info rows; unknown rows omitted. */
    String rows() {
        StringBuilder b = new StringBuilder();
        if (!format.isEmpty()) row(b, "Format", format);
        if (durationMs > 0)
            row(b, "Duration", duration(durationMs));
        if (!videoCodec.isEmpty())
            row(b, "Video", cleanCodec(videoCodec));
        if (width > 0 && height > 0)
            row(b, "Resolution", resolution(width, height));
        if (fps > 0) row(b, "Frame rate", fps(fps));
        if (videoBitrateBps > 0)
            row(b, "Video bitrate", bitrate(videoBitrateBps));
        if (!audioCodec.isEmpty()) {
            String audio = cleanCodec(audioCodec)
                    + (audioChannels > 0
                            ? " · " + audioChannels + " ch" : "")
                    + (audioRateHz > 0
                            ? " · " + trimRate(audioRateHz) : "");
            row(b, "Audio", audio);
        }
        if (audioBitrateBps > 0)
            row(b, "Audio bitrate", bitrate(audioBitrateBps));
        if (sendBytesPerSec >= 0)
            row(b, "Sending", speed(sendBytesPerSec));
        return b.toString().trim();
    }

    private static void row(StringBuilder b, String label,
                            String value) {
        b.append(label).append("   ").append(value).append('\n');
    }

    private static String trimRate(int hz) {
        double khz = hz / 1000.0;
        return (khz == Math.floor(khz)
                ? String.valueOf((int) khz)
                : String.format(Locale.ROOT, "%.1f", khz))
                + " kHz";
    }

    private static String trim1(double v) {
        String s = String.format(Locale.ROOT, "%.1f", v);
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }

    private static String trim2(double v) {
        String s = String.format(Locale.ROOT, "%.2f", v);
        while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s;
    }
}
