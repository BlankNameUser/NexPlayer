package neel.nex.player;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 6.0.2 stale-event latch: queued sout events after a
 *  play/pause command must not flip the machine (and
 *  both icons) back to the pre-command state. */
public class CastIntentLatchTest {

    @Test public void pauseIntentIgnoresStalePlaying() {
        CastIntentLatch l = new CastIntentLatch();
        l.command(false, 1000);
        // Confirming Paused applies but does not clear:
        // the stale Buffering can land after it.
        assertFalse(l.ignorePausedEvent(1100));
        assertTrue(l.ignorePlayingEvent(1200));
        assertTrue(l.ignorePlayingEvent(2000));
        assertFalse(l.allowProgressPromotion(2000));
    }

    @Test public void playIntentIgnoresStalePaused() {
        CastIntentLatch l = new CastIntentLatch();
        l.command(true, 1000);
        assertFalse(l.ignorePlayingEvent(1100));
        assertTrue(l.ignorePausedEvent(1200));
        assertTrue(l.allowProgressPromotion(1200));
    }

    @Test public void latchExpires() {
        CastIntentLatch l = new CastIntentLatch();
        l.command(false, 1000);
        long after = 1000 + CastIntentLatch.WINDOW_MS + 1;
        assertFalse(l.active(after));
        assertFalse(l.ignorePlayingEvent(after));
        assertTrue(l.allowProgressPromotion(after));
    }

    @Test public void oppositeCommandAndClearWin() {
        CastIntentLatch l = new CastIntentLatch();
        l.command(false, 1000);
        l.command(true, 1500);
        assertFalse(l.ignorePlayingEvent(1600));
        assertTrue(l.ignorePausedEvent(1600));
        l.clear();
        assertFalse(l.ignorePausedEvent(1600));
        assertFalse(l.ignorePlayingEvent(1600));
    }

    @Test public void noLatchAllowsEverything() {
        CastIntentLatch l = new CastIntentLatch();
        assertFalse(l.ignorePlayingEvent(0));
        assertFalse(l.ignorePausedEvent(0));
        assertTrue(l.allowProgressPromotion(0));
    }
}
