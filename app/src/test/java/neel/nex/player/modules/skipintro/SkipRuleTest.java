package neel.nex.player.modules.skipintro;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Skip Intro: when a position update means "skip now". */
public class SkipRuleTest {
    private static final long D = 1400000;
    private final SkipMarks m = marks(65000, 155000, 1300000);

    private static SkipMarks marks(long start, long end, long credits) {
        SkipMarks k = new SkipMarks();
        k.folder = "/x";
        k.startMs = start;
        k.endMs = end;
        k.creditsMs = credits;
        k.auto = true;
        return k;
    }

    @Test public void naturalPlaySkipsIntroOnce() {
        SkipRule r = new SkipRule();
        assertEquals(-1, r.onPosition(64000, m, D, true, true));
        assertEquals(155000, r.onPosition(65000, m, D, true, true));
        assertEquals(SkipRule.KIND_INTRO, r.lastKind());
    }

    @Test public void seekIntoIntroDoesNotSkip() {
        SkipRule r = new SkipRule();
        r.onPosition(10000, m, D, true, true);
        assertEquals(-1, r.onPosition(80000, m, D, true, true));
    }

    @Test public void noSecondIntroSkipAfterSeekBack() {
        SkipRule r = new SkipRule();
        r.onPosition(64000, m, D, true, true);
        r.onPosition(65000, m, D, true, true);
        r.onPosition(10000, m, D, true, true);
        r.onPosition(64000, m, D, true, true);
        assertEquals(-1, r.onPosition(65500, m, D, true, true));
    }

    @Test public void resumeInsideIntroDoesNotSkip() {
        SkipRule r = new SkipRule();
        assertEquals(-1, r.onPosition(70000, m, D, true, true));
        assertEquals(-1, r.onPosition(71000, m, D, true, true));
    }

    @Test public void creditsSkipToNearEnd() {
        SkipRule r = new SkipRule();
        r.onPosition(1299500, m, D, true, true);
        assertEquals(D - 500, r.onPosition(1300400, m, D, true, true));
        assertEquals(SkipRule.KIND_CREDITS, r.lastKind());
    }

    @Test public void creditsNeedRoomBeforeEnd() {
        SkipRule r = new SkipRule();
        SkipMarks late = marks(65000, 155000, D - 1000);
        r.onPosition(D - 1500, late, D, true, true);
        assertEquals(-1, r.onPosition(D - 900, late, D, true, true));
        SkipRule r2 = new SkipRule();
        r2.onPosition(1299500, m, 0, true, true);
        assertEquals(-1, r2.onPosition(1300400, m, 0, true, true));
    }

    @Test public void switchesAndHalfMarks() {
        SkipRule r = new SkipRule();
        r.onPosition(64000, m, D, false, true);
        assertEquals(-1, r.onPosition(65000, m, D, false, true));
        SkipMarks half = marks(65000, -1, -1);
        SkipRule r2 = new SkipRule();
        r2.onPosition(64000, half, D, true, true);
        assertEquals(-1, r2.onPosition(65000, half, D, true, true));
        SkipMarks off = marks(65000, 155000, -1);
        off.auto = false;
        SkipRule r3 = new SkipRule();
        r3.onPosition(64000, off, D, true, true);
        assertEquals(-1, r3.onPosition(65000, off, D, true, true));
    }

    @Test public void resetStartsNewPlayback() {
        SkipRule r = new SkipRule();
        r.onPosition(64000, m, D, true, true);
        r.onPosition(65000, m, D, true, true);
        r.reset();
        r.onPosition(64000, m, D, true, true);
        assertEquals(155000, r.onPosition(65000, m, D, true, true));
    }

    @Test public void introAtZeroSkipsFromTheStart() {
        SkipMarks zero = marks(0, 90000, -1);
        SkipRule r = new SkipRule();
        assertEquals(90000, r.onPosition(800, zero, D, true, true));
        assertEquals(SkipRule.KIND_INTRO, r.lastKind());
    }

    @Test public void resumeNearZeroIntroStillNotSkippedFarIn() {
        SkipMarks zero = marks(0, 90000, -1);
        SkipRule r = new SkipRule();
        assertEquals(-1, r.onPosition(40000, zero, D, true, true));   // resumed at 0:40
        assertEquals(-1, r.onPosition(41000, zero, D, true, true));
    }
}
