package neel.nex.player.modules.subtitles;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Downloaded subtitles, keyed by video (SubtitleText.videoKey), stored
 *  as JSON in the module's folder. One entry per video is "selected":
 *  the one auto re-attach uses. Entries whose file is gone drop out. */
final class SubtitleIndex {

    static final class Entry {
        String videoKey = "", title = "", fileName = "", path = "", language = "", release = "";
        long downloadedAt = 0;
        boolean selected = false;
    }

    private final File file;

    SubtitleIndex(File file) { this.file = file; }

    synchronized List<Entry> all() {
        List<Entry> out = new ArrayList<>();
        for (Entry e : read()) if (new File(e.path).isFile()) out.add(e);
        return out;
    }

    synchronized List<Entry> forVideo(String key) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : all()) if (e.videoKey.equals(key)) out.add(e);
        return out;
    }

    /** The selected, still-present subtitle for this video, or null. */
    synchronized Entry chosen(String key) {
        for (Entry e : forVideo(key)) if (e.selected) return e;
        return null;
    }

    /** Adds (or refreshes) a download and makes it the chosen one. */
    synchronized void add(Entry n) {
        List<Entry> list = all();
        Entry found = null;
        for (Entry e : list) {
            if (e.videoKey.equals(n.videoKey)) e.selected = false;
            if (e.path.equals(n.path)) found = e;
        }
        if (found == null) { found = new Entry(); list.add(found); }
        found.videoKey = n.videoKey; found.title = n.title; found.fileName = n.fileName;
        found.path = n.path; found.language = n.language; found.release = n.release;
        found.downloadedAt = System.currentTimeMillis();
        found.selected = true;
        write(list);
    }

    /** Makes this download the chosen one for its video. */
    synchronized void select(Entry pick) {
        List<Entry> list = all();
        for (Entry e : list)
            if (e.videoKey.equals(pick.videoKey)) e.selected = e.path.equals(pick.path);
        write(list);
    }

    /** Deletes these files and their entries; returns files deleted. */
    synchronized int delete(List<Entry> victims) {
        List<Entry> list = all();
        int n = 0;
        for (Entry v : victims) {
            if (new File(v.path).delete()) n++;
            list.removeIf(e -> e.path.equals(v.path));
        }
        write(list);
        return n;
    }

    /** Deletes every download and the folder they live in. */
    synchronized int cleanAll(File downloadsRoot) {
        int n = delete(all());
        deleteTree(downloadsRoot);
        write(new ArrayList<>());
        return n;
    }

    synchronized long totalBytes() {
        long t = 0;
        for (Entry e : all()) t += new File(e.path).length();
        return t;
    }

    private List<Entry> read() {
        List<Entry> out = new ArrayList<>();
        if (!file.isFile()) return out;
        try {
            JSONArray a = new JSONArray(new String(Files.readAllBytes(file.toPath()),
                    StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Entry e = new Entry();
                e.videoKey = o.optString("videoKey"); e.title = o.optString("title");
                e.fileName = o.optString("fileName"); e.path = o.optString("path");
                e.language = o.optString("language"); e.release = o.optString("release");
                e.downloadedAt = o.optLong("downloadedAt");
                e.selected = o.optBoolean("selected");
                out.add(e);
            }
        } catch (Exception ignored) {
            // A damaged index starts empty; the files stay on disk.
        }
        return out;
    }

    private void write(List<Entry> list) {
        try {
            JSONArray a = new JSONArray();
            for (Entry e : list) {
                JSONObject o = new JSONObject();
                o.put("videoKey", e.videoKey); o.put("title", e.title);
                o.put("fileName", e.fileName); o.put("path", e.path);
                o.put("language", e.language); o.put("release", e.release);
                o.put("downloadedAt", e.downloadedAt); o.put("selected", e.selected);
                a.put(o);
            }
            File parent = file.getParentFile();
            if (parent != null) parent.mkdirs();
            File tmp = new File(file.getPath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(a.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(file)) {
                file.delete();
                tmp.renameTo(file);
            }
        } catch (Exception ignored) {
            // Index write failed: the download itself is still on disk.
        }
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }
}
