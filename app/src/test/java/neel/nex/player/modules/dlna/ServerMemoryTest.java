package neel.nex.player.modules.dlna;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

import neel.nex.player.modules.host.NexModuleNetworkSource.NetworkRow;

public class ServerMemoryTest {
    static final String U1 = "upnp://192.168.1.41:2869/a?ObjectID=0";
    static final String U2 = "upnp://192.168.1.42:2869/a?ObjectID=0";

    private static ServerMemory one() {
        ServerMemory m = new ServerMemory();
        m.found("id1", "Laptop", U1, 1);
        return ServerMemory.load(m.save());
    }

    /** Windows names its media server "PC: account"; when the account
     *  is an email it is dropped so the address never shows. */
    @Test public void windowsAccountEmailDropped() {
        assertEquals("CHITRARTH-LAPII", ServerMemory.displayName("CHITRARTH-LAPII: someone@example.com"));
        assertEquals("Plex: Living Room", ServerMemory.displayName("Plex: Living Room"));
        assertEquals("Laptop", ServerMemory.displayName(" Laptop "));
        assertEquals("Media server", ServerMemory.displayName(""));
        assertEquals("Media server", ServerMemory.displayName(": a@b.c"));
        ServerMemory m = new ServerMemory();
        m.found("id1", "PC: a@b.c", U1, 1);
        assertEquals("PC", m.nameFor(U1));
    }

    /** A name saved by 1.0.0 (with the email) is shortened on load. */
    @Test public void savedLongNameShortenedOnLoad() {
        ServerMemory m = new ServerMemory();
        m.found("id1", "Laptop", U1, 1);
        String json = m.save().replace("Laptop", "PC: a@b.c");
        assertEquals("PC", ServerMemory.load(json).nameFor(U1));
    }

    @Test public void rememberedShowAtOnce() {
        ServerMemory m = one();
        m.searchStarted(0);
        List<NetworkRow> rows = m.rows(0);
        assertEquals(1, rows.size());
        assertEquals("DLNA", rows.get(0).subtitle);
        assertEquals("Laptop", rows.get(0).title);
        assertEquals(U1, rows.get(0).folderUri);
    }

    @Test public void notFoundAfter8s() {
        ServerMemory m = one();
        m.searchStarted(0);
        assertEquals("DLNA", m.rows(7_999).get(0).subtitle);
        assertEquals("DLNA \u00b7 Not found", m.rows(8_000).get(0).subtitle);
        assertEquals(8_000, ServerMemory.NOT_FOUND_MS);
    }

    @Test public void lateFoundClearsNotFound() {
        ServerMemory m = one();
        m.searchStarted(0);
        assertEquals("DLNA \u00b7 Not found", m.rows(8_500).get(0).subtitle);
        m.found("id1", "Laptop", U1, 9_000);
        assertEquals("DLNA", m.rows(9_000).get(0).subtitle);
    }

    @Test public void newSearchForgetsLastSearchesFinds() {
        ServerMemory m = new ServerMemory();
        m.searchStarted(0);
        m.found("id1", "Laptop", U1, 1);
        m.searchStarted(100_000);
        assertEquals("DLNA \u00b7 Not found", m.rows(108_000).get(0).subtitle);
    }

    @Test public void lostShowsNotFoundAfterWindow() {
        ServerMemory m = new ServerMemory();
        m.searchStarted(0);
        m.found("id1", "Laptop", U1, 1);
        m.lost("id1");
        assertEquals("DLNA", m.rows(1_000).get(0).subtitle);
        assertEquals("DLNA \u00b7 Not found", m.rows(9_000).get(0).subtitle);
    }

    @Test public void duplicateFoundOneRow() {
        ServerMemory m = new ServerMemory();
        m.found("id1", "Laptop", U1, 1);
        m.found("id1", "Laptop-2", U2, 2);
        assertEquals(1, m.rows(3).size());
        assertEquals("Laptop-2", m.rows(3).get(0).title);
        assertEquals(U2, m.rows(3).get(0).folderUri);
    }

    @Test public void sortedByName() {
        ServerMemory m = new ServerMemory();
        m.found("1", "b", U1, 1);
        m.found("2", "A", U1, 1);
        m.found("3", "c", U1, 1);
        List<NetworkRow> r = m.rows(1);
        assertEquals("A", r.get(0).title);
        assertEquals("b", r.get(1).title);
        assertEquals("c", r.get(2).title);
    }

    @Test public void forgetRemoves() {
        ServerMemory m = one();
        m.forget("id1");
        assertTrue(m.rows(0).isEmpty());
    }

    @Test public void forgottenComesBackWhenFound() {
        ServerMemory m = one();
        m.forget("id1");
        m.found("id1", "Laptop", U1, 5);
        assertEquals(1, m.rows(5).size());
    }

    @Test public void saveLoadRoundTrip() {
        ServerMemory m = one();
        ServerMemory back = ServerMemory.load(m.save());
        assertEquals("id1", back.rows(0).get(0).id);
        assertEquals("Laptop", back.rows(0).get(0).title);
        assertEquals(U1, back.rows(0).get(0).folderUri);
    }

    @Test public void corruptSavedIsEmpty() {
        assertTrue(ServerMemory.load("{not json").rows(0).isEmpty());
        assertTrue(ServerMemory.load(null).rows(0).isEmpty());
        assertTrue(ServerMemory.load("[{\"id\":\"x\"}]").rows(0).isEmpty()); // no uri
    }

    @Test public void nameForUri() {
        ServerMemory m = one();
        assertEquals("Laptop", m.nameFor(U1));
        assertEquals("Laptop", m.nameFor("upnp://192.168.1.41:2869/a?ObjectID=64"));
        assertEquals(null, m.nameFor("upnp://10.0.0.9/x"));
    }
}
