package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Intent;
import android.view.View;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NexModuleBrowser;

/** File-list hook (MODULES_PLAN 2.2): modules hide entries and add
 *  badges only while their feature is on, see no logins, and a broken
 *  module changes nothing. */
public class BrowserModuleFilterTest {

    private static class Fake implements NexModuleBrowser {
        String feature = "privacy";
        Set<String> hide = new HashSet<>();
        Map<String, String> badges = new HashMap<>();
        List<String> seen;
        boolean throwing;
        @Override public String browserFeature() { return feature; }
        @Override public Set<String> hideFromListing(List<String> uris) {
            seen = uris;
            if (throwing) throw new IllegalStateException("boom");
            return hide;
        }
        @Override public Map<String, String> listingBadges(List<String> uris) {
            if (throwing) throw new IllegalStateException("boom");
            return badges;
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

    private final Set<String> on = new HashSet<>();
    private final PlayerModuleSlots.FeatureCheck check = (m, f) -> on.contains(m + "/" + f);

    private static List<MediaItem> items(String... uris) {
        List<MediaItem> out = new ArrayList<>();
        for (String u : uris) out.add(new MediaItem(u.substring(u.lastIndexOf('/') + 1), u, false, u.startsWith("smb:"), 10));
        return out;
    }

    private static List<String> uris(List<MediaItem> items) {
        List<String> out = new ArrayList<>();
        for (MediaItem i : items) out.add(i.uri);
        return out;
    }

    private static BrowserModuleFilter.Entry entry(String id, Fake f) {
        return new BrowserModuleFilter.Entry(id, f);
    }

    @Test public void hiddenEntriesAreLeftOut() {
        Fake m = new Fake();
        m.hide.add("/m/secret.mkv");
        on.add("p/privacy");
        List<MediaItem> out = BrowserModuleFilter.apply(items("/m/a.mkv", "/m/secret.mkv"),
                Arrays.asList(entry("p", m)), check);
        assertEquals(Arrays.asList("/m/a.mkv"), uris(out));
    }

    @Test public void switchedOffModuleChangesNothing() {
        Fake m = new Fake();
        m.hide.add("/m/secret.mkv");
        List<MediaItem> out = BrowserModuleFilter.apply(items("/m/a.mkv", "/m/secret.mkv"),
                Arrays.asList(entry("p", m)), check);
        assertEquals(2, out.size());
        assertNull(m.seen);
    }

    @Test public void modulesNeverSeeSmbLogins() {
        Fake m = new Fake();
        m.hide.add("smb://nas/share/b.mkv");
        on.add("p/privacy");
        List<MediaItem> out = BrowserModuleFilter.apply(
                items("smb://user:pw@nas/share/a.mkv", "smb://user:pw@nas/share/b.mkv"),
                Arrays.asList(entry("p", m)), check);
        assertEquals(Arrays.asList("smb://nas/share/a.mkv", "smb://nas/share/b.mkv"), m.seen);
        assertEquals(Arrays.asList("smb://user:pw@nas/share/a.mkv"), uris(out));
    }

    @Test public void badgesAreTrimmedAndFirstModuleWins() {
        Fake a = new Fake();
        a.badges.put("/m/a.mkv", "Duplicate copy of another");
        Fake b = new Fake();
        b.badges.put("/m/a.mkv", "Other");
        b.badges.put("/m/b.mkv", "  ");
        on.add("a/privacy");
        on.add("b/privacy");
        List<MediaItem> out = BrowserModuleFilter.apply(items("/m/a.mkv", "/m/b.mkv"),
                Arrays.asList(entry("a", a), entry("b", b)), check);
        assertEquals("Duplicate co", out.get(0).moduleBadge);
        assertNull(out.get(1).moduleBadge);
    }

    @Test public void throwingModuleChangesNothing() {
        Fake bad = new Fake();
        bad.throwing = true;
        on.add("bad/privacy");
        List<MediaItem> out = BrowserModuleFilter.apply(items("/m/a.mkv"),
                Collections.singletonList(entry("bad", bad)), check);
        assertEquals(1, out.size());
        assertNull(out.get(0).moduleBadge);
    }

    @Test public void moduleCannotAddEntries() {
        Fake m = new Fake();
        m.badges.put("/m/not-listed.mkv", "New");
        on.add("p/privacy");
        List<MediaItem> out = BrowserModuleFilter.apply(items("/m/a.mkv"),
                Arrays.asList(entry("p", m)), check);
        assertEquals(1, out.size());
        assertNull(out.get(0).moduleBadge);
    }

    @Test public void noModulesReturnsSameList() {
        List<MediaItem> in = items("/m/a.mkv");
        assertTrue(BrowserModuleFilter.apply(in, Collections.emptyList(), check) == in);
    }
}
