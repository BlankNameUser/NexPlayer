package neel.nex.player.modules.dlna;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NexModuleNetworkSource;

/** DLNA: media servers on the Wi-Fi (Jellyfin, Plex, a NAS, a TV, a
 *  Windows PC) as rows in the host's Network list, browsed and played
 *  in the host's own browser (5.3 NexModuleNetworkSource). Searches only
 *  while Network is on screen and the "servers" switch is on; all
 *  traffic is the host's (libVLC). Remembers servers it has found so
 *  they show at once; Forget drops one until it is found again. */
public final class DlnaModule implements NexModuleNetworkSource {
    static final String F_SERVERS = "servers";
    static final String PREFS = "dlna_servers", KEY = "servers";

    interface Clock { long now(); }
    interface Scheduler {
        Object schedule(Runnable r, long delayMs);
        void cancel(Object token);
    }
    interface Store {
        String load(Context c);
        void save(Context c, String json);
    }

    /** Test seams: used instead of the real clock / main Handler / prefs. */
    static Clock clock;
    static Scheduler scheduler;
    static Store store;

    private ModuleHost host;
    private ServerMemory memory;
    private Context app;
    private boolean visible;
    private ModuleHost.LanDiscovery discovery;
    private Object notFoundTimer;
    private int searchGen;
    private Scheduler ownScheduler;
    private WeakReference<FrameLayout> screen = new WeakReference<>(null);

    @Override public void onLoad(ModuleHost h) {
        host = h;
        if (h != null) h.registerFeatureEvents((id, on) -> {
            if (F_SERVERS.equals(id)) {
                if (!on) stopSearch();
                else if (visible) startSearch();
            }
            refreshScreen();
        });
    }

    private long now() { return clock != null ? clock.now() : System.currentTimeMillis(); }

    private Scheduler scheduler() {
        if (scheduler != null) return scheduler;
        if (ownScheduler == null) {
            final Handler main = new Handler(Looper.getMainLooper());
            ownScheduler = new Scheduler() {
                @Override public Object schedule(Runnable r, long delayMs) {
                    main.postDelayed(r, delayMs);
                    return r;
                }
                @Override public void cancel(Object token) {
                    if (token instanceof Runnable) main.removeCallbacks((Runnable) token);
                }
            };
        }
        return ownScheduler;
    }

    private void remember(Context c) {
        if (c != null && app == null) app = c.getApplicationContext();
    }

    private ServerMemory memory() {
        if (memory == null) {
            String json = null;
            try {
                json = store != null ? store.load(app) : prefs() == null ? null : prefs().getString(KEY, null);
            } catch (Throwable ignored) {
                // unreadable: start empty
            }
            memory = ServerMemory.load(json);
        }
        return memory;
    }

    private SharedPreferences prefs() {
        return app == null ? null : app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private void save() {
        String json = memory().save();
        try {
            if (store != null) store.save(app, json);
            else if (prefs() != null) prefs().edit().putString(KEY, json).apply();
        } catch (Throwable ignored) {
            // kept in memory for this session
        }
    }

    // ---- the Network list ----

    @Override public String networkFeature() { return F_SERVERS; }

    @Override public void onNetworkVisible(Context c, boolean on) {
        remember(c);
        visible = on;
        if (on) startSearch();
        else stopSearch();
    }

    private void startSearch() {
        if (host == null || discovery != null) return;
        final int gen = ++searchGen;
        memory().searchStarted(now());
        discovery = host.lanStartDiscovery(app, new ModuleHost.LanDiscoveryListener() {
            @Override public void onServerFound(ModuleHost.LanServer s) {
                if (gen != searchGen || s == null) return;
                memory().found(s.id, s.name, s.uri, now());
                save();
                host.refreshNetworkRows();
                refreshScreen();
            }
            @Override public void onServerLost(String id) {
                if (gen != searchGen) return;
                memory().lost(id);
                host.refreshNetworkRows();
            }
        });
        notFoundTimer = scheduler().schedule(() -> {
            if (gen == searchGen && host != null) host.refreshNetworkRows();
        }, ServerMemory.NOT_FOUND_MS);
    }

    private void stopSearch() {
        searchGen++;
        if (notFoundTimer != null) {
            scheduler().cancel(notFoundTimer);
            notFoundTimer = null;
        }
        ModuleHost.LanDiscovery d = discovery;
        discovery = null;
        if (d != null) {
            try { d.stop(); } catch (Throwable ignored) { /* host stops it on removal anyway */ }
        }
    }

    @Override public List<NetworkRow> networkRows(Context c) {
        remember(c);
        return memory().rows(now());
    }

    @Override public void listFolder(Context c, final String folderUri,
                                     final ModuleHost.LanListCallback cb) {
        remember(c);
        if (host == null || cb == null) return;
        host.lanList(app != null ? app : c, folderUri, (entries, error) -> {
            if (error != null && !error.isEmpty()) {
                String name = memory().nameFor(folderUri);
                cb.onList(null, name != null ? "Can't reach " + name : error);
                return;
            }
            List<ModuleHost.LanEntry> out = new ArrayList<>();
            if (entries != null) {
                for (ModuleHost.LanEntry e : entries) {
                    if (e == null) continue;
                    if ("folder".equals(e.kind) || "video".equals(e.kind) || "audio".equals(e.kind)) out.add(e);
                }
            }
            cb.onList(out, null);
        });
    }

    @Override public void onForgetRow(Context c, String rowId) {
        remember(c);
        memory().forget(rowId);
        save();
        if (host != null) host.refreshNetworkRows();
        refreshScreen();
    }

    // ---- module screen ----

    /** Remembered servers, for the screen: id and name pairs. */
    List<NetworkRow> remembered() { return memory().rows(now()); }

    @Override public View createScreen(Activity a) {
        remember(a);
        FrameLayout v = DlnaScreen.create(a, host, this);
        screen = new WeakReference<>(v);
        return v;
    }

    private void refreshScreen() {
        FrameLayout v = screen.get();
        if (v == null || !(v.getContext() instanceof Activity)) return;
        v.post(() -> DlnaScreen.fill((Activity) v.getContext(), host, this, v));
    }

    @Override public void onScreenResume() { refreshScreen(); }
    @Override public void onScreenPause() {}
    @Override public boolean onBackPressed() { return false; }
    @Override public void onActivityResult(int requestCode, int resultCode, Intent data) {}
    @Override public String itemMenuLabel() { return null; }
    @Override public void onItemMenu(Activity a, File root, boolean isDirectory,
                                     String displayName, Runnable onDone) {}
    @Override public String removalPrompt(Activity a) { return null; }
    @Override public int[] onRemove(Activity a, ModuleHost.Progress p, String[] errorOut) {
        stopSearch();
        return new int[]{0, 0};
    }
    @Override public void lock() {}
}
