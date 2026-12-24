package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

import neel.nex.player.modules.host.ModuleHost;

/** 5.4 Cast bridge contract: permission gate, load-parameter
 *  normalisation, against a fake backend (the real one is
 *  CastVlcEngine over libVLC and needs a TV). */
public class CastBridgeTest {
    private static final Context CTX = new ContextWrapper(null);

    private static final class FakeBackend implements CastBridge.Backend {
        final List<String> calls = new ArrayList<>();
        CastBridge.LoadParams loaded;
        double volume = -1;
        long seek = -1;
        @Override public ModuleHost.CastSearch startDiscovery(
                Context c, String id, ModuleHost.CastListener l) {
            calls.add("discover:" + id);
            return () -> calls.add("search-stop");
        }
        @Override public boolean registerListener(Context c, String id,
                ModuleHost.CastListener l) {
            calls.add("register:" + id);
            return true;
        }
        @Override public boolean connect(Context c, String deviceId) {
            calls.add("connect:" + deviceId);
            return true;
        }
        @Override public boolean load(Context c, CastBridge.LoadParams p) {
            calls.add("load");
            loaded = p;
            return true;
        }
        @Override public boolean play(Context c) {
            calls.add("play"); return true;
        }
        @Override public boolean pause(Context c) {
            calls.add("pause"); return true;
        }
        @Override public boolean seek(Context c, long positionMs) {
            calls.add("seek"); seek = positionMs; return true;
        }
        @Override public boolean setVolume(Context c, double v) {
            calls.add("volume"); volume = v; return true;
        }
        @Override public boolean stop(Context c) {
            calls.add("stop"); return true;
        }
        @Override public Object releaseToken() { return null; }
        @Override public boolean awaitRelease(Object token,
                long timeoutMs) { return true; }
        @Override public ModuleHost.CastState state(Context c) {
            calls.add("state");
            return new ModuleHost.CastState(false, "", "", "idle",
                    0, 0, -1, false, 0, "");
        }
    }

    private static final ModuleHost.CastListener LISTENER =
            new ModuleHost.CastListener() {
        @Override public void onDevices(
                List<ModuleHost.CastDevice> devices) {}
        @Override public void onState(ModuleHost.CastState state) {}
    };

    @Test public void withoutCastPermissionNothingReachesBackend() {
        FakeBackend fake = new FakeBackend();
        CastBridge bridge = new CastBridge("neel.nex.cast",
                Arrays.asList("item-actions", "player-controls"), fake);
        assertFalse(bridge.allowed());
        assertNotNull(bridge.startDiscovery(CTX, LISTENER));
        assertFalse(bridge.registerListener(CTX, LISTENER));
        assertFalse(bridge.connect(CTX, "route-1"));
        assertFalse(bridge.load(CTX, "http://192.168.1.2:9/v.mp4",
                "video/mp4", "T", 0, "", ""));
        assertFalse(bridge.play(CTX));
        assertFalse(bridge.pause(CTX));
        assertFalse(bridge.seek(CTX, 1000));
        assertFalse(bridge.setVolume(CTX, 0.5));
        assertFalse(bridge.stop(CTX));
        assertNull(bridge.state(CTX));
        assertTrue("backend untouched: " + fake.calls,
                fake.calls.isEmpty());
    }

    @Test public void withCastPermissionCallsDelegate() {
        FakeBackend fake = new FakeBackend();
        CastBridge bridge = new CastBridge("neel.nex.cast",
                Collections.singletonList("cast"), fake);
        assertTrue(bridge.allowed());
        bridge.startDiscovery(CTX, LISTENER).stop();
        assertTrue(bridge.registerListener(CTX, LISTENER));
        assertTrue(bridge.connect(CTX, "route-1"));
        assertFalse(bridge.connect(CTX, ""));
        assertTrue(bridge.play(CTX));
        assertTrue(bridge.pause(CTX));
        assertTrue(bridge.seek(CTX, -500));
        assertEquals(0, fake.seek);
        assertTrue(bridge.setVolume(CTX, 1.7));
        assertEquals(1.0, fake.volume, 0.0);
        assertTrue(bridge.setVolume(CTX, -0.2));
        assertEquals(0.0, fake.volume, 0.0);
        assertTrue(bridge.stop(CTX));
        assertNotNull(bridge.state(CTX));
        assertEquals(Arrays.asList("discover:neel.nex.cast",
                "search-stop", "register:neel.nex.cast",
                "connect:route-1", "play", "pause", "seek",
                "volume", "volume", "stop", "state"), fake.calls);
    }

    @Test public void loadParamsNormalised() {
        FakeBackend fake = new FakeBackend();
        CastBridge bridge = new CastBridge("neel.nex.cast",
                Collections.singletonList("cast"), fake);
        // contentType/subtitleType are ignored (VLC route has
        // no MIME type); negative start clamped, title trimmed,
        // subtitle URI kept as the original sidecar URI.
        assertTrue(bridge.load(CTX,
                "content://media/external/video/1",
                "application/octet-stream", "  Movie  ", -100,
                "content://media/external/file/2", "text/vtt"));
        assertEquals("content://media/external/video/1",
                fake.loaded.url);
        assertEquals("Movie", fake.loaded.title);
        assertEquals(0, fake.loaded.startPositionMs);
        assertEquals("content://media/external/file/2",
                fake.loaded.subtitleUrl);
        // Explicit start kept; no subtitle stays empty.
        assertTrue(bridge.load(CTX, "https://example.com/live.m3u8",
                "", "Live", 5000, "", ""));
        assertEquals(5000, fake.loaded.startPositionMs);
        assertEquals("", fake.loaded.subtitleUrl);
        // A non-castable subtitle URI is dropped, load proceeds.
        assertTrue(bridge.load(CTX, "http://192.168.1.2/v.mp4",
                "", "T", 0, "javascript:alert(1)", ""));
        assertEquals("", fake.loaded.subtitleUrl);
    }

    @Test public void loadAcceptsVlcSchemesRefusesOthers() {
        FakeBackend fake = new FakeBackend();
        CastBridge bridge = new CastBridge("neel.nex.cast",
                Collections.singletonList("cast"), fake);
        for (String bad : new String[]{null, "", "  ",
                "javascript:alert(1)"}) {
            assertFalse(String.valueOf(bad),
                    bridge.load(CTX, bad, "", "T", 0, "", ""));
        }
        assertTrue(fake.calls.isEmpty());
        // Original media uris exactly as VLC Android casts.
        // Plain local path too: normal local play hands the
        // player a path, and it must cast (5.4.9).
        for (String ok : new String[]{"/storage/movie.mp4",
                "smb://h/s/m.mp4",
                "file:///sdcard/m.mp4", "content://media/1",
                "ftp://host/movie.mp4"}) {
            assertTrue(ok, bridge.load(CTX, ok, "", "T", 0, "", ""));
        }
    }

    @Test public void volumeClamping() {
        assertEquals(0.0, CastBridge.clampVolume(Double.NaN), 0.0);
        assertEquals(0.0, CastBridge.clampVolume(-1), 0.0);
        assertEquals(1.0, CastBridge.clampVolume(2), 0.0);
        assertEquals(0.4, CastBridge.clampVolume(0.4), 0.0);
    }
}
