package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import neel.nex.player.CastStateMachine.Event;
import neel.nex.player.CastStateMachine.State;

/** §7 state machine: every transition row, dropped rows,
 *  generation stale-drop basis, control gating matrix. */
public class CastStateMachineTest {
    private CastStateMachine selected() {
        CastStateMachine m = new CastStateMachine();
        assertTrue(m.transition(Event.START_DISCOVERY));
        assertTrue(m.transition(Event.DEVICE_SELECTED));
        return m;
    }

    private CastStateMachine playing() {
        CastStateMachine m = selected();
        assertTrue(m.transition(Event.LOAD));
        assertTrue(m.transition(Event.BUFFERING));
        assertTrue(m.transition(Event.PLAYING));
        return m;
    }

    @Test public void happyPathAndConnectedOnlyWhenReal() {
        CastStateMachine m = new CastStateMachine();
        assertEquals(State.IDLE, m.state());
        assertFalse(m.connected());
        assertTrue(m.transition(Event.START_DISCOVERY));
        assertEquals("discovering", m.stageName());
        assertTrue(m.transition(Event.DEVICE_SELECTED));
        assertEquals(State.SELECTED, m.state());
        // Selected is NOT connected (gap G3).
        assertFalse(m.connected());
        assertTrue(m.transition(Event.LOAD));
        assertFalse(m.connected());
        assertTrue(m.transition(Event.BUFFERING));
        assertTrue(m.connected());
        assertTrue(m.transition(Event.PLAYING));
        assertTrue(m.connected());
        assertTrue(m.transition(Event.PAUSED));
        // Paused is still connected (5.4.7 said false, wrong).
        assertTrue(m.connected());
        assertTrue(m.transition(Event.PLAYING));
        assertTrue(m.transition(Event.END_REACHED));
        assertEquals(State.ENDED, m.state());
        assertTrue(m.transition(Event.STOP));
        assertTrue(m.transition(Event.STOPPED));
        assertEquals(State.IDLE, m.state());
    }

    @Test public void loadWhileLoadingOrBufferingDropped() {
        CastStateMachine m = selected();
        assertTrue(m.transition(Event.LOAD));
        assertFalse(m.canLoad());
        assertFalse(m.transition(Event.LOAD));
        assertTrue(m.transition(Event.BUFFERING));
        assertFalse(m.transition(Event.LOAD));
        // Generation did not move for the dropped loads.
        int gen = m.generation();
        assertFalse(m.transition(Event.LOAD));
        assertEquals(gen, m.generation());
    }

    @Test public void generationBumpsOnSelectLoadStop() {
        CastStateMachine m = new CastStateMachine();
        int g0 = m.generation();
        m.transition(Event.START_DISCOVERY);
        assertEquals(g0, m.generation());
        m.transition(Event.DEVICE_SELECTED);
        assertEquals(g0 + 1, m.generation());
        m.transition(Event.LOAD);
        assertEquals(g0 + 2, m.generation());
        m.transition(Event.BUFFERING);
        m.transition(Event.PLAYING);
        assertEquals(g0 + 2, m.generation());
        m.transition(Event.STOP);
        assertEquals(g0 + 3, m.generation());
    }

    @Test public void errorRetryAndDeviceLostRows() {
        CastStateMachine m = selected();
        m.transition(Event.LOAD);
        assertTrue(m.transition(Event.ERROR));
        assertEquals(State.ERROR, m.state());
        // Retry from error loads again (same player upstream).
        assertTrue(m.canLoad());
        assertTrue(m.transition(Event.LOAD));
        m.transition(Event.BUFFERING);
        m.transition(Event.PLAYING);
        assertTrue(m.transition(Event.DEVICE_LOST));
        assertEquals("device-lost", m.stageName());
        assertFalse(m.canLoad());
        assertTrue(m.transition(Event.DEVICE_SELECTED));
        assertEquals(State.SELECTED, m.state());
    }

    @Test public void illegalTransitionsDropped() {
        CastStateMachine m = new CastStateMachine();
        assertFalse(m.transition(Event.LOAD));
        assertFalse(m.transition(Event.PLAYING));
        assertFalse(m.transition(Event.STOP));
        assertFalse(m.transition(Event.DEVICE_LOST));
        CastStateMachine p = playing();
        assertFalse(p.transition(Event.START_DISCOVERY));
        assertFalse(p.transition(Event.STOPPED));
        assertFalse(p.transition(Event.DEVICE_SELECTED)
                && p.state() == State.LOADING);
    }

    @Test public void controlGatingMatrix() {
        CastStateMachine m = selected();
        assertFalse(m.canPlay());
        assertFalse(m.canPause());
        assertFalse(m.canSeek());
        assertTrue(m.canVolume());
        assertTrue(m.canStop());
        assertFalse(m.ticking());

        m.transition(Event.LOAD);
        assertFalse(m.canPause());
        assertTrue(m.canVolume());
        m.transition(Event.BUFFERING);
        assertTrue(m.canPause());
        assertTrue(m.canSeek()); // 5.4.18 buffering seek
        assertTrue(m.ticking());
        m.transition(Event.PLAYING);
        assertFalse(m.canPlay());
        assertTrue(m.canPause());
        assertTrue(m.canSeek());
        m.transition(Event.PAUSED);
        assertTrue(m.canPlay());
        assertFalse(m.canPause());
        assertTrue(m.canSeek());
        assertTrue(m.ticking());
        m.transition(Event.END_REACHED);
        assertFalse(m.canPlay());
        assertTrue(m.canLoad()); // replay
        assertFalse(m.ticking());
    }

    @Test public void deviceSequencePlayingBufferingPaused() {
        // Exact 5.4.7 device sequence, incl. the pause landing
        // while buffering; connected throughout, controls live.
        CastStateMachine m = playing();
        assertTrue(m.transition(Event.BUFFERING));
        assertTrue(m.connected());
        assertTrue(m.transition(Event.PAUSED));
        assertEquals(State.PAUSED, m.state());
        assertTrue(m.connected());
        assertTrue(m.canPlay());
        assertTrue(m.canSeek());
        assertTrue(m.canVolume());
        assertTrue(m.ticking());
        // Resume may buffer before it plays.
        assertTrue(m.transition(Event.BUFFERING));
        assertTrue(m.transition(Event.PLAYING));
        assertTrue(m.connected());
    }

    @Test public void pauseDuringLoading() {
        CastStateMachine m = selected();
        assertTrue(m.transition(Event.LOAD));
        assertTrue(m.transition(Event.PAUSED));
        assertTrue(m.connected());
        assertTrue(m.transition(Event.PLAYING));
    }
}
