package neel.nex.player;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import jcifs.smb.SmbFile;

/**
 * v2.5-phone: walk a folder tree — local (File) or SMB (JCIFS
 * SmbFile) — for folder delete and folder copy. One shared walk so
 * delete and copy agree on what "everything inside" means.
 *
 * Entries are every descendant (files AND subfolders), NOT the root
 * itself. rel is the path relative to the tree root, "/"-separated
 * ("Sub/Ep 01.mkv"). Local names come from File.getName(); SMB
 * names come from SmbFile.getName(), URL-decoded (JCIFS returns
 * them percent-encoded — see SmbClient.mergeApkEntries, which
 * decodes the same way). URIs are full: absolute paths locally,
 * credential-stripped smb:// URLs for SMB.
 *
 * A folder that cannot be listed at all throws — the caller must
 * fail honestly instead of deleting or copying half a folder blind.
 */
public final class FolderTree {

    /** One entry inside a folder tree. */
    public static final class Entry {
        public final String uri;   // full source uri (path or smb://)
        public final String rel;   // path relative to the tree root
        public final String name;  // leaf name (decoded)
        public final boolean isDir;
        public final long size;    // 0 for dirs
        /** v3.4: this entry (or a folder above it) has a name that is
         *  not safe to use as a local/SMB path segment — see
         *  isSafeName. Copy refuses it; delete works on the uri and
         *  ignores this. */
        public final boolean unsafeName;
        Entry(String uri, String rel, String name, boolean isDir, long size) {
            this(uri, rel, name, isDir, size, false);
        }
        Entry(String uri, String rel, String name, boolean isDir, long size, boolean unsafeName) {
            this.uri = uri; this.rel = rel; this.name = name;
            this.isDir = isDir; this.size = size; this.unsafeName = unsafeName;
        }
    }

    /** v3.4: a single file/folder name that is safe to append to a
     *  destination path. Names come from the SMB server and are
     *  decoded, so a server can send "..%2F..%2Fx" = "../../x" —
     *  which would climb out of the folder the user chose. Rejects
     *  empty, ".", "..", and anything holding a path separator or a
     *  NUL. */
    public static boolean isSafeName(String name) {
        if (name == null || name.isEmpty()) return false;
        if (name.equals(".") || name.equals("..")) return false;
        if (SecUtil.hasBidiControls(name)) return false;
        if (name.indexOf('/') >= 0 || name.indexOf('\\') >= 0
                || name.indexOf('\0') >= 0) return false;
        // A still-encoded name ("%2e%2e", "a%2fb") is refused too:
        // some layer downstream might decode it into navigation.
        // (Destination joining re-encodes '%' anyway — defence in
        // depth, and such a name is never a real media file.)
        String decoded = decodeName(name);
        return !decoded.equals(".") && !decoded.equals("..")
                && decoded.indexOf('/') < 0 && decoded.indexOf('\\') < 0;
    }

    /** v3.4: a relative path ("a/b/c.mkv") whose every segment is a
     *  safe name. */
    public static boolean isSafeRel(String rel) {
        if (rel == null || rel.isEmpty()) return false;
        for (String seg : rel.split("/", -1)) if (!isSafeName(seg)) return false;
        return true;
    }

    private FolderTree() {}

    /** All descendants of a local folder, depth-first (a directory
     *  is listed before its own contents, so parents come before
     *  children — the order copy needs; delete re-sorts deepest
     *  first). */
    public static List<Entry> walkLocal(File root) throws Exception {
        List<Entry> out = new ArrayList<>();
        walkLocalInto(root, root.getCanonicalPath(), "", out);
        return out;
    }

    private static void walkLocalInto(File dir, String dirCanonical, String relPrefix,
                                      List<Entry> out) throws Exception {
        File[] children = dir.listFiles();
        if (children == null) {
            throw new java.io.IOException(
                    "Could not list the contents of “" + dir.getName() + "”.");
        }
        for (File f : children) {
            String rel = relPrefix.isEmpty() ? f.getName() : relPrefix + "/" + f.getName();
            if (f.isDirectory()) {
                // v3.4: a symlink to a folder is NOT walked into — a
                // delete would otherwise empty the folder it points
                // at, and a link loop would recurse until a crash. It
                // is listed as a plain entry: delete removes only the
                // link itself.
                String expected = dirCanonical + File.separator + f.getName();
                String canonical = f.getCanonicalPath();
                if (!canonical.equals(expected)) {
                    out.add(new Entry(f.getAbsolutePath(), rel, f.getName(), false, 0));
                    continue;
                }
                out.add(new Entry(f.getAbsolutePath(), rel, f.getName(), true, 0));
                walkLocalInto(f, canonical, rel, out);
            } else {
                out.add(new Entry(f.getAbsolutePath(), rel, f.getName(), false, f.length()));
            }
        }
    }

    /** All descendants of an SMB folder, depth-first, same order as
     *  walkLocal. Credentials travel in the CIFSContext (openFile),
     *  never in the returned URIs. */
    public static List<Entry> walkSmb(SmbClient smb, String rootUri,
                                      String user, String pass) throws Exception {
        List<Entry> out = new ArrayList<>();
        SmbFile root = smb.openFile(ensureTrailingSlash(rootUri), user, pass);
        walkSmbInto(smb, root, "", false, out);
        return out;
    }

    private static void walkSmbInto(SmbClient smb, SmbFile dir, String relPrefix,
                                    boolean parentUnsafe, List<Entry> out) throws Exception {
        SmbFile[] children = dir.listFiles();
        if (children == null) {
            throw new java.io.IOException(
                    "Could not list the contents of “" + dir.getName() + "”.");
        }
        for (SmbFile f : children) {
            String raw = f.getName();
            if (raw == null) continue;
            String name = decodeName(raw);
            if (name.equals(".") || name.equals("..") || name.isEmpty()) continue;
            boolean unsafe = parentUnsafe || !isSafeName(name);
            String rel = relPrefix.isEmpty() ? name : relPrefix + "/" + name;
            String uri;
            try { uri = SmbClient.stripCredentials(f.getURL().toString()); }
            catch (Exception e) { uri = ensureTrailingSlash(dir.getPath()) + raw; }
            if (f.isDirectory()) {
                out.add(new Entry(uri, rel, name, true, 0, unsafe));
                walkSmbInto(smb, f, rel, unsafe, out);
            } else {
                long len = 0;
                try { len = f.length(); } catch (Exception ignored) {}
                out.add(new Entry(uri, rel, name, false, len, unsafe));
            }
        }
    }

    /** JCIFS returns names percent-encoded, with a trailing "/" on
     *  directories — decode both away (same as mergeApkEntries). */
    private static String decodeName(String raw) {
        String n = raw.endsWith("/") ? raw.substring(0, raw.length() - 1) : raw;
        try { return java.net.URLDecoder.decode(n.replace("+", "%2B"), "UTF-8"); } catch (Exception e) { return n; }
    }

    private static String ensureTrailingSlash(String u) {
        return u.endsWith("/") ? u : u + "/";
    }

    /** Depth of a rel path ("a/b/c" = 3) — delete order is deepest
     *  first, so a directory is always empty when its own delete is
     *  attempted. */
    public static int depth(String rel) {
        if (rel == null || rel.isEmpty()) return 0;
        int d = 1;
        for (int i = 0; i < rel.length(); i++) if (rel.charAt(i) == '/') d++;
        return d;
    }

    /** Total bytes of the files in a walk (dirs are 0). */
    public static long totalBytes(List<Entry> entries) {
        long total = 0;
        for (Entry e : entries) if (!e.isDir) total += e.size;
        return total;
    }
}
