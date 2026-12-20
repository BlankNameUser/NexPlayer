package neel.nex.player.modules.dlna;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import neel.nex.player.modules.host.ModuleHost;

public class DlnaModuleTest {
    static final String U1 = "upnp://192.168.1.41:2869/a?ObjectID=0";

    // fake host state
    int discoveriesStarted, refreshCalls;
    final List<Boolean> stops = new ArrayList<>();
    ModuleHost.LanDiscoveryListener listener;
    ModuleHost.FeatureEvents featureEvents;
    final Map<String, Boolean> features = new HashMap<>();
    List<ModuleHost.LanEntry> listing;
    String listingError;
    // fake clock / scheduler / store
    long now;
    final List<Long> scheduled = new ArrayList<>();
    final List<Runnable> scheduledTasks = new ArrayList<>();
    int cancels;
    String stored;

    DlnaModule mod;

    @Before public void setUp() {
        features.put("servers", true);
        ModuleHost host = (ModuleHost) Proxy.newProxyInstance(ModuleHost.class.getClassLoader(),
                new Class<?>[]{ModuleHost.class}, (p, m, a) -> {
                    switch (m.getName()) {
                        case "lanStartDiscovery":
                            discoveriesStarted++;
                            listener = (ModuleHost.LanDiscoveryListener) a[1];
                            final int idx = stops.size();
                            stops.add(false);
                            return (ModuleHost.LanDiscovery) () -> stops.set(idx, true);
                        case "lanList":
                            ((ModuleHost.LanListCallback) a[2]).onList(listing, listingError);
                            return null;
                        case "refreshNetworkRows": refreshCalls++; return null;
                        case "registerFeatureEvents": featureEvents = (ModuleHost.FeatureEvents) a[0]; return null;
                        case "featureEnabled": return features.getOrDefault((String) a[1], false);
                        case "hashCode": return 1;
                        case "equals": return p == a[0];
                        default:
                            Class<?> r = m.getReturnType();
                            if (r == boolean.class) return false;
                            if (r == int.class || r == long.class) return 0;
                            return null;
                    }
                });
        DlnaModule.clock = () -> now;
        DlnaModule.scheduler = new DlnaModule.Scheduler() {
            @Override public Object schedule(Runnable r, long delayMs) {
                scheduled.add(delayMs);
                scheduledTasks.add(r);
                return r;
            }
            @Override public void cancel(Object token) { cancels++; }
        };
        DlnaModule.store = new DlnaModule.Store() {
            @Override public String load(android.content.Context c) { return stored; }
            @Override public void save(android.content.Context c, String json) { stored = json; }
        };
        mod = new DlnaModule();
        mod.onLoad(host);
    }

    @After public void tearDown() {
        DlnaModule.clock = null;
        DlnaModule.scheduler = null;
        DlnaModule.store = null;
    }

    private boolean lastStopped() { return stops.get(stops.size() - 1); }

    @Test public void featureId() { assertEquals("servers", mod.networkFeature()); }

    @Test public void startsOnVisible() {
        mod.onNetworkVisible(null, true);
        assertEquals(1, discoveriesStarted);
        mod.onNetworkVisible(null, true);
        assertEquals("no second search while one runs", 1, discoveriesStarted);
    }

    @Test public void stopsOnHidden() {
        mod.onNetworkVisible(null, true);
        mod.onNetworkVisible(null, false);
        assertTrue(lastStopped());
        assertTrue(cancels >= 1);
    }

    @Test public void stopsWhenFeatureOff() {
        mod.onNetworkVisible(null, true);
        features.put("servers", false);
        featureEvents.onFeatureToggled("servers", false);
        assertTrue(lastStopped());
    }

    @Test public void featureBackOnWhileVisibleRestarts() {
        mod.onNetworkVisible(null, true);
        featureEvents.onFeatureToggled("servers", false);
        featureEvents.onFeatureToggled("servers", true);
        assertEquals(2, discoveriesStarted);
    }

    @Test public void foundRefreshesRowsAndRemembers() {
        mod.onNetworkVisible(null, true);
        listener.onServerFound(new ModuleHost.LanServer("id1", "Laptop", U1));
        assertEquals(1, refreshCalls);
        assertEquals(1, mod.networkRows(null).size());
        assertTrue(stored != null && stored.contains("id1"));
    }

    @Test public void rememberedAfterRestart() {
        stored = "[{\"id\":\"id1\",\"name\":\"Laptop\",\"uri\":\"" + U1 + "\",\"lastSeen\":1}]";
        DlnaModule fresh = new DlnaModule();
        fresh.onLoad((ModuleHost) Proxy.newProxyInstance(ModuleHost.class.getClassLoader(),
                new Class<?>[]{ModuleHost.class}, (p, m, a) -> null));
        assertEquals("Laptop", fresh.networkRows(null).get(0).title);
    }

    @Test public void notFoundTimerRefreshes() {
        mod.onNetworkVisible(null, true);
        assertEquals(Arrays.asList(ServerMemory.NOT_FOUND_MS), scheduled);
        scheduledTasks.get(0).run();
        assertEquals(1, refreshCalls);
    }

    @Test public void hiddenSearchIgnoresLateFinds() {
        mod.onNetworkVisible(null, true);
        ModuleHost.LanDiscoveryListener l = listener;
        mod.onNetworkVisible(null, false);
        l.onServerFound(new ModuleHost.LanServer("id1", "Laptop", U1));
        assertEquals(0, refreshCalls);
    }

    @Test public void forgetRemovesAndRefreshes() {
        mod.onNetworkVisible(null, true);
        listener.onServerFound(new ModuleHost.LanServer("id1", "Laptop", U1));
        mod.onForgetRow(null, "id1");
        assertTrue(mod.networkRows(null).isEmpty());
        assertEquals(2, refreshCalls);
        assertFalse(stored.contains("id1"));
    }

    private static ModuleHost.LanEntry e(String n, String kind) {
        return new ModuleHost.LanEntry(n, "http://192.168.1.41/" + n, kind, 0, 0);
    }

    @Test public void listFiltersOther() {
        listing = Arrays.asList(e("Movies", "folder"), e("a", "video"), e("b", "audio"), e("c.jpg", "other"));
        final List<List<ModuleHost.LanEntry>> got = new ArrayList<>();
        mod.listFolder(null, U1, (entries, err) -> got.add(entries));
        assertEquals(3, got.get(0).size());
    }

    @Test public void listErrorNamesServer() {
        mod.onNetworkVisible(null, true);
        listener.onServerFound(new ModuleHost.LanServer("id1", "Laptop", U1));
        listing = null;
        listingError = "Can't reach this server";
        final List<String> got = new ArrayList<>();
        mod.listFolder(null, U1, (entries, err) -> got.add(err));
        assertEquals("Can't reach Laptop", got.get(0));
    }

    @Test public void listErrorUnknownServerKept() {
        listing = null;
        listingError = "Can't reach this server";
        final List<String> got = new ArrayList<>();
        mod.listFolder(null, "upnp://10.0.0.9/x", (entries, err) -> got.add(err));
        assertEquals("Can't reach this server", got.get(0));
    }
}
