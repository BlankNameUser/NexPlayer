package neel.nex.player.modules.abrepeat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** A-B loop rules: the tap cycle, B at least 500 ms after A, the
 *  past-B safety net, and chip time text. */
public class AbLoopTest {

    @Test public void tapCycle() {
        AbLoop l = new AbLoop();
        assertEquals(AbLoop.Tap.SET_A, l.tap(1000));
        assertEquals(1000, l.a());
        assertFalse(l.looping());
        assertEquals(AbLoop.Tap.SET_B, l.tap(3000));
        assertTrue(l.looping());
        assertEquals(3000, l.b());
        assertEquals(AbLoop.Tap.CLEARED, l.tap(5000));
        assertEquals(-1, l.a());
        assertEquals(-1, l.b());
        assertFalse(l.looping());
    }

    @Test public void bTooEarlyKeepsA() {
        AbLoop l = new AbLoop();
        l.tap(1000);
        assertEquals(AbLoop.Tap.B_TOO_EARLY, l.tap(1400));
        assertEquals(1000, l.a());
        assertFalse(l.looping());
        assertEquals(AbLoop.Tap.B_TOO_EARLY, l.tap(500));
        assertEquals(AbLoop.Tap.SET_B, l.tap(1500));
    }

    @Test public void pastBRule() {
        AbLoop l = new AbLoop();
        l.tap(1000);
        l.tap(3000);
        assertFalse(l.pastB(3300));
        assertTrue(l.pastB(3301));
        assertFalse(l.pastB(2000));
        l.reset();
        assertFalse(l.pastB(9000));
        assertFalse(l.looping());
        assertEquals(-1, l.a());
    }

    @Test public void timeText() {
        assertEquals("0:00.0", AbLoop.time(0));
        assertEquals("1:23.4", AbLoop.time(83_456));
        assertEquals("1:02:03.9", AbLoop.time(3_723_900));
        assertEquals("0:00.0", AbLoop.time(-5));
    }
}
