package neel.nex.player.modules.subtitles;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Pure helpers (no Android): search query from a file name, safe file
 *  names, size-capped reads and unzip (VAPT zip-bomb guards), the
 *  OpenSubtitles moviehash and the per-video key. */
final class SubtitleText {
    /** Same limit as the player's playerAddSubtitle, so a download
     *  never fails at attach time. */
    static final int MAX_BYTES = 5 * 1024 * 1024;
    /** An archive with more entries than this is refused. */
    static final int MAX_ZIP_ENTRIES = 200;

    private SubtitleText() {}

    /** Clean search query from a file name, VLSub style. */
    static String queryFromTitle(String title) {
        if (title == null) return "";
        String q = title.replaceAll("(?i)\\.(mkv|mp4|avi|mov|webm|ts|m4v)$", "");
        q = q.replaceAll("[._]+", " ");
        q = q.replaceAll("(?i)\\b(1080p|720p|2160p|4k|bluray|web[- ]?dl|webrip|hdrip|x264|x265|hevc|aac|ac3|dts|hdr|remux|proper|repack)\\b", " ");
        return q.replaceAll("\\s+", " ").trim();
    }

    /** A file name with no path separators, ending in a subtitle type. */
    static String safeName(String name) {
        String n = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (n.isEmpty() || n.equals(".") || n.equals("..")) n = "subtitle.srt";
        if (!n.toLowerCase(Locale.ROOT).matches(".*\\.(srt|ass|ssa|vtt|sub)$")) n += ".srt";
        return n;
    }

    /** Reads the stream, failing once it passes max bytes. */
    static byte[] readCapped(InputStream in, int max) throws OpenSubtitlesClient.ApiException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (out.size() + n > max)
                    throw new OpenSubtitlesClient.ApiException(0, "Subtitle file is too large");
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new OpenSubtitlesClient.ApiException(0, "Could not read the subtitle");
        }
    }

    /** First .srt/.ass/.ssa/.vtt in the archive. Only its bytes are
     *  used (the name is rebuilt by safeName), so "../x" can't escape. */
    static byte[] unzipFirstSubtitle(byte[] zip) throws OpenSubtitlesClient.ApiException {
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry e;
            int entries = 0;
            while ((e = zis.getNextEntry()) != null) {
                if (++entries > MAX_ZIP_ENTRIES)
                    throw new OpenSubtitlesClient.ApiException(0, "Subtitle archive has too many files");
                if (e.isDirectory()) continue;
                String n = e.getName().toLowerCase(Locale.ROOT);
                if (n.endsWith(".srt") || n.endsWith(".ass") || n.endsWith(".ssa") || n.endsWith(".vtt"))
                    return readCapped(zis, MAX_BYTES);
            }
        } catch (java.io.IOException e) {
            throw new OpenSubtitlesClient.ApiException(0, "Downloaded archive is damaged");
        }
        throw new OpenSubtitlesClient.ApiException(0, "No subtitle file inside the downloaded archive");
    }

    /** Local file path for a player URI ("/x" or "file:///x"), else null. */
    static String localPath(String uri) {
        if (uri == null) return null;
        if (uri.startsWith("/")) return uri;
        if (uri.startsWith("file://")) {
            try { return URLDecoder.decode(uri.substring(7), "UTF-8"); }
            catch (Exception e) { return null; }
        }
        return null;
    }

    /** OpenSubtitles moviehash (size + first and last 64 KiB as
     *  little-endian longs); "" when the file can't be read. */
    static String movieHash(File f) {
        try {
            if (f == null || !f.isFile()) return "";
            long size = f.length();
            if (size < 65536 * 2) return "";
            long hash = size;
            try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
                hash += hashChunk(raf, 0);
                hash += hashChunk(raf, size - 65536);
            }
            return String.format("%016x", hash);
        } catch (Exception e) {
            return "";
        }
    }

    private static long hashChunk(RandomAccessFile raf, long pos) throws Exception {
        raf.seek(pos);
        byte[] buf = new byte[65536];
        raf.readFully(buf);
        long sum = 0;
        for (int i = 0; i < buf.length; i += 8) {
            long v = 0;
            for (int j = 7; j >= 0; j--) v = (v << 8) | (buf[i + j] & 0xffL);
            sum += v;
        }
        return sum;
    }

    /** SHA-256 hex of the sanitized URI the host gives (no login). */
    static String videoKey(String uri) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256")
                    .digest((uri == null ? "" : uri).getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (byte x : d) b.append(String.format("%02x", x));
            return b.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
