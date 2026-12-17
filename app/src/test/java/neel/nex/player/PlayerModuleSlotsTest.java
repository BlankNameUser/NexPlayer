package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Intent;
import android.view.View;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NexModulePlayerControls;
import neel.nex.player.modules.host.NexModulePlayerControls.ToolButton;

/** Routing of player slots to modules (MODULES_PLAN 2.5/2.6): only
 *  switched-on features get calls; a broken module is skipped. */
public class PlayerModuleSlotsTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void subtitleMustLiveInAppFiles() throws Exception {
        File dir = tmp.newFolder("files");
        assertTrue(PlayerModuleSlots.insideDir(new File(dir, "subtitles/a.srt"), dir));
        assertFalse(PlayerModuleSlots.insideDir(new File(dir, "../outside.srt"), dir));
        assertFalse(PlayerModuleSlots.insideDir(new File(dir.getParentFile(), "x.srt"), dir));
        // A sibling whose name starts with the folder's name is outside.
        assertFalse(PlayerModuleSlots.insideDir(new File(dir.getPath() + "-evil", "x.srt"), dir));
        assertFalse(PlayerModuleSlots.insideDir(dir, dir));
        assertFalse(PlayerModuleSlots.insideDir(null, dir));
        assertFalse(PlayerModuleSlots.insideDir(new File(dir, "a.srt"), null));
    }

    @Test public void phoneLockHiddenUnlessReplaced() {
        assertFalse(PlayerModuleSlots.hostToolShown("lock", false, false));
        assertFalse(PlayerModuleSlots.hostToolShown("lock", false, true)); // module button shows instead
        assertTrue(PlayerModuleSlots.hostToolShown("lock", true, false));  // TV keeps it
        assertTrue(PlayerModuleSlots.hostToolShown("aspect", false, false));
        assertFalse(PlayerModuleSlots.hostToolShown("aspect", false, true));
    }


    /** Minimal module: left/right drag features + tool buttons. */
    private static class Fake implements NexModulePlayerControls {
        String left, right;
        List<ToolButton> buttons = new ArrayList<>();
        boolean throwing;
        int drags;
        @Override public String playerDragFeature(int side) {
            if (throwing) throw new IllegalStateException("boom");
            return side == SIDE_LEFT ? left : right;
        }
        @Override public void onPlayerDrag(Activity p, int side, int phase, float f) {
            drags++;
            if (throwing) throw new IllegalStateException("boom");
        }
        @Override public List<ToolButton> playerToolButtons() {
            if (throwing) throw new IllegalStateException("boom");
            return buttons;
        }
        @Override public void onToolButton(Activity p, String id) {}
        @Override public void onLoad(ModuleHost host) {}
        @Override public View createScreen(Activity a) { return null; }
        @Override public void onScreenResume() {}
        @Override public void onScreenPause() {}
        @Override public boolean onBackPressed() { return false; }
        @Override public void onActivityResult(int r, int c, Intent d) {}
        @Override public String itemMenuLabel() { return null; }
        @Override public void onItemMenu(Activity a, File f, boolean dir, String n, Runnable done) {}
        @Override public String removalPrompt(Activity a) { return null; }
        @Override public int[] onRemove(Activity a, ModuleHost.Progress p, String[] e) { return new int[]{0, 0}; }
        @Override public void lock() {}
    }

    /** Feature switches: "moduleId/featureId" present = on. */
    private final Set<String> on = new HashSet<>();
    private final PlayerModuleSlots.FeatureCheck check = (m, f) -> on.contains(m + "/" + f);

    private static PlayerModuleSlots.Entry entry(String id, Fake f) {
        return new PlayerModuleSlots.Entry(id, f);
    }

    @Test public void dragGoesToModuleWithFeatureSwitchedOn() {
        Fake pc = new Fake();
        pc.left = "brightness";
        on.add("pc/brightness");
        PlayerModuleSlots.Entry e = entry("pc", pc);
        assertSame(e, PlayerModuleSlots.dragHandler(Arrays.asList(e), NexModulePlayerControls.SIDE_LEFT, check));
    }

    @Test public void dragFeatureSwitchedOffIsNotRouted() {
        Fake pc = new Fake();
        pc.left = "brightness";
        assertNull(PlayerModuleSlots.dragHandler(Arrays.asList(entry("pc", pc)),
                NexModulePlayerControls.SIDE_LEFT, check));
    }

    @Test public void sideTheModuleDoesNotHandleFallsToNextModule() {
        Fake a = new Fake();
        a.left = "brightness";
        Fake b = new Fake();
        b.right = "volume";
        on.add("a/brightness");
        on.add("b/volume");
        PlayerModuleSlots.Entry eb = entry("b", b);
        assertSame(eb, PlayerModuleSlots.dragHandler(Arrays.asList(entry("a", a), eb),
                NexModulePlayerControls.SIDE_RIGHT, check));
    }

    @Test public void throwingModuleIsSkippedForDrags() {
        Fake bad = new Fake();
        bad.throwing = true;
        Fake good = new Fake();
        good.left = "brightness";
        on.add("good/brightness");
        PlayerModuleSlots.Entry eg = entry("good", good);
        assertSame(eg, PlayerModuleSlots.dragHandler(Arrays.asList(entry("bad", bad), eg),
                NexModulePlayerControls.SIDE_LEFT, check));
    }

    @Test public void dispatchSwallowsModuleCrash() {
        Fake bad = new Fake();
        bad.throwing = true;
        PlayerModuleSlots.dispatchDrag(entry("bad", bad), null,
                NexModulePlayerControls.SIDE_LEFT, NexModulePlayerControls.PHASE_MOVE, 0.2f);
        assertEquals(1, bad.drags);
    }

    @Test public void onlySwitchedOnValidButtonsAreShown() {
        Fake pc = new Fake();
        pc.buttons = Arrays.asList(
                new ToolButton("lock", "Lock", "lock.png", "lock"),
                new ToolButton("pip", "Picture in picture", "pip.png", "pip"),
                new ToolButton("Bad Id", "x", "x.png", "lock"),
                null);
        on.add("pc/lock");
        List<PlayerModuleSlots.Button> shown =
                PlayerModuleSlots.toolButtons(Arrays.asList(entry("pc", pc)), check);
        assertEquals(1, shown.size());
        assertEquals("pc", shown.get(0).entry.moduleId);
        assertEquals("lock", shown.get(0).button.id);
    }

    @Test public void throwingModuleIsSkippedForButtons() {
        Fake bad = new Fake();
        bad.throwing = true;
        assertTrue(PlayerModuleSlots.toolButtons(
                Collections.singletonList(entry("bad", bad)), check).isEmpty());
    }

    @Test public void subtitleFilesAreCheckedBeforeLoading() {
        assertTrue(PlayerModuleSlots.acceptableSubtitle("movie.en.srt", 40_000, true));
        assertTrue(PlayerModuleSlots.acceptableSubtitle("MOVIE.ASS", 1, true));
        assertTrue(PlayerModuleSlots.acceptableSubtitle("a.vtt", 5L * 1024 * 1024, true));
        assertFalse(PlayerModuleSlots.acceptableSubtitle("a.exe", 100, true));
        assertFalse(PlayerModuleSlots.acceptableSubtitle("a.srt.apk", 100, true));
        assertFalse(PlayerModuleSlots.acceptableSubtitle("a.srt", 0, true));
        assertFalse(PlayerModuleSlots.acceptableSubtitle("a.srt", 5L * 1024 * 1024 + 1, true));
        assertFalse(PlayerModuleSlots.acceptableSubtitle("subs.srt", 100, false));
        assertFalse(PlayerModuleSlots.acceptableSubtitle(null, 100, true));
    }

    @Test public void buttonCountIsCappedPerModule() {
        Fake pc = new Fake();
        List<ToolButton> many = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            many.add(new ToolButton("b" + i, "B" + i, "b.png", "lock"));
        }
        pc.buttons = many;
        on.add("pc/lock");
        assertEquals(PlayerModuleSlots.MAX_BUTTONS_PER_MODULE,
                PlayerModuleSlots.toolButtons(Arrays.asList(entry("pc", pc)), check).size());
    }

    private static final java.util.Set<String> HOST_TOOLS = new java.util.LinkedHashSet<>(
            Arrays.asList("lock", "aspect", "speed", "sleep", "rotate"));

    @Test public void replacingButtonTakesHostSlotOthersGoAfter() {
        Fake pc = new Fake();
        pc.buttons = Arrays.asList(
                new ToolButton("mylock", "Lock", null, "lock", NexModulePlayerControls.TOOL_LOCK),
                new ToolButton("seek", "Seek", "seek.png", "lock"));
        on.add("pc/lock");
        PlayerModuleSlots.ToolLayout l = PlayerModuleSlots.arrange(
                PlayerModuleSlots.toolButtons(Arrays.asList(entry("pc", pc)), check), HOST_TOOLS);
        assertEquals(1, l.replacements.size());
        assertEquals("mylock", l.replacements.get("lock").button.id);
        assertEquals(1, l.extras.size());
        assertEquals("seek", l.extras.get(0).button.id);
    }

    @Test public void firstModuleWinsHostSlotUnknownSlotDropped() {
        Fake a = new Fake(), b = new Fake();
        a.buttons = Arrays.asList(new ToolButton("l", "Lock", null, "f", "lock"));
        b.buttons = Arrays.asList(
                new ToolButton("l", "Lock", null, "f", "lock"),
                new ToolButton("x", "X", "x.png", "f", "volume"));
        on.add("a/f"); on.add("b/f");
        PlayerModuleSlots.ToolLayout l = PlayerModuleSlots.arrange(
                PlayerModuleSlots.toolButtons(Arrays.asList(entry("a", a), entry("b", b)), check),
                HOST_TOOLS);
        assertEquals("a", l.replacements.get("lock").entry.moduleId);
        assertEquals(1, l.replacements.size());
        assertTrue(l.extras.isEmpty());
    }

    @Test public void switchedOffReplacementLeavesHostButton() {
        Fake pc = new Fake();
        pc.buttons = Arrays.asList(new ToolButton("l", "Lock", null, "lock", "lock"));
        PlayerModuleSlots.ToolLayout l = PlayerModuleSlots.arrange(
                PlayerModuleSlots.toolButtons(Arrays.asList(entry("pc", pc)), check), HOST_TOOLS);
        assertTrue(l.replacements.isEmpty());
    }

    @Test public void extraButtonWithoutIconIsDropped() {
        Fake pc = new Fake();
        pc.buttons = Arrays.asList(new ToolButton("x", "X", null, "f"));
        on.add("pc/f");
        PlayerModuleSlots.ToolLayout l = PlayerModuleSlots.arrange(
                PlayerModuleSlots.toolButtons(Arrays.asList(entry("pc", pc)), check), HOST_TOOLS);
        assertTrue(l.extras.isEmpty());
    }

    @Test public void levelKindsAndClamp() {
        assertTrue(PlayerModuleSlots.levelKind("brightness"));
        assertTrue(PlayerModuleSlots.levelKind("volume"));
        assertFalse(PlayerModuleSlots.levelKind("bass"));
        assertFalse(PlayerModuleSlots.levelKind(null));
        assertEquals(0f, PlayerModuleSlots.clampLevel(-3f), 0f);
        assertEquals(1f, PlayerModuleSlots.clampLevel(7f), 0f);
        assertEquals(-1f, PlayerModuleSlots.clampLevel(Float.NaN), 0f);
    }
}
