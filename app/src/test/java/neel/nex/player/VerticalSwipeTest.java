package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** One-finger vertical swipe on the video (MODULES_PLAN 2.5): which
 *  drags count, which half they belong to, how far they went. */
public class VerticalSwipeTest {
    // 1000 x 500 video, 48 px edge guard, 10 px touch slop.
    private VerticalSwipe swipe() { return new VerticalSwipe(1000, 500, 48, 10); }

    @Test public void upwardDragOnLeftHalfStartsLeftSwipe() {
        VerticalSwipe s = swipe();
        s.down(200, 300);
        assertEquals(VerticalSwipe.STARTED, s.move(202, 250));
        assertEquals(VerticalSwipe.LEFT, s.side());
        assertTrue(s.fraction() > 0f);
        assertEquals(VerticalSwipe.MOVED, s.move(203, 200));
    }

    @Test public void dragOnRightHalfIsRightSide() {
        VerticalSwipe s = swipe();
        s.down(800, 200);
        assertEquals(VerticalSwipe.STARTED, s.move(801, 260));
        assertEquals(VerticalSwipe.RIGHT, s.side());
        assertTrue(s.fraction() < 0f);
    }

    @Test public void fractionIsShareOfVideoHeight() {
        VerticalSwipe s = swipe();
        s.down(300, 400);
        s.move(300, 390);
        s.move(300, 150);
        assertEquals(0.5f, s.fraction(), 0.001f);
    }

    @Test public void dragStartingInEdgeGuardNeverStarts() {
        VerticalSwipe s = swipe();
        s.down(20, 300);               // left edge: system back gesture
        assertEquals(VerticalSwipe.NONE, s.move(22, 100));
        s.down(500, 30);               // top edge: notification shade
        assertEquals(VerticalSwipe.NONE, s.move(500, 200));
        s.down(990, 300);              // right edge
        assertEquals(VerticalSwipe.NONE, s.move(990, 100));
    }

    @Test public void mostlyHorizontalDragIsRejectedForTheWholeGesture() {
        VerticalSwipe s = swipe();
        s.down(400, 300);
        assertEquals(VerticalSwipe.NONE, s.move(460, 290));
        assertEquals(VerticalSwipe.NONE, s.move(460, 100));
        assertFalse(s.active());
    }

    @Test public void movementInsideSlopDoesNotStart() {
        VerticalSwipe s = swipe();
        s.down(300, 300);
        assertEquals(VerticalSwipe.NONE, s.move(302, 294));
        assertFalse(s.active());
    }

    @Test public void newDownResetsThePreviousGesture() {
        VerticalSwipe s = swipe();
        s.down(300, 300);
        s.move(300, 200);
        assertTrue(s.active());
        s.down(700, 300);
        assertFalse(s.active());
        assertEquals(VerticalSwipe.STARTED, s.move(700, 360));
        assertEquals(VerticalSwipe.RIGHT, s.side());
    }

    @Test public void fractionIsClampedToOneHeight() {
        VerticalSwipe s = swipe();
        s.down(300, 460);
        s.move(300, 440);
        s.move(300, -900);             // finger left the view
        assertEquals(1f, s.fraction(), 0.001f);
    }
}
