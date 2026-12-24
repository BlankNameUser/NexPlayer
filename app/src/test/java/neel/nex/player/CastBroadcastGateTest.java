package neel.nex.player;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 5.4.16: onState StackOverflowError recursion guard. */
public class CastBroadcastGateTest {
    @Test public void reentrantBroadcastIsQueuedNotNested() {
        CastBroadcastGate g = new CastBroadcastGate();
        assertTrue(g.begin("a"));
        // Listener synchronously re-broadcasts: refused,
        // marked pending instead of recursing.
        assertFalse(g.begin("b"));
        assertFalse(g.begin("c"));
        assertTrue(g.end()); // one posted retry
        assertTrue(g.begin("c")); // latest wins
        assertFalse(g.end());
    }

    @Test public void identicalStateDeduped() {
        CastBroadcastGate g = new CastBroadcastGate();
        assertTrue(g.begin("playing|1000"));
        assertFalse(g.end());
        assertFalse(g.begin("playing|1000"));
        assertTrue(g.begin("playing|1500"));
        assertFalse(g.end());
    }

    @Test public void forceBypassesDedupeNotReentrancy() {
        // 6.0.2: a listener registering while paused
        // (frozen position, identical tick key) must still
        // get one delivery; force never nests a broadcast.
        CastBroadcastGate g = new CastBroadcastGate();
        assertTrue(g.begin("paused|1000"));
        assertFalse(g.end());
        assertFalse(g.begin("paused|1000"));
        assertTrue(g.begin("paused|1000", true));
        assertFalse(g.begin("playing|1000", true));
        assertTrue(g.end()); // reentrant marked pending
        assertTrue(g.begin("playing|1000"));
        assertFalse(g.end());
    }

    @Test public void selfCallingListenerTerminates() {
        CastBroadcastGate g = new CastBroadcastGate();
        int[] depth = {0};
        Runnable[] listener = new Runnable[1];
        listener[0] = () -> {
            depth[0]++;
            if (g.begin("s" + depth[0])) {
                listener[0].run(); // synchronous re-entry
                g.end();
            }
        };
        listener[0].run();
        assertTrue(depth[0] <= 2);
    }
}
