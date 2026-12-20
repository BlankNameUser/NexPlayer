package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

import neel.nex.player.modules.host.ModuleHost;

/** 5.3 LAN media (permission "lan-media"): kind of a UPnP entry, stable
 *  server id, which URIs may be listed, and the permission gate. Values
 *  from the 20 Dec spike (Windows media streaming). */
public class LanMediaTest {
    private static final String SERVER = "upnp://192.168.1.41:2869/upnphost/udhisapi.dll?control="
            + "uuid:bf1c57c4-02e4-43e1-8681-286f6691c850+urn:upnp-org:serviceId:ContentDirectory&ObjectID=0";

    @Test public void directoryIsFolder() {
        assertEquals("folder", LanMedia.kindOf(true, "Movies", SERVER, null, null));
    }

    @Test public void extensionlessTitleVideoByUri() {
        assertEquals("video", LanMedia.kindOf(false, "Screen Recording 2025-11-10 191714",
                "http://192.168.1.41:10243/WMPNSSv4/1341411112/1_OC0yOTY.mp4", "[Unknown Author]", null));
    }

    @Test public void imageIsOther() {
        assertEquals("other", LanMedia.kindOf(false, "img20",
                "http://192.168.1.41:10243/WMPNSSv4/1341411112/1_Qi0xNTI.jpg", null, null));
    }

    @Test public void titleExtensionWins() {
        assertEquals("audio", LanMedia.kindOf(false, "song.flac", "http://192.168.1.5/a/1_x.mp4", null, null));
    }

    @Test public void noExtensionWithAlbumIsAudio() {
        assertEquals("audio", LanMedia.kindOf(false, "bg music electronic loop",
                "http://192.168.1.41:10243/WMPNSSv4/1341411112/1_NC0yNjc", "[Unknown Artist]", "[Unknown Album]"));
    }

    @Test public void noExtensionNoMetaIsVideo() {
        assertEquals("video", LanMedia.kindOf(false, "Episode 3", "http://192.168.1.5:8200/MediaItems/22", null, null));
    }

    @Test public void queryDoesNotCountAsExtension() {
        assertEquals("video", LanMedia.kindOf(false, "Clip", "http://192.168.1.5/get?file=a.jpg&x=1", null, null));
    }

    @Test public void serverIdIsUdn() {
        assertEquals("uuid:bf1c57c4-02e4-43e1-8681-286f6691c850",
                LanMedia.serverId("uuid:bf1c57c4-02e4-43e1-8681-286f6691c850", SERVER));
    }

    @Test public void serverIdStableAcrossAddress() {
        String moved = SERVER.replace("192.168.1.41", "192.168.1.77");
        assertEquals(LanMedia.serverId(null, SERVER), LanMedia.serverId(null, moved));
    }

    @Test public void serverIdFallsBackToUri() {
        assertEquals("upnp://10.0.0.2:8200/rootDesc.xml", LanMedia.serverId("", "upnp://10.0.0.2:8200/rootDesc.xml"));
    }

    @Test public void serverNameTrimmed() {
        assertEquals("CHITRARTH-LAPII: someone@gmail.com", LanMedia.serverName("CHITRARTH-LAPII: someone@gmail.com:"));
        assertEquals("Jellyfin", LanMedia.serverName("  Jellyfin "));
        assertEquals("Media server", LanMedia.serverName(null));
    }

    @Test public void listableOnlyLan() {
        assertTrue(LanMedia.listable(SERVER));
        assertTrue(LanMedia.listable("http://192.168.1.41:10243/WMPNSSv4/1/1_OC0yOTY.mp4"));
        assertTrue(LanMedia.listable("upnp://10.1.2.3:8200/x"));
        assertTrue(LanMedia.listable("upnp://172.20.0.5/x"));
        assertTrue(LanMedia.listable("upnp://169.254.10.1/x"));
        assertTrue(LanMedia.listable("upnp://[fe80::1]:8200/x"));
        assertFalse(LanMedia.listable("upnp://172.32.0.5/x"));
        assertFalse(LanMedia.listable("http://8.8.8.8/x"));
        assertFalse(LanMedia.listable("upnp://example.com/x"));
        assertFalse(LanMedia.listable("upnp://user@192.168.1.41/x"));
        assertFalse(LanMedia.listable("file:///sdcard/x"));
        assertFalse(LanMedia.listable("smb://192.168.1.41/share"));
        assertFalse(LanMedia.listable(""));
        assertFalse(LanMedia.listable(null));
    }

    @Test public void noPermissionDiscoveryIsNoop() {
        HostBridge h = new HostBridge("neel.nex.dlna", Collections.<String>emptyList());
        final int[] calls = {0};
        ModuleHost.LanDiscovery d = h.lanStartDiscovery(null, new ModuleHost.LanDiscoveryListener() {
            @Override public void onServerFound(ModuleHost.LanServer s) { calls[0]++; }
            @Override public void onServerLost(String id) { calls[0]++; }
        });
        d.stop();
        assertEquals(0, calls[0]);
    }

    @Test public void noPermissionListErrors() {
        HostBridge h = new HostBridge("neel.nex.dlna", Collections.<String>emptyList());
        final Object[] got = new Object[2];
        h.lanList(null, SERVER, (entries, error) -> { got[0] = entries; got[1] = error; });
        assertNull(got[0]);
        assertEquals("Not allowed", got[1]);
    }

    @Test public void notListableErrors() {
        List<String> perms = Arrays.asList("lan-media");
        HostBridge h = new HostBridge("neel.nex.dlna", perms);
        final Object[] got = new Object[2];
        h.lanList(null, "http://8.8.8.8/x", (entries, error) -> { got[0] = entries; got[1] = error; });
        assertNull(got[0]);
        assertEquals("Can't reach this server", got[1]);
    }

    /** On the phone a folder listing failed ("No response from
     *  browse() action") whenever it had to start UPnP from scratch:
     *  opening a server leaves Network, which stops the search. The
     *  listing keeps the shared discoverer up until it answers. */
    @Test public void listingHoldsUpnpUntilAnswered() throws Exception {
        String s = NetworkRowsGuardTest.src("LanMedia.java");
        int a = s.indexOf("static void list(");
        int b = s.indexOf("private static List<ModuleHost.LanEntry> listBlocking");
        String list = s.substring(a, b);
        int hold = list.indexOf("holdDiscovery(");
        int thread = list.indexOf("new Thread(");
        assertTrue("hold taken before the listing starts", hold >= 0 && hold < thread);
        assertTrue("hold released after the answer", list.indexOf("release(hold)") > thread);
    }
}
