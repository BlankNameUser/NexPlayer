package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

/** Normal-play cast routing (5.4.11, VLC hasRenderer):
 *  a connected renderer routes normal play whatever the
 *  stage; no renderer stays local; Vault never casts. */
public class PlayerCastModeTest {

    @Test public void routesWhenRendererConnected() {
        assertTrue(PlayerCastMode.routes("TV|chromecast", false));
    }

    @Test public void localWithoutRenderer() {
        assertFalse(PlayerCastMode.routes("", false));
        assertFalse(PlayerCastMode.routes(null, false));
    }

    @Test public void vaultNeverCasts() {
        assertFalse(PlayerCastMode.routes("TV|chromecast", true));
    }

    @Test public void castSubtitlePicksVtt() {
        assertEquals("http://x/f.vtt", PlayerCastMode.castSubtitle(
                Arrays.asList("http://x/f.srt", "http://x/f.vtt")));
        assertEquals("", PlayerCastMode.castSubtitle(
                Collections.singletonList("http://x/f.srt")));
        assertEquals("", PlayerCastMode.castSubtitle(null));
    }

    @Test public void timeFormat() {
        assertEquals("0:00", PlayerCastMode.fmt(0));
        assertEquals("1:05", PlayerCastMode.fmt(65000));
        assertEquals("1:01:01", PlayerCastMode.fmt(3661000));
    }

    @Test public void remainingTime() {
        assertEquals("-0:00 left", PlayerCastMode.remaining(0, 0));
        assertEquals("-1:00 left", PlayerCastMode.remaining(60000, 120000));
        assertEquals("-0:00 left", PlayerCastMode.remaining(130000, 120000));
        assertEquals("-1:01:01 left",
                PlayerCastMode.remaining(0, 3661000));
    }

    @Test public void plainLocalPathIsCastable() {
        assertTrue(CastBridge.isCastableUri("/storage/Movies/f.mkv"));
        assertTrue(CastBridge.isCastableUri(
                "smb://192.168.1.1/sda1/f.mkv"));
        assertFalse(CastBridge.isCastableUri(""));
        assertFalse(CastBridge.isCastableUri(null));
    }
}
