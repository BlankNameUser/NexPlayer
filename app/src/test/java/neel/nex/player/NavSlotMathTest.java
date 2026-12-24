package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Paths;

import org.junit.Test;

/** 6.0.3 bottom pill: one visual-slot animation for
 *  every tab pair, hidden tabs included, and the pending
 *  first-layout slide survives the onResume re-attach
 *  (Home/Modules/Settings teleported, Network slid). */
public class NavSlotMathTest {
    private static final float EPS = 0.0001f;
    // HOME VIDEOS NETWORK MODULES SETTINGS
    private static final float[] ALL = {1, 1, 1, 1, 1};
    private static final float[] NO_VIDEOS = {1, 0, 1, 1, 1};
    private static final float[] NO_MODULES = {1, 1, 1, 0, 1};
    private static final float[] NEITHER = {1, 0, 1, 0, 1};

    @Test public void adjacentVisibleTabsAlwaysOneSlot() {
        for (float[] w : new float[][]{ALL, NO_VIDEOS,
                NO_MODULES, NEITHER}) {
            int prev = -1;
            for (int i = 0; i < w.length; i++) {
                if (w[i] == 0) continue;
                if (prev >= 0) assertEquals(1f,
                        NavSlotMath.uForTab(w, i)
                                - NavSlotMath.uForTab(w, prev),
                        EPS);
                prev = i;
            }
        }
    }

    @Test public void hiddenTabSitsOnBoundary() {
        assertEquals(1f, NavSlotMath.uForTab(NO_VIDEOS, 1), EPS);
        assertEquals(3f, NavSlotMath.uForTab(NO_MODULES, 3), EPS);
        assertEquals(4f, NavSlotMath.total(ALL) - 1f, EPS);
        assertEquals(3f, NavSlotMath.total(NEITHER), EPS);
    }

    @Test public void logicalSlotRoundTrip() {
        for (float[] w : new float[][]{ALL, NO_VIDEOS,
                NO_MODULES, NEITHER}) {
            for (float p = 0f; p <= 4f; p += 0.25f) {
                assertEquals(p, NavSlotMath.logicalForU(w,
                        NavSlotMath.uForLogical(w, p)), 0.001f);
            }
        }
    }

    @Test public void velocityScaleMatchesVisualStep() {
        // Shown step: 1 slot per logical unit. Step onto a
        // hidden tab: half a slot per logical unit, so the
        // spring speed in pixels is identical either way.
        assertEquals(1f, NavSlotMath.velocityScale(ALL, 0f), EPS);
        assertEquals(0.5f,
                NavSlotMath.velocityScale(NO_VIDEOS, 0f), EPS);
        assertEquals(0.5f,
                NavSlotMath.velocityScale(NO_MODULES, 2f), EPS);
    }

    @Test public void pendingSlideSurvivesReattach()
            throws Exception {
        String src = new String(Files.readAllBytes(Paths.get(
                "src/main/java/neel/nex/player/"
                        + "JellySlideChunk.java")));
        int nanBranch = src.indexOf("Float.isNaN(fromPos)");
        String branch = src.substring(nanBranch,
                src.indexOf("return;", nanBranch) + 200);
        assertTrue(branch.contains(
                "if (!Float.isNaN(pendingFromPos)) return;"));
        assertTrue(!branch.contains("pendingFromPos = Float.NaN;"));
    }
}
