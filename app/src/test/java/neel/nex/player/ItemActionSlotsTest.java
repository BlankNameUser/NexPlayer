package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Intent;
import android.view.View;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NexModuleItemActions;
import neel.nex.player.modules.host.NexModuleItemActions.ItemAction;

/** 5.2 item actions in the file ⋮ menu: feature switch, files/folders,
 *  malformed actions, crash isolation, order, and SMB URIs with no login. */
public class ItemActionSlotsTest {

    /** Minimal module stub. */
    private static class Mod implements NexModuleItemActions {
        final List<ItemAction> actions;
        boolean throwList, throwRun;
        final List<String> ran = new ArrayList<>();
        Mod(ItemAction... a) { actions = Arrays.asList(a); }
        @Override public List<ItemAction> itemActions() {
            if (throwList) throw new IllegalStateException("boom");
            return actions;
        }
        @Override public void onItemAction(Activity a, String actionId, String uri,
                                           boolean isDirectory, String displayName, Runnable onDone) {
            if (throwRun) throw new IllegalStateException("boom");
            ran.add(actionId + " " + uri);
            onDone.run();
        }
        @Override public void onLoad(ModuleHost host) {}
        @Override public View createScreen(Activity activity) { return null; }
        @Override public void onScreenResume() {}
        @Override public void onScreenPause() {}
        @Override public boolean onBackPressed() { return false; }
        @Override public void onActivityResult(int r, int c, Intent d) {}
        @Override public String itemMenuLabel() { return null; }
        @Override public void onItemMenu(Activity a, File root, boolean dir, String n, Runnable done) {}
        @Override public String removalPrompt(Activity activity) { return null; }
        @Override public int[] onRemove(Activity a, ModuleHost.Progress p, String[] e) { return new int[]{0, 0}; }
        @Override public void lock() {}
    }

    private static ItemAction file(String id) { return new ItemAction(id, "L " + id, null, "f", true, false); }

    private static final Set<String> ON = new HashSet<>();
    private static final PlayerModuleSlots.FeatureCheck CHECK = (m, f) -> ON.contains(m + "/" + f);

    private static List<ItemActionSlots.Entry> entries(Object... idAndMod) {
        List<ItemActionSlots.Entry> out = new ArrayList<>();
        for (int i = 0; i < idAndMod.length; i += 2)
            out.add(new ItemActionSlots.Entry((String) idAndMod[i], (Mod) idAndMod[i + 1]));
        return out;
    }

    private static List<String> ids(List<ItemActionSlots.Row> rows) {
        List<String> out = new ArrayList<>();
        for (ItemActionSlots.Row r : rows) out.add(r.action.id);
        return out;
    }

    @Test public void rowsFollowFeatureSwitch() {
        ON.clear();
        List<ItemActionSlots.Entry> e = entries("m", new Mod(file("info")));
        assertTrue(ItemActionSlots.rows(e, CHECK, false).isEmpty());
        ON.add("m/f");
        assertEquals(Collections.singletonList("info"), ids(ItemActionSlots.rows(e, CHECK, false)));
    }

    @Test public void filesAndFoldersFilter() {
        ON.clear(); ON.add("m/f");
        List<ItemActionSlots.Entry> e = entries("m", new Mod(
                new ItemAction("onfile", "a", null, "f", true, false),
                new ItemAction("ondir", "b", null, "f", false, true)));
        assertEquals(Collections.singletonList("onfile"), ids(ItemActionSlots.rows(e, CHECK, false)));
        assertEquals(Collections.singletonList("ondir"), ids(ItemActionSlots.rows(e, CHECK, true)));
    }

    @Test public void badActionsSkipped() {
        ON.clear(); ON.add("m/f");
        List<ItemActionSlots.Entry> e = entries("m", new Mod(
                new ItemAction("Bad Id!", "a", null, "f", true, true),
                new ItemAction("abcdefghijklmnopqrstuvwxyz0123456", "b", null, "f", true, true),
                new ItemAction("ok", null, null, "f", true, true),
                new ItemAction("nofeature", "c", null, null, true, true),
                null));
        assertTrue(ItemActionSlots.rows(e, CHECK, false).isEmpty());
    }

    @Test public void throwingModuleSkipped() {
        ON.clear(); ON.add("a/f"); ON.add("b/f");
        Mod bad = new Mod(file("x"));
        bad.throwList = true;
        List<ItemActionSlots.Entry> e = entries("a", bad, "b", new Mod(file("y")));
        assertEquals(Collections.singletonList("y"), ids(ItemActionSlots.rows(e, CHECK, false)));
    }

    @Test public void orderIsModuleThenList() {
        ON.clear(); ON.add("a/f"); ON.add("b/f");
        List<ItemActionSlots.Entry> e = entries("a", new Mod(file("a1"), file("a2")),
                "b", new Mod(file("b1")));
        assertEquals(Arrays.asList("a1", "a2", "b1"), ids(ItemActionSlots.rows(e, CHECK, false)));
    }

    @Test public void smbUriIsSanitized() {
        assertEquals("smb://nas/share/a.mkv",
                ItemActionSlots.moduleUri("smb://user:pw@nas/share/a.mkv?x=1", true));
        assertEquals("/storage/emulated/0/a.mkv",
                ItemActionSlots.moduleUri("/storage/emulated/0/a.mkv", false));
    }

    @Test public void runIsolatesThrow() {
        ON.clear(); ON.add("m/f");
        Mod m = new Mod(file("x"));
        m.throwRun = true;
        ItemActionSlots.Row r = ItemActionSlots.rows(entries("m", m), CHECK, false).get(0);
        final boolean[] done = {false};
        ItemActionSlots.run(r, null, "/a.mkv", false, "a.mkv", () -> done[0] = true);
        assertFalse(done[0]);
    }

    @Test public void runPassesUri() {
        ON.clear(); ON.add("m/f");
        Mod m = new Mod(file("x"));
        ItemActionSlots.Row r = ItemActionSlots.rows(entries("m", m), CHECK, false).get(0);
        ItemActionSlots.run(r, null, "smb://nas/s/a.mkv", false, "a.mkv", () -> {});
        assertEquals(Collections.singletonList("x smb://nas/s/a.mkv"), m.ran);
    }

    @Test public void legacyRowsForEveryModule() {
        List<String> mods = Arrays.asList("vault", "plain", "other");
        List<String> got = ItemActionSlots.withMenuLabel(mods,
                s -> "plain".equals(s) ? null : "Label " + s);
        assertEquals(Arrays.asList("vault", "other"), got);
    }
}
