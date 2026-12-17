package neel.nex.player.modules.subtitles;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** OpenSubtitles REST client (VLSub flow): search by moviehash (local
 *  files) and query, language filter, POST /download for a link, fetch
 *  the file. The user supplies their own API key; an optional login
 *  raises the quota. HTTPS only. All calls block: run off the UI thread. */
final class OpenSubtitlesClient {
    private static final String BASE = "https://api.opensubtitles.com/api/v1";
    private static final String UA = "NexPlayer Subtitles v1.0.0";

    /** Where the key, login and token live (sealed by the module). */
    interface Secrets {
        String apiKey();
        String username();
        String password();
        String token();
        void saveToken(String t);
        void clearToken();
    }

    static final class Result {
        long fileId;
        String fileName = "", language = "", release = "", title = "";
        int year = 0, downloads = 0;
        double rating = 0;
        boolean hashMatch = false;

        String label() {
            StringBuilder b = new StringBuilder();
            b.append(language.toUpperCase(Locale.ROOT)).append("  ");
            b.append(release.isEmpty() ? fileName : release);
            if (hashMatch) b.append("  \u2713 exact match");
            if (downloads > 0) b.append("\n").append(downloads).append(" downloads");
            if (rating > 0) b.append(" \u00b7 \u2605 ").append(rating);
            return b.toString();
        }
    }

    static final class ApiException extends Exception {
        final int code;
        ApiException(int code, String message) { super(message); this.code = code; }
    }

    private final Secrets secrets;

    OpenSubtitlesClient(Secrets secrets) { this.secrets = secrets; }

    /** OpenSubtitles keys are letters and digits; anything else (a
     *  space or a non-breaking space pasted from a web page) would make
     *  the HTTP client throw on the header. */
    static boolean validKey(String key) {
        return key != null && key.matches("[A-Za-z0-9]+");
    }

    /** A saved login with no token yet: log in first so the higher
     *  quota applies (an anonymous-enabled key never answers 401). */
    boolean shouldLoginFirst() {
        return !secrets.username().isEmpty() && !secrets.password().isEmpty()
                && secrets.token().isEmpty();
    }

    /** Readable message for a failed HTTP answer. */
    static ApiException errorFor(int code, String body) {
        String msg = body == null ? "" : body;
        try { msg = new JSONObject(msg).optString("message", msg); } catch (Exception ignored) {}
        if (code == 401 || code == 403)
            msg = "API key rejected (" + code + "). Check the key in the module's settings.";
        else if (code == 429)
            msg = "Daily download or search quota reached. A login in the module's settings raises it.";
        return new ApiException(code, msg.trim().isEmpty() ? "HTTP " + code : msg);
    }

    private HttpURLConnection open(String path, String method) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(BASE + path).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("Api-Key", secrets.apiKey());
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "application/json");
        String token = secrets.token();
        if (!token.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + token);
        return c;
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void writeJson(HttpURLConnection c, JSONObject body) throws IOException {
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        try (OutputStream os = c.getOutputStream()) {
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    private JSONObject request(String path, String method, JSONObject body, boolean mayRelogin)
            throws ApiException {
        if (secrets.apiKey().isEmpty())
            throw new ApiException(0, "No API key saved. Add one in the module's settings.");
        if (!validKey(secrets.apiKey()))
            throw new ApiException(0, "The saved API key has characters that aren't allowed. Paste it again in the module's settings.");
        try {
            HttpURLConnection c = open(path, method);
            if (body != null) writeJson(c, body);
            int code = c.getResponseCode();
            InputStream in = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
            String text = in == null ? "" : readAll(in);
            // 401: token expired. 429: quota; a login (if saved) raises it.
            if ((code == 401 || code == 429) && mayRelogin && !secrets.username().isEmpty()
                    && !secrets.password().isEmpty()) {
                secrets.clearToken();
                login();
                return request(path, method, body, false);
            }
            if (code < 200 || code >= 300) throw errorFor(code, text);
            return text.isEmpty() ? new JSONObject() : new JSONObject(text);
        } catch (IOException e) {
            throw new ApiException(0, "No connection to OpenSubtitles");
        } catch (org.json.JSONException e) {
            throw new ApiException(0, "OpenSubtitles sent an unexpected answer");
        } catch (RuntimeException e) {
            throw new ApiException(0, "OpenSubtitles request failed");
        }
    }

    /** Logs in when a username and password are saved; keeps the token. */
    void login() throws ApiException {
        if (secrets.username().isEmpty() || secrets.password().isEmpty()) return;
        try {
            JSONObject body = new JSONObject();
            body.put("username", secrets.username());
            body.put("password", secrets.password());
            HttpURLConnection c = open("/login", "POST");
            writeJson(c, body);
            int code = c.getResponseCode();
            InputStream in = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
            String text = in == null ? "" : readAll(in);
            if (code < 200 || code >= 300)
                throw new ApiException(code, "OpenSubtitles login failed (" + code + "). Check the username and password.");
            secrets.saveToken(new JSONObject(text).optString("token"));
        } catch (IOException e) {
            throw new ApiException(0, "No connection to OpenSubtitles");
        } catch (org.json.JSONException e) {
            throw new ApiException(0, "OpenSubtitles sent an unexpected answer");
        } catch (RuntimeException e) {
            throw new ApiException(0, "OpenSubtitles login failed");
        }
    }

    List<Result> search(String query, String language, String movieHash) throws ApiException {
        StringBuilder p = new StringBuilder("/subtitles?");
        List<String> parts = new ArrayList<>();
        if (movieHash != null && !movieHash.isEmpty()) parts.add("moviehash=" + enc(movieHash));
        if (query != null && !query.trim().isEmpty()) parts.add("query=" + enc(query.trim()));
        if (language != null && !language.isEmpty()) parts.add("languages=" + enc(language));
        p.append(String.join("&", parts));
        JSONObject root = request(p.toString(), "GET", null, true);
        List<Result> out = new ArrayList<>();
        JSONArray data = root.optJSONArray("data");
        if (data == null) return out;
        for (int i = 0; i < data.length() && out.size() < 50; i++) {
            JSONObject item = data.optJSONObject(i);
            JSONObject attrs = item == null ? null : item.optJSONObject("attributes");
            if (attrs == null) continue;
            JSONArray files = attrs.optJSONArray("files");
            if (files == null || files.length() == 0) continue;
            JSONObject f = files.optJSONObject(0);
            if (f == null) continue;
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

    /** Downloads one result into destDir; returns the subtitle file. */
    File download(Result r, File destDir) throws ApiException {
        if (shouldLoginFirst()) login();
        JSONObject body = new JSONObject();
        try { body.put("file_id", r.fileId); }
        catch (org.json.JSONException e) { throw new ApiException(0, "Bad subtitle id"); }
        JSONObject resp = request("/download", "POST", body, true);
        String link = resp.optString("link");
        String name = resp.optString("file_name", r.fileName);
        if (link.isEmpty()) throw new ApiException(0, "No download link returned (quota?)");
        try {
            URL url = new URL(link);
            // The link comes from the server: HTTPS only.
            if (!"https".equalsIgnoreCase(url.getProtocol()))
                throw new ApiException(0, "Refused a non-HTTPS subtitle link");
            HttpURLConnection c = (HttpURLConnection) url.openConnection();
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(15000);
            c.setReadTimeout(60000);
            c.setRequestProperty("User-Agent", UA);
            int code = c.getResponseCode();
            // A redirect to plain HTTP would land here as a non-HTTPS URL.
            if (!"https".equalsIgnoreCase(c.getURL().getProtocol()))
                throw new ApiException(0, "Refused a non-HTTPS subtitle link");
            if (code < 200 || code >= 300)
                throw new ApiException(code, "Subtitle download failed (HTTP " + code + ")");
            if (c.getContentLengthLong() > SubtitleText.MAX_BYTES)
                throw new ApiException(0, "Subtitle file is too large");
            byte[] bytes;
            try (InputStream in = c.getInputStream()) {
                bytes = SubtitleText.readCapped(in, SubtitleText.MAX_BYTES);
            }
            if (bytes.length > 2 && bytes[0] == 'P' && bytes[1] == 'K') {
                bytes = SubtitleText.unzipFirstSubtitle(bytes);
                if (name.toLowerCase(Locale.ROOT).endsWith(".zip"))
                    name = name.substring(0, name.length() - 4) + ".srt";
            }
            if (bytes.length == 0) throw new ApiException(0, "Downloaded subtitle was empty");
            if (!destDir.isDirectory() && !destDir.mkdirs())
                throw new ApiException(0, "Could not create the subtitle folder");
            File dest = new File(destDir, SubtitleText.safeName(
                    name.isEmpty() ? "subtitle-" + r.fileId + ".srt" : name));
            try (FileOutputStream fos = new FileOutputStream(dest)) { fos.write(bytes); }
            return dest;
        } catch (IOException e) {
            throw new ApiException(0, "No connection to OpenSubtitles");
        } catch (RuntimeException e) {
            throw new ApiException(0, "Subtitle download failed");
        }
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); }
        catch (java.io.UnsupportedEncodingException e) { throw new IllegalStateException(e); }
    }
}
