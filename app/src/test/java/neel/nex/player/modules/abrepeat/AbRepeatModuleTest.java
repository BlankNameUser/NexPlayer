package neel.nex.player.modules.abrepeat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import neel.nex.player.modules.host.ModuleHost;

/** A-B Repeat against a recording fake host: the loop seeks back at B,
 *  survives seeks inside A-B, returns from past B, stops on clear and
 *  on a new file; frame buttons step. */
public class AbRepeatModuleTest {

    private final List<String> calls = new ArrayList<>();
    private final List<String> chips = new ArrayList<>();
    private ModuleHost.PositionAlarm armed;
    private long position;
    private AbRepeatModule m;

    @Before public void setUp() {
        ModuleHost fake = (ModuleHost) Proxy.newProxyInstance(
                ModuleHost.class.getClassLoader(), new Class<?>[]{ModuleHost.class},
                (proxy, method, args) -> {
                    String n = method.getName();
                    switch (n) {
                        case "playerPosition": return position;
                        case "playerStepFrame":
                            calls.add(n + " " + args[1]);
                            return -1L;
                        case "playerShowChip":
                            chips.add((String) args[1]);
                            return true;
                        case "playerSeek":
                            calls.add(n + " " + args[1]);
                            return true;
                        case "playerNotifyAt":
                            armed = (ModuleHost.PositionAlarm) args[2];
                            calls.add(n + " " + args[1] + (args[2] == null ? " null" : " alarm"));
                            return true;
                        default: break;
                    }
                    Class<?> r = method.getReturnType();
                    if (r == boolean.class) return true;
                    if (r == long.class) return 0L;
                    if (r == int.class) return 0;
                    if (r == float.class) return 0f;
                    return null;
                });
        m = new AbRepeatModule();
        m.onLoad(fake);
        m.onPlayerScreenStart(null, "/v/a.mkv", "a");
    }

    private void tapAb(long pos) {
        position = pos;
        m.onToolButton(null, AbRepeatModule.B_AB);
    }

    private void looping() {
        tapAb(1000);
        tapAb(3000);
    }

    @Test public void setAThenBStartsLoop() {
        tapAb(1000);
        assertEquals("A 0:01.0", chips.get(0));
        tapAb(3000);
        assertEquals("Loop 0:01.0\u20130:03.0", chips.get(1));
        assertTrue(calls.contains("playerSeek 1000"));
        assertTrue(calls.contains("playerNotifyAt 3000 alarm"));
        assertNotNull(armed);
    }

    @Test public void alarmLoopsBack() {
        looping();
        ModuleHost.PositionAlarm first = armed;
        calls.clear();
        first.onReached(null, 3000);
        assertEquals("playerSeek 1000", calls.get(0));
        assertEquals("playerNotifyAt 3000 alarm", calls.get(1));
        assertSame(first, armed);
    }

    @Test public void pastBReturnsToA() {
        looping();
        m.onPosition(1500);            // the start-of-loop seek to A has landed
        calls.clear();
        m.onPosition(3400);            // +10 / a drag past B
        assertEquals("playerSeek 1000", calls.get(0));
        assertEquals("playerNotifyAt 3000 alarm", calls.get(1));
    }

    @Test public void seekInsideLoopKeepsAlarm() {
        looping();
        calls.clear();
        m.onPosition(2000);
        m.onPosition(3200);
        assertTrue(calls.isEmpty());
    }

    @Test public void noSeekAfterClear() {
        looping();
        ModuleHost.PositionAlarm old = armed;
        tapAb(2500);
        assertTrue(calls.contains("playerNotifyAt 0 null"));
        assertEquals("Loop off", chips.get(chips.size() - 1));
        calls.clear();
        old.onReached(null, 3000);
        m.onPosition(5000);
        assertTrue(calls.isEmpty());
    }

    @Test public void newFileResetsLoop() {
        looping();
        m.onStart("/v/b.mkv", "b", 60000);
        calls.clear();
        m.onPosition(5000);
        assertTrue(calls.isEmpty());
        tapAb(4000);
        assertEquals("A 0:04.0", chips.get(chips.size() - 1));
    }

    @Test public void stopResetsLoop() {
        looping();
        m.onStop(3000, true);
        calls.clear();
        armed.onReached(null, 3000);
        assertTrue(calls.isEmpty());
    }

    @Test public void bTooEarlyChip() {
        tapAb(1000);
        tapAb(1200);
        assertEquals("B must be after A", chips.get(1));
        assertFalse(calls.contains("playerSeek 1000"));
    }

    @Test public void frameButtons() {
        m.onToolButton(null, AbRepeatModule.B_NEXT);
        assertEquals("playerStepFrame 1", calls.get(0));
        assertEquals("Can't step here", chips.get(0));
        m.onToolButton(null, AbRepeatModule.B_PREV);
        assertEquals("playerStepFrame -1", calls.get(1));
    }

    @Test public void noDragsNoMenu() {
        assertNull(m.playerDragFeature(0));
        assertNull(m.itemMenuLabel());
    }

    @Test public void noSecondSeekWhileOwnSeekLands() {
        looping();
        armed.onReached(null, 3000);
        calls.clear();
        m.onPosition(4000);            // SMB: still reported past B while seeking to A
        assertTrue(calls.isEmpty());
        m.onPosition(1500);            // landed inside the loop
        m.onPosition(4000);            // a real jump past B again
        assertEquals("playerSeek 1000", calls.get(0));
    }

    @Test public void stuckPastBGivesUpWaiting() {
        looping();
        armed.onReached(null, 3000);
        calls.clear();
        for (int i = 0; i < AbRepeatModule.SETTLE_EVENTS; i++) m.onPosition(4000 + i * 1000);
        assertTrue(calls.isEmpty());
        m.onPosition(9000);
        assertEquals("playerSeek 1000", calls.get(0));
    }
}
