package neel.nex.player;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Locale;

/** Deterministic URI resolution before libVLC sees a cast
 *  source (docs/CAST_HARD_PLAN.md §6, amended 5.4.8):
 *  - content:// -> the REAL file path when one is readable
 *    (MediaStore DATA column, as VLC Android's
 *    MediaUtils.getContentMediaUri does, or an external-
 *    storage/downloads document id), else a copy in the app
 *    cache under the picked file's real name, cast as that
 *    file path and deleted on stop/error/end/new load.
 *    Never an fd: device evidence on 5.4.7 — Media(fd) gave
 *    the TV an "fd://118" title and a blank picture, because
 *    the sout chromecast chain gets no filename/extension
 *    from an fd MRL. A named file path is what VLC Android
 *    ends up casting for picked media it can resolve, and
 *    the cache copy is the same shape when it cannot.
 *  - file:// / plain path -> verified readable, path passed.
 *  - smb:// -> SmbHostResolver.toVlc (known name -> IP, cache
 *    only); userinfo (saved login) is kept for libVLC and
 *    never logged — errors carry the scheme only.
 *  - http(s)://, ftp:// -> passed through unchanged.
 *  - anything else -> E_URI_UNSUPPORTED naming the scheme.
 *  Call off the main thread (queries + copy can block). */
final class CastUriResolver {
    private CastUriResolver() {}

    enum Kind { CONTENT, FILE_PATH, NETWORK, UNSUPPORTED }

    static final class Resolved {
        /** Path or URI string for Media(libVLC, Uri). Always
         *  a named file/URI — never fd://. */
        final String libVlcUri;
        /** Cache copy to delete on close; null unless the
         *  content source had no readable real path. */
        final File cacheFile;
        final String scheme;
        final Kind kind;
        /** Picked file's display name when known (title
         *  fallback), else "". */
        final String displayName;

        Resolved(String libVlcUri, File cacheFile, String scheme,
                 Kind kind, String displayName) {
            this.libVlcUri = libVlcUri;
            this.cacheFile = cacheFile;
            this.scheme = scheme;
            this.kind = kind;
            this.displayName = displayName == null
                    ? "" : displayName;
        }

        boolean isNetwork() { return kind == Kind.NETWORK; }

        /** Slave URI for a subtitle: the resolved path/URI
         *  itself (a content sidecar resolves the same way,
         *  real path or named cache copy). */
        String slaveUri() { return libVlcUri; }

        /** Delete the cache copy (stop/error/end/new load).
         *  Real paths and network URIs own nothing. */
        void close() {
            if (cacheFile == null) return;
            try { cacheFile.delete(); } catch (Exception ignored) {}
            try {
                File dir = cacheFile.getParentFile();
                if (dir != null) dir.delete(); // only if empty
            } catch (Exception ignored) {}
        }
    }

    /** Pure classification, unit-tested without Android. */
    static Kind classify(String uri) {
        String scheme = CastError.schemeOf(uri == null
                ? "" : uri.trim());
        switch (scheme) {
            case "content": return Kind.CONTENT;
            case "file": return Kind.FILE_PATH;
            case "smb": case "http": case "https": case "ftp":
                return Kind.NETWORK;
            case "":
                // A plain absolute path is a local file.
                return uri != null && uri.trim().startsWith("/")
                        ? Kind.FILE_PATH : Kind.UNSUPPORTED;
            default:
                return Kind.UNSUPPORTED;
        }
    }

    static Resolved resolve(Context context, String uri)
            throws CastError {
        return resolve(context, uri, "");
    }

    static Resolved resolve(Context context, String uri,
                            String titleHint) throws CastError {
        String u = uri == null ? "" : uri.trim();
        String scheme = CastError.schemeOf(u);
        switch (classify(u)) {
            case CONTENT:
                return resolveContent(context, Uri.parse(u),
                        titleHint);
            case FILE_PATH: {
                String path = filePathOf(u);
                if (path == null || !new File(path).canRead())
                    throw new CastError(
                            CastError.Code.E_URI_UNREADABLE,
                            "scheme=file");
                return new Resolved(path, null, "file",
                        Kind.FILE_PATH, new File(path).getName());
            }
            case NETWORK: {
                String out = "smb".equals(scheme)
                        ? SmbHostResolver.toVlc(u) : u;
                return new Resolved(out, null, scheme,
                        Kind.NETWORK, "");
            }
            default:
                throw new CastError(
                        CastError.Code.E_URI_UNSUPPORTED,
                        scheme.isEmpty() ? "no scheme"
                                : "scheme=" + scheme);
        }
    }

    /** content:// in the order VLC Android resolves picked
     *  media, with the cache copy as the deterministic last
     *  step instead of VLC's fd fallback (see class note). */
    private static Resolved resolveContent(Context context,
            Uri uri, String titleHint) throws CastError {
        String displayName = queryColumn(context, uri,
                OpenableColumns.DISPLAY_NAME);
        String real = realPathOf(context, uri);
        if (real != null) {
            File f = new File(real);
            if (f.isFile() && f.canRead())
                return new Resolved(real, null, "content",
                        Kind.CONTENT,
                        displayName.isEmpty()
                                ? f.getName() : displayName);
        }
        String mime = null;
        try {
            mime = context.getContentResolver().getType(uri);
        } catch (Exception ignored) {}
        String name = cacheFileName(displayName, mime, titleHint);
        File copy = copyToCache(context, uri, name);
        return new Resolved(copy.getAbsolutePath(), copy,
                "content", Kind.CONTENT,
                displayName.isEmpty() ? name : displayName);
    }

    /** A readable real path for a content URI, or null.
     *  MediaStore DATA first (VLC's getContentMediaUri),
     *  then document-id shapes. The caller verifies the
     *  file exists and is readable — a returned path under
     *  scoped storage may still be unreadable, and then the
     *  cache copy takes over. */
    private static String realPathOf(Context context, Uri uri) {
        String data = queryColumn(context, uri,
                MediaStore.MediaColumns.DATA);
        if (!data.isEmpty()) return data;
        try {
            String authority = uri.getAuthority();
            if (authority != null
                    && DocumentsContract.isDocumentUri(
                            context, uri))
                return documentPath(authority,
                        DocumentsContract.getDocumentId(uri));
        } catch (Exception ignored) {}
        return null;
    }

    /** Pure document-id -> path for the providers whose ids
     *  carry a path; null for ids that do not (media ids,
     *  msf: downloads — the DATA query covers those). */
    static String documentPath(String authority, String docId) {
        if (authority == null || docId == null) return null;
        if ("com.android.externalstorage.documents"
                .equals(authority)) {
            int colon = docId.indexOf(':');
            if (colon < 0) return null;
            String volume = docId.substring(0, colon);
            String rest = docId.substring(colon + 1);
            String base = "primary".equalsIgnoreCase(volume)
                    ? "/storage/emulated/0"
                    : "/storage/" + volume;
            return rest.isEmpty() ? base : base + "/" + rest;
        }
        if ("com.android.providers.downloads.documents"
                .equals(authority)
                && docId.startsWith("raw:"))
            return docId.substring("raw:".length());
        return null;
    }

    private static String queryColumn(Context context, Uri uri,
                                      String column) {
        Cursor c = null;
        try {
            c = context.getContentResolver().query(uri,
                    new String[]{column}, null, null, null);
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(column);
                if (i >= 0) {
                    String v = c.getString(i);
                    if (v != null) return v.trim();
                }
            }
        } catch (Exception ignored) {
            // Provider without that column: not an error,
            // the next resolution step decides.
        } finally {
            if (c != null) try { c.close(); }
            catch (Exception ignored) {}
        }
        return "";
    }

    /** Copy the picked file into cacheDir/cast/<unique>/ under
     *  its real name. Deleted by Resolved.close(). A failed
     *  or empty copy is E_URI_UNREADABLE, partial file gone. */
    private static File copyToCache(Context context, Uri uri,
                                    String name) throws CastError {
        File root = new File(context.getCacheDir(), "cast");
        sweepOldCopies(root);
        File dir = new File(root, "c" + System.nanoTime());
        File out = new File(dir, name);
        InputStream in = null;
        FileOutputStream fos = null;
        try {
            if (!dir.mkdirs() && !dir.isDirectory())
                throw new java.io.IOException("no cache dir");
            in = context.getContentResolver()
                    .openInputStream(uri);
            if (in == null)
                throw new java.io.IOException("no stream");
            fos = new FileOutputStream(out);
            byte[] buf = new byte[256 * 1024];
            long total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                fos.write(buf, 0, n);
                total += n;
            }
            fos.flush();
            if (total == 0)
                throw new java.io.IOException("empty");
            return out;
        } catch (Exception e) {
            try { out.delete(); } catch (Exception ignored) {}
            try { dir.delete(); } catch (Exception ignored) {}
            throw new CastError(
                    CastError.Code.E_URI_UNREADABLE,
                    "scheme=content");
        } finally {
            if (in != null) try { in.close(); }
            catch (Exception ignored) {}
            if (fos != null) try { fos.close(); }
            catch (Exception ignored) {}
        }
    }

    /** Crash leftovers only: copies older than a day. The
     *  live copy is always younger and owned by close(). */
    private static void sweepOldCopies(File root) {
        try {
            File[] kids = root.listFiles();
            if (kids == null) return;
            long cutoff = System.currentTimeMillis()
                    - 24L * 60 * 60 * 1000;
            for (File kid : kids) {
                if (kid.lastModified() >= cutoff) continue;
                File[] inner = kid.listFiles();
                if (inner != null)
                    for (File f : inner) f.delete();
                kid.delete();
            }
        } catch (Exception ignored) {}
    }

    /** Safe cache filename keeping the real name + extension
     *  (the extension is what lets libVLC/sout name the
     *  stream for the receiver). Falls back to the title
     *  hint, then "cast", and adds an extension from the
     *  MIME type when the name has none. Pure, tested. */
    static String cacheFileName(String displayName, String mime,
                                String titleHint) {
        String name = sanitizeName(displayName);
        if (name.isEmpty()) name = sanitizeName(titleHint);
        if (name.isEmpty()) name = "cast";
        if (!hasExtension(name)) {
            String ext = extensionForMime(mime);
            if (!ext.isEmpty()) name = name + ext;
        }
        return name;
    }

    private static String sanitizeName(String s) {
        if (s == null) return "";
        String name = s.trim();
        int slash = Math.max(name.lastIndexOf('/'),
                name.lastIndexOf('\\'));
        if (slash >= 0) name = name.substring(slash + 1);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            out.append(c < 0x20 || c == 0x7f ? '_' : c);
        }
        name = out.toString().trim();
        while (name.startsWith(".")) name = name.substring(1);
        if (name.length() > 120) {
            int dot = name.lastIndexOf('.');
            String ext = dot > 0 && name.length() - dot <= 10
                    ? name.substring(dot) : "";
            name = name.substring(0, 120 - ext.length()) + ext;
        }
        return name;
    }

    private static boolean hasExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 && dot < name.length() - 1
                && name.length() - dot <= 10;
    }

    private static String extensionForMime(String mime) {
        if (mime == null) return "";
        switch (mime.toLowerCase(Locale.ROOT).trim()) {
            case "video/mp4": return ".mp4";
            case "video/x-matroska": return ".mkv";
            case "video/webm": return ".webm";
            case "video/quicktime": return ".mov";
            case "video/x-msvideo": return ".avi";
            case "video/mp2t": return ".ts";
            case "video/3gpp": return ".3gp";
            case "audio/mpeg": return ".mp3";
            case "audio/mp4": case "audio/x-m4a": return ".m4a";
            case "audio/flac": case "audio/x-flac": return ".flac";
            case "audio/ogg": return ".ogg";
            case "text/vtt": return ".vtt";
            default: return "";
        }
    }

    /** file:///sdcard/a%20b.mp4 -> /sdcard/a b.mp4; a plain
     *  path passes through. Null when not a local file URI. */
    static String filePathOf(String uri) {
        if (uri == null) return null;
        String u = uri.trim();
        if (u.startsWith("/")) return u;
        String lower = u.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("file:")) return null;
        String rest = u.substring("file:".length());
        if (rest.startsWith("//")) {
            // file://host/path: only empty/localhost is local.
            int slash = rest.indexOf('/', 2);
            if (slash < 0) return null;
            String host = rest.substring(2, slash);
            if (!host.isEmpty()
                    && !"localhost".equalsIgnoreCase(host))
                return null;
            rest = rest.substring(slash);
        }
        int q = rest.indexOf('?');
        if (q >= 0) rest = rest.substring(0, q);
        int hash = rest.indexOf('#');
        if (hash >= 0) rest = rest.substring(0, hash);
        return percentDecode(rest);
    }

    private static String percentDecode(String s) {
        if (s.indexOf('%') < 0) return s;
        StringBuilder out = new StringBuilder(s.length());
        java.io.ByteArrayOutputStream bytes =
                new java.io.ByteArrayOutputStream();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()) {
                int hi = Character.digit(s.charAt(i + 1), 16);
                int lo = Character.digit(s.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    bytes.write(hi * 16 + lo);
                    i += 2;
                    continue;
                }
            }
            if (bytes.size() > 0) {
                out.append(new String(bytes.toByteArray(),
                        java.nio.charset.StandardCharsets.UTF_8));
                bytes.reset();
            }
            out.append(c);
        }
        if (bytes.size() > 0)
            out.append(new String(bytes.toByteArray(),
                    java.nio.charset.StandardCharsets.UTF_8));
        return out.toString();
    }
}
