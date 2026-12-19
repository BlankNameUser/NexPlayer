package neel.nex.player.modules.skipintro;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** Skip Intro: the screen's Edit check. Blank = unset; bad text and a
 *  too-short or start-less intro are refused without changing anything. */
public class SkipEditTest {
    private static SkipMarks saved() {
        SkipMarks m = new SkipMarks();
        m.folder = "/x";
        m.startMs = 65000;
        m.endMs = 155000;
        m.creditsMs = 1300000;
        return m;
    }

    @Test public void validTimesApply() {
        SkipMarks m = saved();
        assertNull(SkipScreen.apply(m, "0:30", "1:40", ""));
        assertEquals(30000, m.startMs);
        assertEquals(100000, m.endMs);
        assertEquals(-1, m.creditsMs);
    }

    @Test public void badTextRefusedUnchanged() {
        SkipMarks m = saved();
        assertEquals("Use m:ss, for example 1:05", SkipScreen.apply(m, "1:75", "2:35", ""));
        assertEquals(65000, m.startMs);
        assertEquals(1300000, m.creditsMs);
    }

    @Test public void shortOrStartlessIntroRefused() {
        SkipMarks m = saved();
        String msg = "Intro end must be at least 5 s after the start";
        assertEquals(msg, SkipScreen.apply(m, "1:05", "1:08", ""));
        assertEquals(msg, SkipScreen.apply(m, "", "2:35", ""));
        assertEquals(155000, m.endMs);
    }

    @Test public void allBlankClearsTimes() {
        SkipMarks m = saved();
        assertNull(SkipScreen.apply(m, "", " ", ""));
        assertEquals(true, m.isEmpty());
    }
}
