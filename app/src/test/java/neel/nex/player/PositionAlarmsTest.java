package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import neel.nex.player.modules.host.ModuleHost;

/** 5.2 position alarm: fires once when playback reaches the target
 *  going forward, never on a seek jump, waits after a seek back. */
public class PositionAlarmsTest {

    private static final ModuleHost.PositionAlarm CB = (p, pos) -> {};

    private static List<String> ids(List<PositionAlarms.Fired> f) {
        List<String> out = new ArrayList<>();
        for (PositionAlarms.Fired x : f) out.add(x.moduleId + "@" + x.targetMs);
        return out;
    }

    @Test public void firesWhenReachedGoingForward() {
        PositionAlarms a = new PositionAlarms();
        a.arm("m", 5000, CB);
        assertTrue(a.tick(4960).isEmpty());
        assertTrue(a.tick(4980).isEmpty());
        assertEquals(1, a.tick(5000).size());
        assertFalse(a.armed());
    }

    @Test public void firesOnlyOnce() {
        PositionAlarms a = new PositionAlarms();
        a.arm("m", 5000, CB);
        a.tick(4980);
        a.tick(5000);
        assertTrue(a.tick(5020).isEmpty());
    }

    @Test public void jumpPastTargetDoesNotFire() {
        PositionAlarms a = new PositionAlarms();
        a.arm("m", 5000, CB);
        a.tick(1000);
        assertTrue(a.tick(9000).isEmpty());
        assertTrue(a.armed());
    }

    @Test public void firesAfterSeekBack() {
        PositionAlarms a = new PositionAlarms();
        a.arm("m", 5000, CB);
        a.tick(1000);
        a.tick(9000);
        assertTrue(a.tick(4990).isEmpty());
        assertEquals(1, a.tick(5010).size());
    }

    @Test public void targetBehindWaits() {
        PositionAlarms a = new PositionAlarms();
        a.tick(8000);
        a.arm("m", 5000, CB);
        assertTrue(a.tick(8020).isEmpty());
        assertTrue(a.tick(8040).isEmpty());
        assertTrue(a.armed());
    }

    @Test public void firstTickAfterArmOnlyRecords() {
        PositionAlarms a = new PositionAlarms();
        a.arm("m", 5000, CB);
        assertTrue(a.tick(5010).isEmpty());
        assertTrue(a.armed());
    }

    @Test public void rearmReplaces() {
        PositionAlarms a = new PositionAlarms();
        a.arm("m", 5000, CB);
        a.arm("m", 6000, CB);
        a.tick(4990);
        assertTrue(a.tick(5010).isEmpty());
        a.tick(5990);
        assertEquals(java.util.Collections.singletonList("m@6000"), ids(a.tick(6010)));
    }

    @Test public void clearAllAndNullCb() {
        PositionAlarms a = new PositionAlarms();
        a.arm("m", 5000, CB);
        a.arm("m", 5000, null);
        assertFalse(a.armed());
        a.arm("m", 5000, CB);
        a.arm("n", 7000, CB);
        a.clearAll();
        assertFalse(a.armed());
    }

    @Test public void twoModulesIndependent() {
        PositionAlarms a = new PositionAlarms();
        a.arm("m1", 5000, CB);
        a.arm("m2", 5000, CB);
        a.tick(4990);
        assertEquals(java.util.Arrays.asList("m1@5000", "m2@5000"), ids(a.tick(5010)));
    }

    @Test public void clearAllForgetsLastPosition() {
        PositionAlarms a = new PositionAlarms();
        a.tick(4990);
        a.clearAll();
        a.arm("m", 5000, CB);
        assertTrue(a.tick(5010).isEmpty());
    }

    @Test public void smallSeekPastTargetDoesNotFire() {
        PositionAlarms a = new PositionAlarms();
        a.arm("m", 5000, CB);
        a.tick(4900);
        a.seeked(5300);
        assertTrue(a.tick(5300).isEmpty());
        assertTrue(a.tick(5320).isEmpty());
        assertTrue(a.armed());
    }

    @Test public void firesAfterSmallSeekBack() {
        PositionAlarms a = new PositionAlarms();
        a.arm("m", 5000, CB);
        a.tick(5200);
        a.seeked(4990);
        a.tick(4990);
        assertEquals(1, a.tick(5010).size());
    }

    @Test public void laggingPositionAfterSeekDoesNotFire() {
        PositionAlarms a = new PositionAlarms();
        a.arm("m", 5000, CB);
        a.tick(4900);
        a.seeked(5300);
        assertTrue(a.tick(4920).isEmpty());   // getTime still reports the old place
        assertTrue(a.tick(5300).isEmpty());   // the seek lands past the target
        assertTrue(a.tick(5320).isEmpty());
        assertTrue(a.armed());
    }

    @Test public void seekThatNeverLandsStopsWaiting() {
        PositionAlarms a = new PositionAlarms();
        a.arm("m", 5000, CB);
        a.seeked(90000);                       // e.g. a refused seek
        long pos = 4000;
        for (int i = 0; i < PositionAlarms.SETTLE_TICKS; i++) { a.tick(pos); pos += 20; }
        a.tick(4990);
        assertEquals(1, a.tick(5010).size());
    }
}
