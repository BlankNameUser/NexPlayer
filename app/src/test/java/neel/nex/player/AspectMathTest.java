package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Aspect modes must be visibly distinct for non-16:9 sources on a
 *  wide phone screen, and the saved-log filename carries the
 *  date+time stamp. */
public class AspectMathTest {

    // Wide phone landscape, e.g. 2400x1080 (20:9).
    private static final float SW = 2400f, SH = 1080f;

    @Test public void modesDistinctFor239Source() {
        float src = 2.39f;
        float[] fit = AspectMath.pictureSize(SW, SH, src, AspectMath.MODE_FIT);
        float[] fill = AspectMath.pictureSize(SW, SH, src, AspectMath.MODE_FILL);
        float[] s169 = AspectMath.pictureSize(SW, SH, src, AspectMath.MODE_16_9);
        // Fit: full width, bars top/bottom.
        assertEquals(SW, fit[0], 0.5f);
        assertTrue(fit[1] < SH);
        // Fill: covers, cropped sides (wider than screen).
        assertEquals(SH, fill[1], 0.5f);
        assertTrue(fill[0] > SW);
        // 16:9: full height, 16:9 width, narrower than Fit width.
        assertEquals(SH, s169[1], 0.5f);
        assertEquals(SH * 16f / 9f, s169[0], 0.5f);
        assertTrue(s169[0] < fit[0]);
    }

    @Test public void modesDistinctFor43Source() {
        float src = 4f / 3f;
        float[] fit = AspectMath.pictureSize(SW, SH, src, AspectMath.MODE_FIT);
        float[] fill = AspectMath.pictureSize(SW, SH, src, AspectMath.MODE_FILL);
        float[] s169 = AspectMath.pictureSize(SW, SH, src, AspectMath.MODE_16_9);
        assertEquals(SH * src, fit[0], 0.5f);
        assertEquals(SW, fill[0], 0.5f);
        assertTrue(fill[1] > SH); // cropped top/bottom
        assertEquals(SH * 16f / 9f, s169[0], 0.5f);
        assertTrue(fit[0] < s169[0] && s169[0] < fill[0]);
    }

    @Test public void savedLogNameHasDateTimeStamp() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.set(2026, java.util.Calendar.DECEMBER, 13, 1, 2, 3);
        assertEquals("NexPlayer-20261213-010203.log",
                AboutActivity.savedLogName(c.getTime()));
    }
}
