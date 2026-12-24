package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 5.4.9 volume truth: receiver volume is unreadable in
 *  libvlc 3.6.5, so reported is the user-set value only
 *  (else -1 unknown, never the bluffed known=50), and the
 *  internal volume pinned before load is the user value
 *  or 100. There is no poll API to test — that is the fix. */
public class CastVolumeTest {
    @Test public void scaleSliderToLibVlc() {
        assertEquals(0, CastVolume.toLibVlc(0));
        assertEquals(50, CastVolume.toLibVlc(0.5));
        assertEquals(100, CastVolume.toLibVlc(1.0));
        // Clamped: boost (>100) is never sent to a receiver.
        assertEquals(100, CastVolume.toLibVlc(1.5));
        assertEquals(0, CastVolume.toLibVlc(-0.2));
        assertEquals(0, CastVolume.toLibVlc(Double.NaN));
    }

    @Test public void unknownUntilUserSets() {
        CastVolume v = new CastVolume();
        assertEquals(-1.0, v.reported(), 0.0);
        assertFalse(v.muted());
        assertFalse(v.userSetThisSession());
        // Pin 100 before load, not the default internal 50.
        assertEquals(100, v.libVlcToApply());
    }

    @Test public void userSetIsTheOnlyReportedValue() {
        CastVolume v = new CastVolume();
        v.userSet(0.7);
        assertEquals(0.7, v.reported(), 0.0);
        assertTrue(v.userSetThisSession());
        assertEquals(70, v.libVlcToApply());
        v.userSet(0);
        assertEquals(0.0, v.reported(), 0.0);
        assertTrue(v.muted()); // user mute, never inferred
        assertEquals(0, v.libVlcToApply());
    }

    @Test public void sessionEndForgetsUserValue() {
        CastVolume v = new CastVolume();
        v.userSet(0.7);
        v.sessionEnded();
        assertEquals(-1.0, v.reported(), 0.0);
        assertFalse(v.userSetThisSession());
        // Next session pins 100 again; the old sent value
        // is not forced onto a new TV/session.
        assertEquals(100, v.libVlcToApply());
    }
}
