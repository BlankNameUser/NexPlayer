package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 6.0.2 live renderer: one snapshot stage drives the
 *  controller and notification icons the same way, and
 *  every displayed-icon change animates — first render
 *  and external (notification) changes included. */
public class CastLiveStateTest {

    @Test public void playingStagesSharedByBothSurfaces() {
        assertTrue(CastLiveState.playing("playing"));
        assertTrue(CastLiveState.playing("buffering"));
        for (String stage : new String[]{"paused",
                "loading", "selected", "ended", "error",
                "idle", "discovering", "device-lost", ""}) {
            assertFalse(stage, CastLiveState.playing(stage));
            assertEquals("Play",
                    CastLiveState.notificationLabel(stage));
        }
        assertEquals("Pause",
                CastLiveState.notificationLabel("playing"));
        assertEquals("Pause",
                CastLiveState.notificationLabel("buffering"));
        assertEquals("Pause", CastLiveState.label("playing"));
        assertEquals("Play", CastLiveState.label("paused"));
        assertEquals("Replay", CastLiveState.label("ended"));
        assertEquals("Retry", CastLiveState.label("error"));
        assertEquals("Paused on TV",
                CastLiveState.controllerLine("paused", "TV", ""));
        assertEquals("Playing on TV", CastLiveState
                .controllerLine("playing", "TV", ""));
        assertTrue(CastLiveState.wakes("paused"));
        assertFalse(CastLiveState.wakes("playing"));
    }

    @Test public void firstRenderChangeAnimates() {
        // Screen built showing pause icon; first snapshot
        // is loading/paused -> change to play, animated
        // (6.0.1 suppressed exactly this first change).
        CastLiveState.Renderer r =
                new CastLiveState.Renderer(true);
        CastLiveState.Decision d = r.render("loading");
        assertTrue(d.changed);
        assertTrue(d.animate);
        assertFalse(d.playing);
        // First play then animates back to pause icon.
        d = r.render("buffering");
        assertTrue(d.changed && d.animate && d.playing);
        d = r.render("playing");
        assertFalse(d.changed);
        assertFalse(d.animate);
    }

    @Test public void externalChangeAnimatesBothWays() {
        // Controller open, playing; pause arrives from the
        // notification snapshot, then resume the same way.
        CastLiveState.Renderer r =
                new CastLiveState.Renderer(true);
        assertFalse(r.render("playing").changed);
        CastLiveState.Decision d = r.render("paused");
        assertTrue(d.changed && d.animate && !d.playing);
        // Tick re-renders never re-animate / cancel.
        assertFalse(r.render("paused").changed);
        d = r.render("playing");
        assertTrue(d.changed && d.animate && d.playing);
        assertFalse(r.render("buffering").changed);
    }

    @Test public void tapTargetConfirmedOrCorrected() {
        CastLiveState.Renderer r =
                new CastLiveState.Renderer(true);
        r.render("playing");
        // Instant tap target animates; confirming engine
        // snapshot is a no-op (animation not cancelled).
        assertTrue(r.renderTarget(false).animate);
        assertFalse(r.render("paused").changed);
        // Engine correction (command refused / external
        // change) animates back from the tap target.
        assertTrue(r.renderTarget(true).animate);
        CastLiveState.Decision d = r.render("paused");
        assertTrue(d.changed && d.animate && !d.playing);
    }

    @Test public void rapidFlipsEachAnimate() {
        CastLiveState.Renderer r =
                new CastLiveState.Renderer(false);
        for (String stage : new String[]{"playing",
                "paused", "playing", "paused", "buffering"}) {
            CastLiveState.Decision d = r.render(stage);
            assertTrue(stage, d.changed && d.animate);
        }
        assertTrue(r.displayedPlaying());
        r.reset(true);
        assertFalse(r.render("playing").changed);
        assertTrue(r.render("paused").animate);
    }
}
