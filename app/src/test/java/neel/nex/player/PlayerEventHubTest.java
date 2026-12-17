package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import neel.nex.player.modules.host.ModuleHost;

/** Player events for modules (MODULES_PLAN 2.1): only modules that
 *  declared "player-events" hear them, URIs never carry credentials
 *  or tokens, positions are throttled, a bad listener is isolated. */
public class PlayerEventHubTest {

    private static final List<String> PERM = Collections.singletonList(PlayerEventHub.PERMISSION);

    /** Records calls as strings. */
    private static class Rec implements ModuleHost.PlayerEvents {
        final List<String> log = new ArrayList<>();
        boolean throwing;
        @Override public void onStart(String uri, String title, long durationMs) {
            log.add("start " + uri + " " + title + " " + durationMs);
            if (throwing) throw new IllegalStateException("boom");
        }
        @Override public void onPosition(long posMs) {
            log.add("pos " + posMs);
            if (throwing) throw new IllegalStateException("boom");
        }
        @Override public void onStop(long posMs, boolean completed) {
            log.add("stop " + posMs + " " + completed);
            if (throwing) throw new IllegalStateException("boom");
        }
    }

    private final PlayerEventHub hub = new PlayerEventHub();

    @Test public void credentialsAreStrippedFromUris() {
        assertEquals("smb://nas.local/share/a.mkv",
                PlayerEventHub.sanitize("smb://user:p%40ss@nas.local/share/a.mkv"));
    }

    @Test public void queryAndFragmentAreStripped() {
        assertEquals("http://127.0.0.1:5000/v/abc",
                PlayerEventHub.sanitize("http://127.0.0.1:5000/v/abc?token=xyz#t=3"));
    }

    @Test public void plainPathsAreUnchanged() {
        assertEquals("/storage/emulated/0/Movies/a b.mkv",
                PlayerEventHub.sanitize("/storage/emulated/0/Movies/a b.mkv"));
        assertEquals("", PlayerEventHub.sanitize(null));
    }

    @Test public void moduleWithoutPermissionGetsNothing() {
        Rec r = new Rec();
        assertFalse(hub.register("m", Arrays.asList("theme"), r));
        PlayerEventHub.Session s = hub.newSession();
        s.start("/a.mkv", "A", 1000);
        assertTrue(r.log.isEmpty());
    }

    @Test public void startDeliversSanitizedUri() {
        Rec r = new Rec();
        assertTrue(hub.register("m", PERM, r));
        hub.newSession().start("smb://u:p@nas/share/a.mkv?x=1", "A", 5000);
        assertEquals(Arrays.asList("start smb://nas/share/a.mkv A 5000"), r.log);
    }

    @Test public void positionsAreThrottledToOnePerSecond() {
        Rec r = new Rec();
        hub.register("m", PERM, r);
        PlayerEventHub.Session s = hub.newSession();
        s.start("/a.mkv", "A", 9000);
        for (long now : new long[]{0, 300, 999, 1000, 1500, 2100}) s.position(now, now);
        assertEquals(Arrays.asList("start /a.mkv A 9000", "pos 0", "pos 1000", "pos 2100"), r.log);
    }

    @Test public void positionBeforeStartIsDropped() {
        Rec r = new Rec();
        hub.register("m", PERM, r);
        hub.newSession().position(500, 500);
        assertTrue(r.log.isEmpty());
    }

    @Test public void stopIsDeliveredOnceAndOnlyAfterStart() {
        Rec r = new Rec();
        hub.register("m", PERM, r);
        PlayerEventHub.Session s = hub.newSession();
        s.stop(10, false);                   // never started
        s.start("/a.mkv", "A", 9000);
        s.stop(9000, true);                  // EndReached
        s.stop(9000, false);                 // then onDestroy
        assertEquals(Arrays.asList("start /a.mkv A 9000", "stop 9000 true"), r.log);
    }

    @Test public void throwingListenerDoesNotBlockOthers() {
        Rec bad = new Rec();
        bad.throwing = true;
        Rec good = new Rec();
        hub.register("bad", PERM, bad);
        hub.register("good", PERM, good);
        PlayerEventHub.Session s = hub.newSession();
        s.start("/a.mkv", "A", 1);
        s.stop(1, true);
        assertEquals(2, good.log.size());
    }

    @Test public void unregisteredModuleGetsNothing() {
        Rec r = new Rec();
        hub.register("m", PERM, r);
        hub.register("m", PERM, null);
        hub.newSession().start("/a.mkv", "A", 1);
        assertTrue(r.log.isEmpty());
    }

    /** Also records the player-screen callback (5.1 PlayerScreenEvents). */
    private static class ScreenRec extends Rec implements ModuleHost.PlayerScreenEvents {
        android.app.Activity player;
        boolean screenThrowing;
        @Override public void onPlayerScreenStart(android.app.Activity p, String uri, String title) {
            player = p;
            log.add("screen " + uri + " " + title);
            if (screenThrowing) throw new IllegalStateException("boom");
        }
    }

    @Test public void screenStartGetsActivityAfterOnStart() {
        ScreenRec r = new ScreenRec();
        hub.register("m", PERM, r);
        android.app.Activity a = new android.app.Activity();
        hub.newSession().start(a, "smb://u:p@host/share/a.mkv?x#y", "A", 0);
        assertEquals(Arrays.asList("start smb://host/share/a.mkv A 0",
                "screen smb://host/share/a.mkv A"), r.log);
        assertTrue(r.player == a);
    }

    @Test public void screenStartSkippedWithoutActivity() {
        ScreenRec r = new ScreenRec();
        hub.register("m", PERM, r);
        hub.newSession().start(null, "/a.mkv", "A", 0);
        assertEquals(Collections.singletonList("start /a.mkv A 0"), r.log);
    }

    @Test public void plainPlayerEventsListenerStillWorks() {
        Rec r = new Rec();
        hub.register("m", PERM, r);
        hub.newSession().start(new android.app.Activity(), "/a.mkv", "A", 0);
        assertEquals(Collections.singletonList("start /a.mkv A 0"), r.log);
    }

    @Test public void screenStartListenerThatThrowsIsSkipped() {
        ScreenRec bad = new ScreenRec();
        bad.screenThrowing = true;
        ScreenRec good = new ScreenRec();
        hub.register("a", PERM, bad);
        hub.register("b", PERM, good);
        hub.newSession().start(new android.app.Activity(), "/a.mkv", "A", 0);
        assertTrue(good.log.contains("screen /a.mkv A"));
    }

    @Test public void noPlayerScreenWhileModulesAreOff() {
        android.app.Activity a = new android.app.Activity();
        assertTrue(PlayerEventHub.screenFor(a, true) == a);
        assertTrue(PlayerEventHub.screenFor(a, false) == null);
    }
}
