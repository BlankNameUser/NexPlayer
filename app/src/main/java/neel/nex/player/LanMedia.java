package neel.nex.player;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaDiscoverer;
import org.videolan.libvlc.MediaList;
import org.videolan.libvlc.interfaces.IMedia;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import neel.nex.player.modules.host.ModuleHost;

/** 5.3: LAN media for modules ("lan-media"): UPnP / DLNA discovery and
 *  folder listing through libVLC (its "upnp" discoverer and network
 *  parse). Everything goes over libVLC's native sockets, so the
 *  release build's cleartext-HTTP block is untouched and no Java code
 *  talks HTTP. One discoverer for the whole app, running only while at
 *  least one module handle is open. */
final class LanMedia {
    static final String PERMISSION = "lan-media";
    static final long LIST_TIMEOUT_MS = 15_000;
    static final String ERROR_REACH = "Can't reach this server";
    static final String ERROR_PERMISSION = "Not allowed";
    private static final long PARSED_GRACE_MS = 500;
    private static final String TAG = "NexModules";
    private static final String[] IMAGE_EXT = {
            "jpg", "jpeg", "png", "gif", "bmp", "webp", "heic", "heif", "tif", "tiff"};

    private LanMedia() {}

    // ---- pure rules (JVM-tested) ----

    /** Kind of a UPnP entry (spike rule): a directory is a folder; else
     *  the title's extension, then the URI path's, decides (images are
     *  "other"); with none, an Artist or Album meta means audio, and
     *  anything else is treated as video (the player plays audio-only
     *  streams too). */
    static String kindOf(boolean isDirectory, String title, String uri, String artist, String album) {
        if (isDirectory) return "folder";
        String k = kindByExt(ext(title));
        if (k == null) k = kindByExt(ext(path(uri)));
        if (k != null) return k;
        if (!empty(artist) || !empty(album)) return "audio";
        return "video";
    }

    private static String kindByExt(String e) {
        if (e == null) return null;
        for (String v : MediaItem.VIDEO_EXT) if (v.equals(e)) return "video";
        for (String a : MediaItem.AUDIO_EXT) if (a.equals(e)) return "audio";
        for (String i : IMAGE_EXT) if (i.equals(e)) return "other";
        return null;
    }

    private static String ext(String s) {
        if (s == null) return null;
        int slash = s.lastIndexOf('/');
        String last = slash >= 0 ? s.substring(slash + 1) : s;
        int dot = last.lastIndexOf('.');
        if (dot < 0 || dot == last.length() - 1) return null;
        String e = last.substring(dot + 1).toLowerCase(Locale.ROOT);
        return e.length() <= 5 && e.matches("[a-z0-9]+") ? e : null;
    }

    /** The URI without scheme, authority, query or fragment. */
    private static String path(String uri) {
        if (uri == null) return null;
        int cut = uri.length();
        int q = uri.indexOf('?'); if (q >= 0) cut = Math.min(cut, q);
        int h = uri.indexOf('#'); if (h >= 0) cut = Math.min(cut, h);
        String s = uri.substring(0, cut);
        int scheme = s.indexOf("://");
        if (scheme < 0) return s;
        int slash = s.indexOf('/', scheme + 3);
        return slash < 0 ? "" : s.substring(slash);
    }

    /** Stable server id: the UDN libVLC reports (Meta Description, slot 6); else the
     *  "uuid:…" inside the server's MRL; else the MRL itself. */
    static String serverId(String trackIdMeta, String uri) {
        if (!empty(trackIdMeta)) return trackIdMeta.trim();
        if (uri != null) {
            int u = uri.indexOf("uuid:");
            if (u >= 0) {
                int end = u + 5;
                while (end < uri.length()) {
                    char c = uri.charAt(end);
                    if (!(Character.isLetterOrDigit(c) || c == '-')) break;
                    end++;
                }
                if (end > u + 5) return uri.substring(u, end);
            }
        }
        return uri == null ? "" : uri;
    }

    /** The server's name as it gives it, without Windows' trailing ':'. */
    static String serverName(String title) {
        String t = title == null ? "" : title.trim();
        while (t.endsWith(":")) t = t.substring(0, t.length() - 1).trim();
        return t.isEmpty() ? "Media server" : t;
    }

    /** upnp:// or http:// with a literal private / link-local address
     *  (10/8, 172.16/12, 192.168/16, 169.254/16, fe80::/10, fc00::/7);
     *  no login, no host names. */
    static boolean listable(String uri) {
        if (uri == null) return false;
        String rest;
        if (uri.startsWith("upnp://")) rest = uri.substring(7);
        else if (uri.startsWith("http://")) rest = uri.substring(7);
        else return false;
        int slash = rest.indexOf('/');
        String auth = slash >= 0 ? rest.substring(0, slash) : rest;
        int q = auth.indexOf('?');
        if (q >= 0) auth = auth.substring(0, q);
        if (auth.isEmpty() || auth.indexOf('@') >= 0) return false;
        if (auth.startsWith("[")) {
            int close = auth.indexOf(']');
            if (close < 0) return false;
            String v6 = auth.substring(1, close).toLowerCase(Locale.ROOT);
            return v6.startsWith("fe8") || v6.startsWith("fe9") || v6.startsWith("fea")
                    || v6.startsWith("feb") || v6.startsWith("fc") || v6.startsWith("fd");
        }
        int colon = auth.indexOf(':');
        String host = colon >= 0 ? auth.substring(0, colon) : auth;
        String[] p = host.split("\\.", -1);
        if (p.length != 4) return false;
        int[] o = new int[4];
        for (int i = 0; i < 4; i++) {
            if (!p[i].matches("\\d{1,3}")) return false;
            o[i] = Integer.parseInt(p[i]);
            if (o[i] > 255) return false;
        }
        return o[0] == 10
                || (o[0] == 172 && o[1] >= 16 && o[1] <= 31)
                || (o[0] == 192 && o[1] == 168)
                || (o[0] == 169 && o[1] == 254);
    }

    private static boolean empty(String s) { return s == null || s.trim().isEmpty(); }

    // ---- runtime (libVLC, Android) ----

    private static LibVLC lib;
    /** 5.4.13 cast-load exclusivity (CastLibVlcGate), as
     *  in VlcSmbStateChunk: no DLNA LibVLC creation while
     *  a cast load starts. */
    private static volatile boolean castExclusive;
    private static int listsInFlight;
    private static MediaDiscoverer discoverer;
    private static MediaList servers;
    private static final Map<Handle, Owner> HANDLES = new LinkedHashMap<>();

    private static final class Owner {
        final String moduleId;
        final ModuleHost.LanDiscoveryListener listener;
        Owner(String moduleId, ModuleHost.LanDiscoveryListener listener) {
            this.moduleId = moduleId; this.listener = listener;
        }
    }

    private static final class Handle implements ModuleHost.LanDiscovery {
        @Override public void stop() { release(this); }
    }

    private static synchronized LibVLC lib(Context c) {
        if (castExclusive) return null;
        if (c != null) lib = SharedLibVlc.get(c);
        return lib;
    }

    /** Release the static DLNA instance for Cast
     *  (CastLibVlcGate), only when nothing owns it: an
     *  active discovery handle or an in-flight folder list
     *  keeps it (releasing under them could crash DLNA;
     *  that overlap is the documented residual). The next
     *  DLNA use recreates it. Off-main-thread safe. */
        static synchronized void releaseLibForCast(boolean exclusive) {
        // 5.4.14: shared instance never released for cast.
    }

    static void clearCastExclusive() {
        castExclusive = false;
    }

    /** Starts (or joins) the shared discovery; the listener first hears
     *  every server already found. Main thread. */
    static synchronized ModuleHost.LanDiscovery startDiscovery(Context c, String moduleId,
                                                             ModuleHost.LanDiscoveryListener l) {
        Handle h = new Handle();
        if (l == null || lib(c) == null) return h;
        HANDLES.put(h, new Owner(moduleId, l));
        try {
            if (discoverer == null) {
                discoverer = new MediaDiscoverer(lib, "upnp");
                servers = discoverer.getMediaList();
                servers.setEventListener(LanMedia::onServerEvent, null); // main-thread handler
                discoverer.start();
            } else if (servers != null) {
                for (int i = 0; i < servers.getCount(); i++) {
                    ModuleHost.LanServer s = toServer(servers.getMediaAt(i));
                    if (s != null) safeFound(l, s);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "lan discovery failed", t);
        }
        return h;
    }

    private static void onServerEvent(MediaList.Event ev) {
        if (ev == null || ev.media == null) return;
        List<Owner> owners;
        synchronized (LanMedia.class) { owners = new ArrayList<>(HANDLES.values()); }
        if (ev.type == MediaList.Event.ItemAdded) {
            ModuleHost.LanServer s = toServer(ev.media);
            if (s != null) for (Owner o : owners) safeFound(o.listener, s);
        } else if (ev.type == MediaList.Event.ItemDeleted) {
            ModuleHost.LanServer s = toServer(ev.media);
            if (s != null) for (Owner o : owners) {
                try { o.listener.onServerLost(s.id); }
                catch (Throwable t) { Log.w(TAG, o.moduleId + ": onServerLost failed", t); }
            }
        }
    }

    private static void safeFound(ModuleHost.LanDiscoveryListener l, ModuleHost.LanServer s) {
        try { l.onServerFound(s); } catch (Throwable t) { Log.w(TAG, "onServerFound failed", t); }
    }

    private static ModuleHost.LanServer toServer(IMedia m) {
        try {
            Uri u = m.getUri();
            if (u == null) return null;
            String uri = u.toString();
            if (!listable(uri)) return null;
            return new ModuleHost.LanServer(serverId(m.getMeta(IMedia.Meta.Description), uri),
                    serverName(m.getMeta(IMedia.Meta.Title)), uri);
        } catch (Throwable t) {
            return null;
        }
    }

    private static final ModuleHost.LanDiscoveryListener NO_LISTENER =
            new ModuleHost.LanDiscoveryListener() {
                @Override public void onServerFound(ModuleHost.LanServer s) {}
                @Override public void onServerLost(String id) {}
            };

    /** A host-owned handle on the shared discoverer (main thread). */
    private static Handle holdDiscovery(Context c) {
        return (Handle) startDiscovery(c, "host:lan-list", NO_LISTENER);
    }

    private static synchronized void release(Handle h) {
        HANDLES.remove(h);
        if (HANDLES.isEmpty()) stopDiscoverer();
    }

    /** The module was removed: drop its handles. */
    static synchronized void stopAll(String moduleId) {
        Iterator<Map.Entry<Handle, Owner>> it = HANDLES.entrySet().iterator();
        while (it.hasNext()) if (it.next().getValue().moduleId.equals(moduleId)) it.remove();
        if (HANDLES.isEmpty()) stopDiscoverer();
    }

    private static void stopDiscoverer() {
        if (discoverer == null) return;
        try {
            if (servers != null) { servers.setEventListener(null, null); servers.release(); }
            discoverer.stop();
            discoverer.release();
        } catch (Throwable t) {
            Log.w(TAG, "lan discovery stop failed", t);
        }
        servers = null;
        discoverer = null;
    }

    /** Lists a UPnP folder off the main thread; the callback runs on the
     *  main thread. Callers check {@link #listable} first. */
    static void list(final Context c, final String uri, final ModuleHost.LanListCallback cb) {
        synchronized (LanMedia.class) { listsInFlight++; }
        final Handler main = new Handler(Looper.getMainLooper());
        // 5.3 phone test: a listing that had to start UPnP from scratch
        // failed ("No response from browse() action"); opening a server
        // leaves Network, which stops the search. Keep the shared
        // discoverer (and libupnp) up until this listing answers.
        final Handle hold = holdDiscovery(c);
        Thread t = new Thread(() -> {
            List<ModuleHost.LanEntry> out = listBlocking(c, uri);
            main.post(() -> {
                synchronized (LanMedia.class) {
                    listsInFlight--;
                }
                release(hold);
                try {
                    if (out == null) cb.onList(null, ERROR_REACH);
                    else cb.onList(out, null);
                } catch (Throwable e) {
                    Log.w(TAG, "lan list callback failed", e);
                }
            });
        }, "lan-list");
        t.setDaemon(true);
        t.start();
    }

    /** Null when the folder could not be listed in time. */
    private static List<ModuleHost.LanEntry> listBlocking(Context c, String uri) {
        LibVLC l = lib(c);
        if (l == null) return null;
        final List<ModuleHost.LanEntry> out = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicBoolean parsed = new AtomicBoolean(false);
        final Handler main = new Handler(Looper.getMainLooper());
        Media media = null;
        MediaList subs = null;
        try {
            media = new Media(l, Uri.parse(uri));
            subs = media.subItems();
            subs.setEventListener(ev -> {
                if (ev == null) return;
                if (ev.type == MediaList.Event.ItemAdded && ev.media != null) {
                    ModuleHost.LanEntry e = toEntry(ev.media);
                    if (e != null) out.add(e);
                } else if (ev.type == MediaList.Event.EndReached) {
                    done.countDown();
                }
            }, null);
            media.setEventListener(ev -> {
                if (ev != null && ev.type == IMedia.Event.ParsedChanged) {
                    parsed.set(true);
                    main.postDelayed(done::countDown, PARSED_GRACE_MS);
                }
            });
            if (!media.parseAsync(IMedia.Parse.ParseNetwork, 0)) return null;
            boolean finished = done.await(LIST_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            if (!finished && out.isEmpty()) return null;
            return new ArrayList<>(out);
        } catch (Throwable e) {
            Log.w(TAG, "lan list failed", e);
            return null;
        } finally {
            try { if (subs != null) subs.setEventListener(null, null); } catch (Throwable ignored) {}
            try { if (media != null) media.setEventListener(null); } catch (Throwable ignored) {}
            try { if (subs != null) subs.release(); } catch (Throwable ignored) {}
            try { if (media != null) media.release(); } catch (Throwable ignored) {}
        }
    }

    private static ModuleHost.LanEntry toEntry(IMedia m) {
        try {
            Uri u = m.getUri();
            if (u == null) return null;
            String uri = u.toString();
            boolean dir = m.getType() == IMedia.Type.Directory;
            String title = m.getMeta(IMedia.Meta.Title);
            if (empty(title)) title = Uri.decode(u.getLastPathSegment() == null ? uri : u.getLastPathSegment());
            String kind = kindOf(dir, title, uri, m.getMeta(IMedia.Meta.Artist), m.getMeta(IMedia.Meta.Album));
            return new ModuleHost.LanEntry(title.trim(), uri, kind, 0, 0);
        } catch (Throwable t) {
            return null;
        }
    }
}
