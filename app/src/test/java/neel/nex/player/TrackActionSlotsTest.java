package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Intent;
import android.view.View;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NexModuleTrackActions;
import neel.nex.player.modules.host.NexModuleTrackActions.TrackAction;

/** Module rows in the player's subtitle panel: only switched-on
 *  features show, a broken module is skipped, never crashes the panel. */
public class TrackActionSlotsTest {

    private static class Fake implements NexModuleTrackActions {
        final List<TrackAction> actions = new ArrayList<>();
        boolean throwList, throwRun;
        final List<String> ran = new ArrayList<>();
        @Override public List<TrackAction> subtitleActions() {
            if (throwList) throw new IllegalStateException("boom");
            return actions;
        }
        @Override public void onTrackAction(Activity p, String id) {
            ran.add(id);
            if (throwRun) throw new IllegalStateException("boom");
        }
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

    private static final Set<String> ON = new HashSet<>(Arrays.asList("a/download", "b/download"));
    private static final PlayerModuleSlots.FeatureCheck CHECK =
            (m, f) -> ON.contains(m + "/" + f);

    private static List<String> ids(List<TrackActionSlots.Row> rows) {
        List<String> out = new ArrayList<>();
        for (TrackActionSlots.Row r : rows) out.add(r.entry.moduleId + "/" + r.action.id + ":" + r.action.label);
        return out;
    }

    @Test public void onlySwitchedOnFeaturesShow() {
        Fake a = new Fake();
        a.actions.add(new TrackAction("dl", "Download", "download"));
        a.actions.add(new TrackAction("x", "Other", "other"));
        List<TrackActionSlots.Row> rows = TrackActionSlots.rows(
                Arrays.asList(new TrackActionSlots.Entry("a", a)), CHECK);
        assertEquals(Arrays.asList("a/dl:Download"), ids(rows));
    }

    @Test public void throwingModuleSkippedNextStillListed() {
        Fake bad = new Fake();
        bad.throwList = true;
        Fake b = new Fake();
        b.actions.add(new TrackAction("dl", "Download", "download"));
        List<TrackActionSlots.Row> rows = TrackActionSlots.rows(Arrays.asList(
                new TrackActionSlots.Entry("a", bad), new TrackActionSlots.Entry("b", b)), CHECK);
        assertEquals(Arrays.asList("b/dl:Download"), ids(rows));
    }

    @Test public void badIdsAndLabelsSkippedLongLabelsTrimmed() {
        Fake a = new Fake();
        a.actions.add(new TrackAction("Bad Id!", "Download", "download"));
        a.actions.add(new TrackAction("blank", "   ", "download"));
        a.actions.add(null);
        String fifty = "12345678901234567890123456789012345678901234567890";
        a.actions.add(new TrackAction("long", fifty, "download"));
        List<TrackActionSlots.Row> rows = TrackActionSlots.rows(
                Arrays.asList(new TrackActionSlots.Entry("a", a)), CHECK);
        assertEquals(Arrays.asList("a/long:" + fifty.substring(0, 40)), ids(rows));
    }

    @Test public void runSwallowsModuleErrors() {
        Fake a = new Fake();
        a.throwRun = true;
        a.actions.add(new TrackAction("dl", "Download", "download"));
        TrackActionSlots.Row row = TrackActionSlots.rows(
                Arrays.asList(new TrackActionSlots.Entry("a", a)), CHECK).get(0);
        TrackActionSlots.run(row, new Activity());
        assertTrue(a.ran.contains("dl"));
    }
}
