package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Intent;
import android.view.View;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NexModuleHomeActions;

/** Generic Home header slot (5.4.9): first installed,
 *  feature-on module wins; malformed/throwing modules are
 *  skipped, never crash Home. */
public class HomeModuleSlotsTest {

    private static NexModuleHomeActions.HomeAction act(
            String id, String icon, String feature) {
        return new NexModuleHomeActions.HomeAction(
                id, "Label", icon, feature);
    }

    private static HomeModuleSlots.Entry entry(String moduleId,
            List<NexModuleHomeActions.HomeAction> actions) {
        return new HomeModuleSlots.Entry(moduleId,
                new FakeModule(actions));
    }

    private static final class FakeModule
            implements NexModuleHomeActions {
        private final List<HomeAction> actions;
        FakeModule(List<HomeAction> actions) { this.actions = actions; }
        @Override public List<HomeAction> homeActions() {
            if (actions == null) throw new RuntimeException("boom");
            return actions;
        }
        @Override public void onHomeAction(Activity a, String id) {}
        @Override public void onLoad(ModuleHost h) {}
        @Override public View createScreen(Activity a) { return null; }
        @Override public void onScreenResume() {}
        @Override public void onScreenPause() {}
        @Override public boolean onBackPressed() { return false; }
        @Override public void onActivityResult(int r, int c,
                Intent d) {}
        @Override public String itemMenuLabel() { return null; }
        @Override public void onItemMenu(Activity a, File root,
                boolean dir, String name, Runnable done) {}
        @Override public String removalPrompt(Activity a) {
            return null;
        }
        @Override public int[] onRemove(Activity a,
                ModuleHost.Progress p, String[] e) {
            return new int[]{0, 0};
        }
        @Override public void lock() {}
    }

    @Test public void firstValidWins() {
        HomeModuleSlots.Pick pick = HomeModuleSlots.pick(
                Arrays.asList(
                        entry("m.cast", Collections.singletonList(
                                act("cast", "cast.png", "cast-home"))),
                        entry("m.other", Collections.singletonList(
                                act("other", "o.png", "other-f")))),
                (m, f) -> true);
        assertEquals("cast", pick.action.id);
        assertEquals("m.cast", pick.entry.moduleId);
    }

    @Test public void featureOffSkips() {
        HomeModuleSlots.Pick pick = HomeModuleSlots.pick(
                Arrays.asList(
                        entry("m.cast", Collections.singletonList(
                                act("cast", "cast.png", "cast-home"))),
                        entry("m.other", Collections.singletonList(
                                act("other", "o.png", "other-f")))),
                (m, f) -> !"cast-home".equals(f));
        assertEquals("other", pick.action.id);
    }

    @Test public void malformedAndThrowingSkipped() {
        assertNull(HomeModuleSlots.pick(
                Arrays.asList(
                        entry("m.a", Collections.singletonList(
                                act("Bad Id!", "x.png", "f"))),
                        entry("m.b", Collections.singletonList(
                                act("ok", "", "f"))),
                        entry("m.c", null),
                        entry("m.d", Collections.emptyList())),
                (m, f) -> true));
    }

    @Test public void castEnablerDispatchPredicate() {
        // 5.4.13: only the cast-permission module's "cast"
        // action is host-dispatched (thin enabler); every
        // other action still goes to its module.
        HomeModuleSlots.Entry cast = new HomeModuleSlots.Entry(
                "m.cast", new FakeModule(null),
                Arrays.asList("cast", "home-actions"));
        assertTrue(cast.isCastEnabler("cast"));
        assertFalse(cast.isCastEnabler("other"));
        HomeModuleSlots.Entry plain = entry("m.plain", null);
        assertFalse(plain.isCastEnabler("cast"));
        // Gate: both permissions AND feature on, else dormant.
        assertTrue(CastHostState.enables(
                Arrays.asList("cast", "home-actions"), true));
        assertFalse(CastHostState.enables(
                Arrays.asList("cast", "home-actions"), false));
        assertFalse(CastHostState.enables(
                Collections.singletonList("cast"), true));
        assertFalse(CastHostState.enables(null, true));
    }

    @Test public void emptyIsNull() {
        assertNull(HomeModuleSlots.pick(
                Collections.emptyList(), (m, f) -> true));
        assertNull(HomeModuleSlots.pick(null, (m, f) -> true));
    }
}
