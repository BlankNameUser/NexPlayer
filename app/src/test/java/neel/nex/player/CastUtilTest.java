package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Cast helpers (host 5.4.13; moved with the UI from the Cast module): the §7 control-gating matrix and
 *  diagnostics redaction. Source resolution/load routing
 *  moved host-side with the VLC-style flow. */
public class CastUtilTest {

    @Test public void gatingMatrix() {
        assertTrue(CastUtil.canPlay("paused"));
        for (String s : new String[]{"idle", "discovering", "selected",
                "loading", "buffering", "playing", "ended", "error",
                "device-lost"})
            assertFalse("canPlay " + s, CastUtil.canPlay(s));
        assertTrue(CastUtil.canPause("playing"));
        assertTrue(CastUtil.canPause("buffering"));
        for (String s : new String[]{"idle", "selected", "loading",
                "paused", "ended", "error", "device-lost"})
            assertFalse("canPause " + s, CastUtil.canPause(s));
        assertTrue(CastUtil.canSeek("playing", 1000));
        assertTrue(CastUtil.canSeek("paused", 1000));
        assertTrue(CastUtil.canSeek("buffering", 1000)); // 5.4.18
        assertFalse(CastUtil.canSeek("playing", 0));
        for (String s : new String[]{"selected", "loading",
                "buffering", "playing", "paused"})
            assertTrue("canVolume " + s, CastUtil.canVolume(s));
        for (String s : new String[]{"idle", "discovering", "ended",
                "error", "device-lost"})
            assertFalse("canVolume " + s, CastUtil.canVolume(s));
        for (String s : new String[]{"selected", "ended", "error",
                "playing", "paused"})
            assertTrue("canLoad " + s, CastUtil.canLoad(s));
        for (String s : new String[]{"idle", "discovering", "loading",
                "buffering", "device-lost"})
            assertFalse("canLoad " + s, CastUtil.canLoad(s));
        assertEquals("selected",
                CastUtil.effectiveState("idle", "selected"));
        assertEquals("discovering",
                CastUtil.effectiveState("idle", "discovering"));
        assertEquals("device-lost",
                CastUtil.effectiveState("error", "device-lost"));
        assertEquals("paused",
                CastUtil.effectiveState("paused", "paused"));
        assertEquals("idle",
                CastUtil.effectiveState("idle", "stopping"));
        assertEquals("playing",
                CastUtil.effectiveState("playing", ""));
        assertEquals("idle", CastUtil.effectiveState(null, null));
        assertTrue(CastUtil.isSelectedPlus("paused"));
        assertTrue(CastUtil.isSelectedPlus("selected"));
        assertTrue(CastUtil.isSelectedPlus("device-lost"));
        assertFalse(CastUtil.isSelectedPlus("discovering"));
        assertFalse(CastUtil.isSelectedPlus("idle"));
    }

    @Test public void playPauseLabelAndEnabled() {
        assertEquals("Pause", CastUtil.playPauseLabel("playing"));
        assertEquals("Pause", CastUtil.playPauseLabel("buffering"));
        assertEquals("Play", CastUtil.playPauseLabel("paused"));
        assertEquals("Play", CastUtil.playPauseLabel("ended"));
        assertTrue(CastUtil.playPauseEnabled("paused"));
        assertTrue(CastUtil.playPauseEnabled("playing"));
        assertFalse(CastUtil.playPauseEnabled("error"));
        assertFalse(CastUtil.playPauseEnabled("ended"));
        assertFalse(CastUtil.playPauseEnabled("selected"));
    }

    @Test public void redaction() {
        assertEquals("smb://***@192.168.1.1/share/f.mkv",
                CastUtil.redact("smb://user:pass@192.168.1.1/share/f.mkv"));
        assertEquals("token=***",
                CastUtil.redact("token=abc123"));
        assertEquals("", CastUtil.redact(null));
    }

    @Test public void timeFormat() {
        assertEquals("0:00", CastUtil.time(0));
        assertEquals("1:05", CastUtil.time(65000));
        assertEquals("1:01:01", CastUtil.time(3661000));
        assertEquals("0:00", CastUtil.time(-5));
    }
}
