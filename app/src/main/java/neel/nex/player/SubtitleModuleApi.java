package neel.nex.player;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** OpenSubtitles REST client — VLC's VLSub flow picked: search by
 *  moviehash (local files) + filename query, language filter,
 *  results, POST /download for a link, fetch the file. The user
 *  supplies their own API key; optional login raises quota.
 *  All calls blocking: run off the UI thread. */
final class SubtitleModuleApi {
    private static final String BASE = "https://api.opensubtitles.com/api/v1";
    private static final String UA = "NexPlayer v5.0.6";

    static final class Result {
        long fileId; String fileName = "", language = "", release = "";
        String title = ""; int year = 0, downloads = 0; double rating = 0;
        boolean hashMatch = false;
        String label() {
            StringBuilder b = new StringBuilder();
            b.append(language.toUpperCase()).append("  ");
            b.append(release.isEmpty() ? fileName : release);
            if (hashMatch) b.append("  ✓ hash");
            if (downloads > 0) b.append("\n").append(downloads).append(" downloads");
            if (rating > 0) b.append(" · ★ ").append(rating);
            return b.toString();
        }
    }

    static final class ApiException extends Exception {
        final int code;
        ApiException(int c, String m) { super(m); code = c; }
    }

    private final SubtitleModuleStore store;
    SubtitleModuleApi(SubtitleModuleStore s) { store = s; }

    private HttpURLConnection open(String path, String method) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(BASE + path).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(15000); c.setReadTimeout(30000);
        c.setRequestProperty("Api-Key", store.apiKey());
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "application/json");
        String token = store.token();
        if (!token.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + token);
        return c;
    }

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private JSONObject request(String path, String method, JSONObject body) throws Exception {
        if (store.apiKey().isEmpty()) throw new ApiException(0, "No API key saved");
        HttpURLConnection c = open(path, method);
        if (body != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            try (OutputStream os = c.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
        }
        int code = c.getResponseCode();
        InputStream in = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
        String text = in == null ? "" : readAll(in);
        if (code == 401 && !store.username().isEmpty() && !path.startsWith("/login")) {
            store.clearToken();
            login();
            return request(path, method, body);
        }
        if (code < 200 || code >= 300) {
            String msg = text;
            try { msg = new JSONObject(text).optString("message", text); } catch (Exception ignored) {}
            if (code == 401 || code == 403) msg = "API key rejected (" + code + "). Check the key in Modules settings.";
            if (code == 429) msg = "Download/search quota reached for today. Login in Modules settings raises it.";
            throw new ApiException(code, msg.isEmpty() ? ("HTTP " + code) : msg);
        }
        return text.isEmpty() ? new JSONObject() : new JSONObject(text);
    }

    void login() throws Exception {
        if (store.username().isEmpty() || store.password().isEmpty()) return;
        JSONObject body = new JSONObject();
        body.put("username", store.username());
        body.put("password", store.password());
        // Login itself must not recurse through the 401 retry.
        HttpURLConnection c = open("/login", "POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        try (OutputStream os = c.getOutputStream()) {
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        int code = c.getResponseCode();
        InputStream in = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
        String text = in == null ? "" : readAll(in);
        if (code < 200 || code >= 300)
            throw new ApiException(code, "OpenSubtitles login failed (" + code + "). Check username/password.");
        store.saveToken(new JSONObject(text).optString("token"));
    }

    List<Result> search(String query, String language, String movieHash) throws Exception {
        StringBuilder p = new StringBuilder("/subtitles?");
        boolean first = true;
        if (movieHash != null && !movieHash.isEmpty()) {
            p.append("moviehash=").append(enc(movieHash)); first = false;
        }
        if (query != null && !query.trim().isEmpty()) {
            if (!first) p.append('&');
            p.append("query=").append(enc(query.trim())); first = false;
        }
        if (language != null && !language.isEmpty()) {
            if (!first) p.append('&');
            p.append("languages=").append(enc(language));
        }
        JSONObject root = request(p.toString(), "GET", null);
        List<Result> out = new ArrayList<>();
        JSONArray data = root.optJSONArray("data");
        if (data == null) return out;
        for (int i = 0; i < data.length() && out.size() < 50; i++) {
            JSONObject attrs = data.getJSONObject(i).optJSONObject("attributes");
            if (attrs == null) continue;
            JSONArray files = attrs.optJSONArray("files");
            if (files == null || files.length() == 0) continue;
            JSONObject f = files.getJSONObject(0);
            Result r = new Result();
            r.fileId = f.optLong("file_id");
            r.fileName = f.optString("file_name");
            r.language = attrs.optString("language");
            r.release = attrs.optString("release");
            r.downloads = attrs.optInt("download_count");
            r.rating = attrs.optDouble("ratings", 0);
            r.hashMatch = attrs.optBoolean("moviehash_match");
            JSONObject feat = attrs.optJSONObject("feature_details");
            if (feat != null) { r.title = feat.optString("title"); r.year = feat.optInt("year"); }
            if (r.fileId > 0) out.add(r);
        }
        return out;
    }

    /** Download one result into destDir; returns the subtitle file. */
    File download(Result r, File destDir) throws Exception {
        JSONObject body = new JSONObject();
        body.put("file_id", r.fileId);
        JSONObject resp = request("/download", "POST", body);
        String link = resp.optString("link");
        String name = resp.optString("file_name", r.fileName);
        if (link.isEmpty()) throw new ApiException(0, "No download link returned (quota?)");
        URL url = new URL(link);
        // VAPT: the link comes from the server; HTTPS only (the network
        // security config also blocks cleartext).
        if (!"https".equalsIgnoreCase(url.getProtocol()))
            throw new ApiException(0, "Refused a non-HTTPS subtitle link");
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(15000); c.setReadTimeout(60000);
        c.setRequestProperty("User-Agent", UA);
        int code = c.getResponseCode();
        if (code < 200 || code >= 300) throw new ApiException(code, "Subtitle download failed (HTTP " + code + ")");
        if (c.getContentLengthLong() > MAX_SUBTITLE_BYTES)
            throw new ApiException(0, "Subtitle file is too large");
        byte[] bytes;
        try (InputStream in = c.getInputStream()) {
            bytes = readCapped(in, MAX_SUBTITLE_BYTES);
        }
        if (bytes.length > 2 && bytes[0] == 'P' && bytes[1] == 'K') {
            bytes = unzipFirstSubtitle(bytes);
            if (name.toLowerCase().endsWith(".zip")) name = name.substring(0, name.length() - 4) + ".srt";
        }
        if (bytes.length == 0) throw new ApiException(0, "Downloaded subtitle was empty");
        String safe = safeName(name.isEmpty() ? ("subtitle-" + r.fileId + ".srt") : name);
        File dest = new File(destDir, safe);
        try (FileOutputStream fos = new FileOutputStream(dest)) { fos.write(bytes); }
        return dest;
    }

    /** VAPT: a subtitle is text; anything bigger than this is refused,
     *  both as downloaded and after unzipping (zip-bomb guard). */
    static final int MAX_SUBTITLE_BYTES = 10 * 1024 * 1024;
    /** VAPT: an archive with more entries than this is refused. */
    static final int MAX_ZIP_ENTRIES = 200;

    /** Reads the stream into memory, failing once it passes max bytes. */
    static byte[] readCapped(InputStream in, int max) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384]; int n;
        while ((n = in.read(buf)) > 0) {
            if (out.size() + n > max) throw new ApiException(0, "Subtitle file is too large");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    static byte[] unzipFirstSubtitle(byte[] zip) throws Exception {
        try (ZipInputStream zis = new ZipInputStream(new java.io.ByteArrayInputStream(zip))) {
            ZipEntry e;
            int entries = 0;
            while ((e = zis.getNextEntry()) != null) {
                if (++entries > MAX_ZIP_ENTRIES)
                    throw new ApiException(0, "Subtitle archive has too many files");
                if (e.isDirectory()) continue;
                // Only the bytes are used (the name is rebuilt by
                // safeName), so entry paths like "../x" cannot escape.
                String n = e.getName().toLowerCase(java.util.Locale.US);
                if (n.endsWith(".srt") || n.endsWith(".ass") || n.endsWith(".ssa") || n.endsWith(".vtt")) {
                    return readCapped(zis, MAX_SUBTITLE_BYTES);
                }
            }
        }
        throw new ApiException(0, "No subtitle file inside the downloaded archive");
    }

    static String safeName(String name) {
        String n = name.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (n.isEmpty() || n.equals(".") || n.equals("..")) n = "subtitle.srt";
        if (!n.toLowerCase().matches(".*\\.(srt|ass|ssa|vtt|sub)$")) n += ".srt";
        return n;
    }

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s, "UTF-8");
    }

    /** OpenSubtitles moviehash for a local file (size + 64KB head
     *  and tail as little-endian longs), VLC/VLSub's algorithm. */
    static String movieHash(File f) {
        try {
            long size = f.length();
            if (size < 65536 * 2) return "";
            long hash = size;
            try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
                hash += hashChunk(raf, 0);
                hash += hashChunk(raf, size - 65536);
            }
            return String.format("%016x", hash);
        } catch (Exception e) { return ""; }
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

    /** Clean search query from a filename, VLSub style. */
    static String queryFromTitle(String title) {
        if (title == null) return "";
        String q = title.replaceAll("(?i)\\.(mkv|mp4|avi|mov|webm|ts|m4v)$", "");
        q = q.replaceAll("[._]+", " ");
        q = q.replaceAll("(?i)\\b(1080p|720p|2160p|4k|bluray|web[- ]?dl|webrip|hdrip|x264|x265|hevc|aac|ac3|dts|hdr|remux|proper|repack)\\b", " ");
        return q.replaceAll("\\s+", " ").trim();
    }
}
