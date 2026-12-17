package neel.nex.player;

import static org.junit.Assert.*;

import android.content.Context;

import java.util.Arrays;
import java.util.List;

import neel.nex.player.modules.host.ModuleHost;
import org.junit.Test;

public class ModuleAppEventsTest {
    static final class Rec implements ModuleHost.AppEvents {
        int calls;
        @Override public void onAppStart(Context app) { calls++; }
    }

    @Test public void dispatchesToAppEventsOnly() {
        Rec r = new Rec();
        List<Object> mods = Arrays.asList(r, new Object());
        assertTrue(new ModuleAppEvents().start(true, mods, null));
        assertEquals(1, r.calls);
    }

    /** Review fix: every app open dispatches again (a failed check
     *  must retry, and a process kept alive across days must check the
     *  next day); the module's own day + in-flight guards dedupe. */
    @Test public void everyOpenDispatchesAgain() {
        Rec r = new Rec();
        ModuleAppEvents ev = new ModuleAppEvents();
        assertTrue(ev.start(true, Arrays.asList(r), null));
        assertTrue(ev.start(true, Arrays.asList(r), null));
        assertEquals(2, r.calls);
    }

    @Test public void modulesOffDispatchesNothing() {
        Rec r = new Rec();
        ModuleAppEvents ev = new ModuleAppEvents();
        assertFalse(ev.start(false, Arrays.asList(r), null));
        assertEquals(0, r.calls);
        assertTrue(ev.start(true, Arrays.asList(r), null));
        assertEquals(1, r.calls);
    }

    @Test public void throwerDoesNotStopOthers() {
        ModuleHost.AppEvents thrower = app -> { throw new RuntimeException("boom"); };
        Rec r = new Rec();
        assertTrue(new ModuleAppEvents().start(true, Arrays.asList(thrower, r), null));
        assertEquals(1, r.calls);
    }
}
