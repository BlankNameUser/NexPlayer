package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.Test;

import neel.nex.player.modules.host.NexModuleNetworkSource;
import neel.nex.player.modules.host.NexModuleNetworkSource.NetworkRow;

/** 5.3 network-source slot: which modules add Network rows, the row
 *  items, visibility calls, and item kind for extension-less media. */
public class NetworkSourceSlotsTest {
    private final Set<String> off = new HashSet<>();
    private final PlayerModuleSlots.FeatureCheck check = (id, f) -> !off.contains(id + "/" + f);
    private final List<String> visibleCalls = new ArrayList<>();

    private NexModuleNetworkSource source(String name, String feature, List<NetworkRow> rows, boolean throwing) {
        return (NexModuleNetworkSource) Proxy.newProxyInstance(
                NexModuleNetworkSource.class.getClassLoader(),
                new Class<?>[]{NexModuleNetworkSource.class},
                (p, m, a) -> {
                    switch (m.getName()) {
                        case "networkFeature": return feature;
                        case "networkRows":
                            if (throwing) throw new IllegalStateException("boom");
                            return rows;
                        case "onNetworkVisible":
                            visibleCalls.add(name + "=" + a[1]);
                            return null;
                        case "hashCode": return System.identityHashCode(p);
                        case "equals": return p == a[0];
                        default: return null;
                    }
                });
    }

    private static List<String> lan() { return Arrays.asList("lan-media"); }

    private static NetworkRow row(String id, String title) {
        return new NetworkRow(id, title, "DLNA", "upnp://192.168.1.41:2869/x?ObjectID=0&" + id);
    }

    private List<NetworkSourceSlots.Entry> active(NetworkSourceSlots.Entry... all) {
        return NetworkSourceSlots.active(Arrays.asList(all), check);
    }

    @Test public void noModuleNoRows() {
        assertTrue(NetworkSourceSlots.rows(active(), null).isEmpty());
    }

    @Test public void permissionRequired() {
        NetworkSourceSlots.Entry e = new NetworkSourceSlots.Entry("neel.nex.dlna",
                Collections.<String>emptyList(), source("a", "servers", Arrays.asList(row("1", "Laptop")), false));
        assertTrue(active(e).isEmpty());
    }

    @Test public void featureOffSkipped() {
        off.add("neel.nex.dlna/servers");
        NetworkSourceSlots.Entry e = new NetworkSourceSlots.Entry("neel.nex.dlna", lan(),
                source("a", "servers", Arrays.asList(row("1", "Laptop")), false));
        List<NetworkSourceSlots.Entry> act = active(e);
        assertTrue(act.isEmpty());
        NetworkSourceSlots.visible(act, null, true);
        assertTrue(visibleCalls.isEmpty());
    }

    @Test public void nullFeatureSkipped() {
        NetworkSourceSlots.Entry e = new NetworkSourceSlots.Entry("neel.nex.dlna", lan(),
                source("a", null, Arrays.asList(row("1", "Laptop")), false));
        assertTrue(active(e).isEmpty());
    }

    @Test public void nonImplementerSkipped() {
        NetworkSourceSlots.Entry e = new NetworkSourceSlots.Entry("neel.nex.other", lan(), null);
        assertTrue(active(e).isEmpty());
    }

    @Test public void twoSourcesBothShown() {
        List<MediaItem> rows = NetworkSourceSlots.rows(active(
                new NetworkSourceSlots.Entry("a.mod", lan(), source("a", "f", Arrays.asList(row("1", "Laptop")), false)),
                new NetworkSourceSlots.Entry("b.mod", lan(), source("b", "f", Arrays.asList(row("2", "NAS")), false))), null);
        assertEquals(2, rows.size());
        assertEquals("Laptop", rows.get(0).name);
        assertEquals("NAS", rows.get(1).name);
        assertEquals("b.mod", rows.get(1).sourceModuleId);
    }

    @Test public void throwingSourceSkipped() {
        List<MediaItem> rows = NetworkSourceSlots.rows(active(
                new NetworkSourceSlots.Entry("a.mod", lan(), source("a", "f", null, true)),
                new NetworkSourceSlots.Entry("b.mod", lan(), source("b", "f", Arrays.asList(row("2", "NAS")), false))), null);
        assertEquals(1, rows.size());
        assertEquals("NAS", rows.get(0).name);
    }

    @Test public void nullRowsSkipped() {
        List<MediaItem> rows = NetworkSourceSlots.rows(active(
                new NetworkSourceSlots.Entry("a.mod", lan(), source("a", "f", null, false))), null);
        assertTrue(rows.isEmpty());
    }

    @Test public void rowItemShape() {
        List<MediaItem> rows = NetworkSourceSlots.rows(active(new NetworkSourceSlots.Entry("neel.nex.dlna", lan(),
                source("a", "servers", Arrays.asList(row("uuid:1", "Laptop")), false))), null);
        MediaItem m = rows.get(0);
        assertTrue(m.isDirectory);
        assertFalse(m.isSmb);
        assertEquals("folder", m.kind);
        assertEquals("neel.nex.dlna", m.sourceModuleId);
        assertEquals("uuid:1", m.sourceRowId);
        assertEquals("DLNA", m.subLine);
        assertEquals("upnp://192.168.1.41:2869/x?ObjectID=0&uuid:1", m.uri);
    }

    @Test public void visibleReachesActiveSources() {
        List<NetworkSourceSlots.Entry> act = active(
                new NetworkSourceSlots.Entry("a.mod", lan(), source("a", "f", null, false)));
        NetworkSourceSlots.visible(act, null, true);
        NetworkSourceSlots.visible(act, null, false);
        assertEquals(Arrays.asList("a=true", "a=false"), visibleCalls);
    }

    @Test public void kindOverridesExtension() {
        MediaItem m = new MediaItem("Episode 3", "http://192.168.1.5/1", false, false, 0);
        m.kind = "video";
        assertTrue(m.isVideo());
        assertTrue(m.isMedia());
        assertFalse(m.isAudio());
    }

    @Test public void otherKindNotMedia() {
        MediaItem m = new MediaItem("a.mp4", "http://192.168.1.5/a.mp4", false, false, 0);
        m.kind = "other";
        assertFalse(m.isMedia());
    }

    @Test public void noKindUsesExtension() {
        assertTrue(new MediaItem("a.mkv", "/x/a.mkv", false, false, 0).isVideo());
        assertTrue(new MediaItem("a.flac", "/x/a.flac", false, false, 0).isAudio());
    }
}
