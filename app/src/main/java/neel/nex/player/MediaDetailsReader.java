package neel.nex.player;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.videolan.libvlc.interfaces.IMedia;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import neel.nex.player.modules.host.ModuleHost;

/** 5.2: file details for modules ("media-info"). Which URIs a module
 *  may ask about, the libVLC -> plain-data mapping, and the off-thread
 *  read. A module never sees a login: it passes a sanitized SMB URI of
 *  a server NexPlayer already knows and the host adds the login. */
final class MediaDetailsReader {
    static final String PERMISSION = "media-info";
    static final String ERROR_CANT_READ = "Can't read this file";
    static final String ERROR_TIMEOUT = "Took too long to read this file";
    static final long TIMEOUT_MS = 10_000;

    private MediaDetailsReader() {}

    /** A local absolute path with no ".." segment, or a login-, query-
     *  and fragment-free smb:// URI whose host is in {@code knownHosts}
     *  (normalized, see {@link #knownHosts}). */
    static boolean acceptable(String uri, Set<String> knownHosts) {
        if (uri == null || uri.isEmpty()) return false;
        if (uri.startsWith("/")) {
            for (String seg : uri.split("/")) if (seg.equals("..")) return false;
            return true;
        }
        if (!uri.startsWith("smb://")) return false;
        if (!uri.equals(PlayerEventHub.sanitize(uri))) return false;
        String host = DataWipe.normalizeHost(uri);
        return !host.isEmpty() && knownHosts != null && knownHosts.contains(host);
    }

    /** Hosts with a saved login plus hosts NexPlayer has found
     *  ("host" or "host|name" entries), normalized. */
    static Set<String> knownHosts(Set<String> savedHosts, Set<String> cachedServers) {
        Set<String> out = new HashSet<>();
        if (savedHosts != null) for (String h : savedHosts) add(out, h);
        if (cachedServers != null)
            for (String e : cachedServers) if (e != null) add(out, e.split("\\|", -1)[0]);
        return out;
    }

    private static void add(Set<String> out, String raw) {
        String h = DataWipe.normalizeHost(raw);
        if (!h.isEmpty()) out.add(h);
    }

    static ModuleHost.Track track(IMedia.Track t) {
        if (t == null) return null;
        if (t.type == IMedia.Track.Type.Video && t instanceof IMedia.VideoTrack) {
            IMedia.VideoTrack v = (IMedia.VideoTrack) t;
            return new ModuleHost.Track("video", t.codec, t.language, t.description,
                    t.profile, t.level, t.bitrate, v.width, v.height,
                    v.frameRateNum, v.frameRateDen, v.sarNum, v.sarDen, v.orientation, 0, 0);
        }
        if (t.type == IMedia.Track.Type.Audio && t instanceof IMedia.AudioTrack) {
            IMedia.AudioTrack a = (IMedia.AudioTrack) t;
            return new ModuleHost.Track("audio", t.codec, t.language, t.description,
                    t.profile, t.level, t.bitrate, 0, 0, 0, 0, 0, 0, 0, a.channels, a.rate);
        }
        if (t.type == IMedia.Track.Type.Text) {
            return new ModuleHost.Track("subtitle", t.codec, t.language, t.description,
                    t.profile, t.level, t.bitrate, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        }
        return null;
    }

    /** Bitrate: the sum of track bitrates when any is known, else
     *  size*8000/duration when both are known, else 0. */
    static ModuleHost.MediaDetails details(IMedia.Track[] tracks, long durationMs,
                                           long sizeBytes, String container) {
        List<ModuleHost.Track> out = new ArrayList<>();
        long sum = 0;
        if (tracks != null) for (IMedia.Track t : tracks) {
            ModuleHost.Track m = track(t);
            if (m == null) continue;
            out.add(m);
            if (m.bitrate > 0) sum += m.bitrate;
        }
        long bitrate = sum > 0 ? sum
                : (sizeBytes > 0 && durationMs > 0 ? sizeBytes * 8000 / durationMs : 0);
        return new ModuleHost.MediaDetails(container, Math.max(0, durationMs),
                Math.max(0, sizeBytes), bitrate, out);
    }

    /** File extension of the last path segment, upper-case, or "". */
    static String containerOf(String uri) {
        if (uri == null) return "";
        String name = uri.substring(uri.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) return "";
        return name.substring(dot + 1).toUpperCase(Locale.ROOT);
    }

    // ------------------------------------------------------ async read

    private static final Map<String, ExecutorService> EXECUTORS = new HashMap<>();
    private static final Map<String, Integer> GENERATION = new HashMap<>();
    private static Handler main;
    private static synchronized Handler main() {
        if (main == null) main = new Handler(Looper.getMainLooper());
        return main;
    }

    /** Reads off the main thread; the callback comes on the main thread,
     *  unless a newer read for the same module was asked meanwhile. */
    static void read(Context c, String moduleId, String uri, ModuleHost.DetailsCallback cb) {
        final Context app = c.getApplicationContext() != null ? c.getApplicationContext() : c;
        final int gen = newGeneration(moduleId);
        final ExecutorService ex;
        synchronized (EXECUTORS) {
            ExecutorService e = EXECUTORS.get(moduleId);
            if (e == null) { e = Executors.newSingleThreadExecutor(); EXECUTORS.put(moduleId, e); }
            ex = e;
        }
        Prefs prefs = new Prefs(app);
        if (!acceptable(uri, knownHosts(prefs.savedHosts(), prefs.cachedServers()))) {
            deliver(moduleId, gen, cb, null, ERROR_CANT_READ);
            return;
        }
        ex.execute(() -> {
            // Replaced by a newer read while queued: skip the parse, so a
            // burst of reads never holds VlcSmb's lock read after read.
            if (stale(moduleId, gen)) return;
            ModuleHost.MediaDetails d = null;
            String err;
            try {
                String user = "", pass = "";
                long size = 0;
                if (uri.startsWith("smb://")) {
                    String[] creds = prefs.credsFor(SmbClient.hostOf(uri));
                    if (creds != null) { user = creds[0]; pass = creds[1]; }
                    try { size = new SmbClient(app).openFile(uri, user, pass).length(); }
                    catch (Throwable ignored) {}
                } else {
                    size = new java.io.File(uri).length();
                }
                VlcSmb.Parsed p = VlcSmb.parseTracks(app, uri, user, pass, TIMEOUT_MS);
                if (p == null) err = ERROR_CANT_READ;
                else if (p.timedOut) err = ERROR_TIMEOUT;
                else { d = details(p.tracks, p.durationMs, size, containerOf(uri)); err = null; }
            } catch (Throwable t) {
                err = ERROR_CANT_READ;
            }
            deliver(moduleId, gen, cb, d, err);
        });
    }

    /** Starts a read for this module; older reads become stale. */
    static int newGeneration(String moduleId) {
        synchronized (EXECUTORS) {
            int gen = GENERATION.getOrDefault(moduleId, 0) + 1;
            GENERATION.put(moduleId, gen);
            return gen;
        }
    }

    /** True once a newer read was asked for this module. */
    static boolean stale(String moduleId, int gen) {
        synchronized (EXECUTORS) {
            return GENERATION.getOrDefault(moduleId, 0) != gen;
        }
    }

    private static void deliver(String moduleId, int gen, ModuleHost.DetailsCallback cb,
                                ModuleHost.MediaDetails d, String err) {
        main().post(() -> {
            if (stale(moduleId, gen)) return;
            try { cb.onDetails(d, d == null ? err : null); }
            catch (Throwable t) {
                try { android.util.Log.w("NexModules", "details callback failed in " + moduleId, t); }
                catch (Throwable ignored) {}
            }
        });
    }
}
