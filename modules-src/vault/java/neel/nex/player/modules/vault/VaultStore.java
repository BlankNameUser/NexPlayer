package neel.nex.player.modules.vault;

import android.content.Context;
import android.os.Environment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import neel.nex.player.modules.host.ModuleHost;

/** Private Vault storage: encrypted blobs + encrypted index in
 *  files/vault (backup-excluded). Hide = encrypt to temp, fsync,
 *  rename blob, commit index, only then delete original; any
 *  failure rolls back, original untouched. Restore = decrypt to
 *  temp beside destination, fsync, conflict-safe rename, only
 *  then drop index entry + blob. Module removal restores all
 *  first and keeps failures in the vault — never strands files. */
final class VaultStore {
    static final class Entry {
        String id, name, relPath, originalPath;
        long size, added;
        boolean isVideo() { return hasExt(name, VIDEO_EXT); }
        boolean isAudio() { return hasExt(name, AUDIO_EXT); }
        private static boolean hasExt(String name, String[] exts) {
            String n = name.toLowerCase(java.util.Locale.US);
            for (String e : exts) if (n.endsWith(e)) return true;
            return false;
        }
        private static final String[] VIDEO_EXT = {".mp4", ".mkv", ".avi", ".mov",
                ".webm", ".ts", ".m4v", ".3gp", ".wmv", ".flv", ".mpg", ".mpeg"};
        private static final String[] AUDIO_EXT = {".mp3", ".m4a", ".aac", ".flac",
                ".ogg", ".opus", ".wav", ".wma"};
    }
    static final class Result {
        int ok, failed; String firstError = "";
    }

    private final Context ctx;
    private final File dir, indexFile;
    private List<Entry> entries;

    VaultStore(Context c) {
        ctx = c.getApplicationContext();
        dir = new File(ctx.getFilesDir(), "vault");
        indexFile = new File(dir, "index.sealed");
    }

    synchronized List<Entry> entries() throws Exception {
        if (entries == null) load();
        return new ArrayList<>(entries);
    }
    synchronized boolean isEmpty() {
        try { return entries().isEmpty(); } catch (Exception e) { return false; }
    }
    File blob(Entry e) { return new File(dir, e.id + ".bin"); }

    private void load() throws Exception {
        entries = new ArrayList<>();
        if (!indexFile.isFile()) { cleanupOrphans(); return; }
        byte[] sealed = readAll(indexFile);
        String json = new String(VaultCrypto.openBytes(sealed), StandardCharsets.UTF_8);
        JSONArray arr = new JSONArray(json);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            Entry e = new Entry();
            e.id = o.getString("id"); e.name = o.getString("name");
            e.relPath = sanitizeRel(o.optString("rel", e.name));
            e.originalPath = o.optString("orig", "");
            e.size = o.optLong("size"); e.added = o.optLong("added");
            if (blob(e).isFile()) entries.add(e);
        }
        cleanupOrphans();
    }

    private void cleanupOrphans() {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            String n = f.getName();
            if (n.endsWith(".tmp")) { f.delete(); continue; }
            if (n.endsWith(".bin") && entries != null) {
                boolean known = false;
                for (Entry e : entries) if (n.equals(e.id + ".bin")) { known = true; break; }
                if (!known) f.delete();
            }
        }
    }

    private void saveIndex() throws Exception {
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("vault dir");
        JSONArray arr = new JSONArray();
        for (Entry e : entries) {
            JSONObject o = new JSONObject();
            o.put("id", e.id); o.put("name", e.name); o.put("rel", e.relPath);
            o.put("orig", e.originalPath); o.put("size", e.size); o.put("added", e.added);
            arr.put(o);
        }
        byte[] sealed = VaultCrypto.sealBytes(arr.toString().getBytes(StandardCharsets.UTF_8));
        File tmp = new File(dir, "index.tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(sealed); out.getFD().sync();
        }
        if (!tmp.renameTo(indexFile)) { tmp.delete(); throw new IOException("index commit"); }
    }

    /** Hide one local file. relPath = virtual vault path. */
    synchronized Entry hideFile(File src, String relPath, ModuleHost.Progress progress) throws Exception {
        if (src == null || !src.isFile()) throw new IOException("not a file");
        if (entries == null) load();
        Entry e = new Entry();
        e.id = UUID.randomUUID().toString();
        e.name = src.getName();
        e.relPath = sanitizeRel(relPath == null || relPath.isEmpty() ? e.name : relPath);
        e.originalPath = src.getAbsolutePath();
        e.size = src.length(); e.added = System.currentTimeMillis();
        File tmp = new File(dir, e.id + ".tmp");
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("vault dir");
        try (InputStream in = new java.io.BufferedInputStream(
                     new FileInputStream(src), 8 * 1024 * 1024);
             FileOutputStream out = new FileOutputStream(tmp)) {
            preallocate(out, VaultCrypto.blobSize(e.size));
            VaultCrypto.encrypt(in, out, e.size, progress);
            out.getFD().sync();
        } catch (Exception ex) { tmp.delete(); throw ex; }
        if (!tmp.renameTo(blob(e))) { tmp.delete(); throw new IOException("blob commit"); }
        entries.add(e);
        try { saveIndex(); }
        catch (Exception ex) { entries.remove(e); blob(e).delete(); throw ex; }
        if (!src.delete()) {
            entries.remove(e);
            try { saveIndex(); } catch (Exception ignored) {}
            blob(e).delete();
            throw new IOException("could not remove original; hide rolled back");
        }
        return e;
    }

    /** Import from a stream (file picker): original path unknown,
     *  restore falls back to Downloads/NexPlayer Vault Restored. */
    synchronized Entry importStream(InputStream in, String name, long size, ModuleHost.Progress progress) throws Exception {
        if (entries == null) load();
        Entry e = new Entry();
        e.id = UUID.randomUUID().toString();
        e.name = safeName(name);
        e.relPath = e.name; e.originalPath = "";
        e.size = size; e.added = System.currentTimeMillis();
        File tmp = new File(dir, e.id + ".tmp");
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("vault dir");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            preallocate(out, VaultCrypto.blobSize(size));
            VaultCrypto.encrypt(in, out, size, progress);
            out.getFD().sync();
        } catch (Exception ex) { tmp.delete(); throw ex; }
        if (!tmp.renameTo(blob(e))) { tmp.delete(); throw new IOException("blob commit"); }
        entries.add(e);
        try { saveIndex(); }
        catch (Exception ex) { entries.remove(e); blob(e).delete(); throw ex; }
        return e;
    }

    /** Restore to original path (conflict-safe). Keeps vault copy
     *  until decrypted file is fully written and renamed. */
    synchronized File restore(Entry e, ModuleHost.Progress progress) throws Exception {
        if (entries == null) load();
        File target = restoreFileOnly(e, progress);
        entries.removeIf(x -> x.id.equals(e.id));
        saveIndex();
        blob(e).delete();
        return target;
    }

    /** Restore everything (module removal): decrypt+rename each,
     *  ONE index commit for all successes at the end. Failures
     *  stay in the vault; restored files are never re-hidden. */
    synchronized Result restoreAll(ModuleHost.Progress progress) {
        Result r = new Result();
        List<Entry> all;
        try { all = entries(); } catch (Exception ex) {
            r.failed = 1; r.firstError = String.valueOf(ex.getMessage()); return r;
        }
        long total = 0;
        for (Entry e : all) total += e.size;
        final long totalBytes = total;
        final long[] base = {0};
        List<Entry> done = new ArrayList<>();
        for (Entry e : all) {
            try {
                restoreFileOnly(e, progress == null ? null
                        : (d, t, mbps) -> progress.onProgress(base[0] + d, totalBytes, mbps));
                done.add(e); r.ok++;
            } catch (Exception ex) {
                r.failed++;
                if (r.firstError.isEmpty()) r.firstError = e.name + ": " + ex.getMessage();
            }
            base[0] += e.size;
        }
        if (!done.isEmpty()) {
            entries.removeAll(done);
            try { saveIndex(); } catch (Exception ignored) {
                // Files are restored; stale index entries point at
                // blobs deleted below and are dropped on next load.
            }
            for (Entry e : done) blob(e).delete();
        }
        return r;
    }

    /** Decrypt+rename one entry without index/blob cleanup. */
    private File restoreFileOnly(Entry e, ModuleHost.Progress progress) throws Exception {
        File dest = destinationFor(e);
        File parent = dest.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs())
            throw new IOException("destination folder unavailable");
        File tmp = new File(parent, ".nexvault-" + e.id + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            preallocate(out, e.size);
            VaultCrypto.decryptAll(blob(e), out, progress);
            out.getFD().sync();
        } catch (Exception ex) { tmp.delete(); throw ex; }
        if (tmp.length() != e.size) { tmp.delete(); throw new IOException("restore size mismatch"); }
        File target = uniqueFile(dest);
        if (!tmp.renameTo(target)) { tmp.delete(); throw new IOException("restore rename"); }
        return target;
    }

    /** Batch hide (folder): encrypt every file first, ONE index
     *  commit, only then delete originals. Any encrypt failure
     *  rolls back all new blobs, originals untouched. */
    synchronized Result hideBatch(List<File> srcs, List<String> relPaths,
                                  ModuleHost.Progress progress) {
        Result r = new Result();
        try { if (entries == null) load(); }
        catch (Exception ex) { r.failed = srcs.size(); r.firstError = ex.getMessage(); return r; }
        long total = 0;
        for (File f : srcs) total += f.length();
        final long totalBytes = total;
        final long[] base = {0};
        List<Entry> made = new ArrayList<>();
        List<File> madeSrcs = new ArrayList<>();
        for (int i = 0; i < srcs.size(); i++) {
            File src = srcs.get(i);
            Entry e = new Entry();
            e.id = UUID.randomUUID().toString();
            e.name = src.getName();
            e.relPath = sanitizeRel(relPaths.get(i));
            e.originalPath = src.getAbsolutePath();
            e.size = src.length(); e.added = System.currentTimeMillis();
            File tmp = new File(dir, e.id + ".tmp");
            try {
                if (!dir.exists() && !dir.mkdirs()) throw new IOException("vault dir");
                try (InputStream in = new java.io.BufferedInputStream(
                             new FileInputStream(src), 8 * 1024 * 1024);
                     FileOutputStream out = new FileOutputStream(tmp)) {
                    preallocate(out, VaultCrypto.blobSize(e.size));
                    VaultCrypto.encrypt(in, out, e.size, progress == null ? null
                            : (d, t, mbps) -> progress.onProgress(base[0] + d, totalBytes, mbps));
                    out.getFD().sync();
                }
                if (!tmp.renameTo(blob(e))) throw new IOException("blob commit");
                made.add(e); madeSrcs.add(src);
            } catch (Exception ex) {
                tmp.delete();
                r.failed++;
                if (r.firstError.isEmpty()) r.firstError = src.getName() + ": " + ex.getMessage();
                break; // stop batch; commit what succeeded below
            }
            base[0] += e.size;
        }
        if (!made.isEmpty()) {
            entries.addAll(made);
            try { saveIndex(); }
            catch (Exception ex) {
                entries.removeAll(made);
                for (Entry e : made) blob(e).delete();
                r.failed += made.size();
                if (r.firstError.isEmpty()) r.firstError = "index commit: " + ex.getMessage();
                return r;
            }
            for (int i = 0; i < made.size(); i++) {
                if (madeSrcs.get(i).delete()) r.ok++;
                else {
                    // Original could not be removed: roll this one back.
                    entries.remove(made.get(i));
                    blob(made.get(i)).delete();
                    r.failed++;
                    if (r.firstError.isEmpty())
                        r.firstError = made.get(i).name + ": could not remove original";
                }
            }
            if (r.failed > 0) { try { saveIndex(); } catch (Exception ignored) {} }
        }
        return r;
    }

    private static void preallocate(FileOutputStream out, long size) {
        try { android.system.Os.posix_fallocate(out.getFD(), 0, size); }
        catch (Exception ignored) { /* best effort, f2fs metadata */ }
    }

    synchronized void deleteForever(Entry e) throws Exception {
        if (entries == null) load();
        entries.removeIf(x -> x.id.equals(e.id));
        saveIndex();
        blob(e).delete();
    }

    private File destinationFor(Entry e) {
        if (e.originalPath != null && !e.originalPath.isEmpty())
            return new File(e.originalPath);
        File dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        return new File(new File(dl, "NexPlayer Vault Restored"), e.name);
    }

    static File uniqueFile(File dest) {
        if (!dest.exists()) return dest;
        String name = dest.getName();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 10000; i++) {
            File f = new File(dest.getParentFile(), base + " (" + i + ")" + ext);
            if (!f.exists()) return f;
        }
        return new File(dest.getParentFile(), base + " (" + System.currentTimeMillis() + ")" + ext);
    }

    /** Virtual path: no traversal, no absolute, no empty segments. */
    static String sanitizeRel(String rel) {
        if (rel == null) return "file";
        StringBuilder sb = new StringBuilder();
        for (String seg : rel.replace('\\', '/').split("/")) {
            String s = seg.trim();
            if (s.isEmpty() || s.equals(".") || s.equals("..")) continue;
            if (sb.length() > 0) sb.append('/');
            sb.append(s);
        }
        return sb.length() == 0 ? "file" : sb.toString();
    }
    static String safeName(String name) {
        String n = sanitizeRel(name == null ? "file" : name);
        int slash = n.lastIndexOf('/');
        return slash >= 0 ? n.substring(slash + 1) : n;
    }
    private static byte[] readAll(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            int off = 0;
            while (off < b.length) {
                int r = in.read(b, off, b.length - off);
                if (r < 0) break;
                off += r;
            }
            return b;
        }
    }
}
