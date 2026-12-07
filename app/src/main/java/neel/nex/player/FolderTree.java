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
        Entry(String uri, String rel, String name, boolean isDir, long size) {
            this.uri = uri; this.rel = rel; this.name = name;
            this.isDir = isDir; this.size = size;
        }
    }

    private FolderTree() {}

    /** All descendants of a local folder, depth-first (a directory
     *  is listed before its own contents, so parents come before
     *  children — the order copy needs; delete re-sorts deepest
     *  first). */
    public static List<Entry> walkLocal(File root) throws Exception {
        List<Entry> out = new ArrayList<>();
        walkLocalInto(root, "", out);
        return out;
    }

    private static void walkLocalInto(File dir, String relPrefix,
                                      List<Entry> out) throws Exception {
        File[] children = dir.listFiles();
        if (children == null) {
            throw new java.io.IOException(
                    "Could not list the contents of “" + dir.getName() + "”.");
        }
        for (File f : children) {
            String rel = relPrefix.isEmpty() ? f.getName() : relPrefix + "/" + f.getName();
            if (f.isDirectory()) {
                out.add(new Entry(f.getAbsolutePath(), rel, f.getName(), true, 0));
                walkLocalInto(f, rel, out);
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
        walkSmbInto(smb, root, "", out);
        return out;
    }

    private static void walkSmbInto(SmbClient smb, SmbFile dir, String relPrefix,
                                    List<Entry> out) throws Exception {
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
            String rel = relPrefix.isEmpty() ? name : relPrefix + "/" + name;
            String uri;
            try { uri = SmbClient.stripCredentials(f.getURL().toString()); }
            catch (Exception e) { uri = ensureTrailingSlash(dir.getPath()) + raw; }
            if (f.isDirectory()) {
                out.add(new Entry(uri, rel, name, true, 0));
                walkSmbInto(smb, f, rel, out);
            } else {
                long len = 0;
                try { len = f.length(); } catch (Exception ignored) {}
                out.add(new Entry(uri, rel, name, false, len));
            }
        }
    }

    /** JCIFS returns names percent-encoded, with a trailing "/" on
     *  directories — decode both away (same as mergeApkEntries). */
    private static String decodeName(String raw) {
        String n = raw.endsWith("/") ? raw.substring(0, raw.length() - 1) : raw;
        try { return java.net.URLDecoder.decode(n, "UTF-8"); } catch (Exception e) { return n; }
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
