package neel.nex.player;

import android.content.Context;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NexModule;
import neel.nex.player.modules.host.NexModuleNetworkSource;

/** 5.3 slot for NexModuleNetworkSource: every installed module that
 *  implements it, holds "lan-media" and has its feature on adds rows to
 *  the Network list (after the SMB servers) and supplies the folders
 *  under them. A module that throws is skipped. */
final class NetworkSourceSlots {
    private static final String TAG = "NexModules";

    static final class Entry {
        final String moduleId;
        final List<String> permissions;
        final NexModule module;
        Entry(String moduleId, List<String> permissions, NexModule module) {
            this.moduleId = moduleId;
            this.permissions = permissions == null ? Collections.<String>emptyList() : permissions;
            this.module = module;
        }
        NexModuleNetworkSource source() { return (NexModuleNetworkSource) module; }
    }

    private NetworkSourceSlots() {}

    /** The entries that qualify, in module order. */
    static List<Entry> active(List<Entry> all, PlayerModuleSlots.FeatureCheck check) {
        List<Entry> out = new ArrayList<>();
        if (all == null) return out;
        for (Entry e : all) {
            if (!(e.module instanceof NexModuleNetworkSource)) continue;
            if (!e.permissions.contains(LanMedia.PERMISSION)) continue;
            String feature;
            try {
                feature = e.source().networkFeature();
            } catch (Throwable t) {
                warn(e.moduleId + ": network feature failed", t);
                continue;
            }
            if (feature == null || !check.enabled(e.moduleId, feature)) continue;
            out.add(e);
        }
        return out;
    }

    /** One directory item per row, tagged with its module and row id. */
    static List<MediaItem> rows(List<Entry> active, Context c) {
        List<MediaItem> out = new ArrayList<>();
        if (active == null) return out;
        for (Entry e : active) {
            List<NexModuleNetworkSource.NetworkRow> rows;
            try {
                rows = e.source().networkRows(c);
            } catch (Throwable t) {
                warn(e.moduleId + ": network rows failed", t);
                continue;
            }
            if (rows == null) continue;
            for (NexModuleNetworkSource.NetworkRow r : rows) {
                if (r == null || r.title == null || r.folderUri == null) continue;
                MediaItem m = new MediaItem(r.title, r.folderUri, true, false, 0);
                m.kind = "folder";
                m.sourceModuleId = e.moduleId;
                m.sourceRowId = r.id;
                m.subLine = r.subtitle;
                out.add(m);
            }
        }
        return out;
    }

    /** Tells each qualifying module the Network list came on screen or left. */
    static void visible(List<Entry> active, Context c, boolean visible) {
        if (active == null) return;
        for (Entry e : active) {
            try {
                e.source().onNetworkVisible(c, visible);
            } catch (Throwable t) {
                warn(e.moduleId + ": onNetworkVisible failed", t);
            }
        }
    }

    static final String ERROR_REACH = "Can't reach this server";

    /** Error of the last listBlocking (null when it listed), read by
     *  the browser like smb.lastError(). */
    static volatile String lastError;

    /** Lists one folder of a module's server, off the main thread: the
     *  module's listFolder runs through {@code main} (the main thread
     *  on Android) and this waits up to timeoutMs. Empty with
     *  lastError set on error, timeout or an inactive module. Images
     *  and other non-media ("other") are left out. */
    static List<MediaItem> listBlocking(List<Entry> active, String moduleId, String folderUri,
                                        long timeoutMs, java.util.concurrent.Executor main,
                                        final Context c) {
        lastError = ERROR_REACH;
        NexModuleNetworkSource src = null;
        if (active != null && moduleId != null) {
            for (Entry e : active) if (moduleId.equals(e.moduleId)) { src = e.source(); break; }
        }
        final List<MediaItem> out = new ArrayList<>();
        if (src == null || folderUri == null) return out;
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.atomic.AtomicReference<List<ModuleHost.LanEntry>> got =
                new java.util.concurrent.atomic.AtomicReference<>();
        final java.util.concurrent.atomic.AtomicReference<String> err =
                new java.util.concurrent.atomic.AtomicReference<>();
        final NexModuleNetworkSource fSrc = src;
        try {
            main.execute(() -> {
                try {
                    fSrc.listFolder(c, folderUri, (entries, error) -> {
                        got.set(entries);
                        err.set(error);
                        done.countDown();
                    });
                } catch (Throwable t) {
                    warn(moduleId + ": listFolder failed", t);
                    done.countDown();
                }
            });
            if (!done.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)) return out;
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return out;
        }
        List<ModuleHost.LanEntry> entries = got.get();
        if (err.get() != null && !err.get().isEmpty()) { lastError = err.get(); return out; }
        if (entries == null) return out;
        lastError = null;
        for (ModuleHost.LanEntry le : entries) {
            if (le == null || le.name == null || le.uri == null) continue;
            if (!"folder".equals(le.kind) && !"video".equals(le.kind) && !"audio".equals(le.kind)) continue;
            MediaItem m = new MediaItem(le.name, le.uri, "folder".equals(le.kind), false, Math.max(0, le.sizeBytes));
            m.kind = le.kind;
            m.sourceModuleId = moduleId;
            out.add(m);
        }
        return out;
    }

    // ---- Android-facing ----

    static List<MediaItem> listBlocking(Context c, String moduleId, String folderUri, long timeoutMs) {
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        // the active list itself reads installed modules: fine off the main thread
        return listBlocking(active(c), moduleId, folderUri, timeoutMs, h::post, c);
    }

    static List<Entry> active(Context c) {
        List<Entry> all = new ArrayList<>();
        for (ModuleLoader.Loaded l : ModuleLoader.installed(c)) {
            all.add(new Entry(l.manifest.id, l.manifest.permissions, l.module));
        }
        return active(all, (id, f) -> ModuleFeatureStore.enabled(c, id, f));
    }

    /** The qualifying source with this module id, or null. */
    static NexModuleNetworkSource byId(Context c, String moduleId) {
        if (moduleId == null) return null;
        for (Entry e : active(c)) if (moduleId.equals(e.moduleId)) return e.source();
        return null;
    }

    // ---- refresh: the Network screen on display, if any ----

    private static Runnable refreshTarget;

    /** The Network screen that is showing registers its reload here. */
    static synchronized void setRefreshTarget(Runnable reload) { refreshTarget = reload; }

    /** Clears the target if it is still this one. */
    static synchronized void clearRefreshTarget(Runnable reload) {
        if (refreshTarget == reload) refreshTarget = null;
    }

    /** A module's rows changed: reload the Network screen if one is
     *  showing (on the main thread); otherwise nothing. */
    static void requestRefresh() {
        final Runnable r;
        synchronized (NetworkSourceSlots.class) { r = refreshTarget; }
        if (r == null) return;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(r);
    }

    static void warn(String msg, Throwable t) {
        try { android.util.Log.w(TAG, msg, t); }
        catch (Throwable ignored) { /* JVM unit tests: android.util.Log is a stub */ }
    }
}
