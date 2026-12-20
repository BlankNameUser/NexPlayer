package neel.nex.player;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** 5.2 frame step: one frame from the video's frame rate (fallback
 *  1/25 s), clamped to the file. */
public class FrameStepTest {

    @Test public void frameMsFromRate() {
        assertEquals(42, FrameStep.frameMs(24000, 1001));
        assertEquals(40, FrameStep.frameMs(25, 1));
        assertEquals(17, FrameStep.frameMs(60, 1));
        assertEquals(40, FrameStep.frameMs(0, 1));
        assertEquals(40, FrameStep.frameMs(30, 0));
        assertEquals(1, FrameStep.frameMs(5000, 1));
    }

    @Test public void stepForwardAndBack() {
        assertEquals(1040, FrameStep.target(1000, +1, 40, 60000));
        assertEquals(960, FrameStep.target(1000, -1, 40, 60000));
    }

    @Test public void stepClampsToFile() {
        assertEquals(0, FrameStep.target(10, -1, 40, 60000));
        assertEquals(60000, FrameStep.target(59990, +1, 40, 60000));
        assertEquals(5040, FrameStep.target(5000, +1, 40, 0));
        assertEquals(0, FrameStep.target(-5, +1, 0, 60000));
    }

    @Test public void pausedPreviewIsNotPlaying() {
        assertEquals(true, FrameStep.playingForModules(true, false));
        assertEquals(false, FrameStep.playingForModules(true, true));
        assertEquals(false, FrameStep.playingForModules(false, false));
    }
}
