package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 5.3 guards: MODE_MODULE (a network-source module's folders) is a
 *  read-only browser — no selection, Details-only menu, no browser
 *  filters, no SMB calls, errors shown with Try again. */
public class ModuleModeGuardTest {
    private static String src(String n) throws Exception { return NetworkRowsGuardTest.src(n); }

    private static String between(String s, String from, String to) {
        int a = s.indexOf(from);
        assertTrue("missing: " + from, a >= 0);
        int b = s.indexOf(to, a + from.length());
        assertTrue("missing after " + from + ": " + to, b >= 0);
        return s.substring(a, b);
    }

    @Test public void modeConstant() {
        assertEquals(4, BrowserActivity.MODE_MODULE);
        assertEquals("source_module", BrowserActivity.EXTRA_SOURCE_MODULE);
    }

    @Test public void listingErrorShown() throws Exception {
        String load = src("BrowserAutoplayChunk.java");
        assertTrue(load.contains("fMode == MODE_MODULE ? NetworkSourceSlots.lastError"));
        assertTrue(src("BrowserActivity.java").contains("R.string.browser_try_again"));
    }

    @Test public void selectionOffInModuleMode() throws Exception {
        String sel = between(src("SelectionManager.java"), "boolean isSelectable(MediaItem item) {", "\n    }\n");
        assertTrue(sel.contains("MODE_MODULE) return false"));
    }

    @Test public void menuDetailsOnly() throws Exception {
        String show = between(src("ItemMenu.java"), "void show(final MediaItem item) {", "boolean video =");
        String mod = between(show, "if (a.mode == BrowserActivity.MODE_MODULE)", "return;");
        assertTrue(mod.contains("details(item)"));
        assertFalse(mod.contains("rename"));
        assertFalse(mod.contains("confirmDelete"));
        assertFalse(mod.contains("addModuleRows"));
    }

    @Test public void noBrowserFiltersInModuleMode() throws Exception {
        String li = between(src("ItemSource.java"), "List<MediaItem> loadItems(", "private List<MediaItem> applyModules");
        assertTrue(li.contains("mode != BrowserActivity.MODE_MODULE"));
    }

    @Test public void noSmbBranchTouched() throws Exception {
        String branch = between(src("ItemSource.java"), "if (mode == BrowserActivity.MODE_MODULE) {", "return out;");
        assertTrue(branch.contains("NetworkSourceSlots.listBlocking("));
        assertFalse(branch.contains("smb."));
        assertFalse(branch.contains("credsFor"));
        // and it comes before any SMB listing
        String all = src("ItemSource.java");
        assertTrue(all.indexOf("if (mode == BrowserActivity.MODE_MODULE) {") < all.indexOf("smb.listFiles("));
    }

    @Test public void playUsesItemUriAndName() throws Exception {
        String click = src("PlaybackClickChunk.java");
        String dir = between(click, "if (item.sourceModuleId != null && item.isDirectory) {", "return;");
        assertTrue(dir.contains("MODE_MODULE"));
        assertTrue(dir.contains("EXTRA_SOURCE_MODULE"));
        assertTrue(dir.contains("item.uri"));
        // module files are never SMB, so play URIs are item.uri as-is
        assertTrue(click.contains("item.isSmb ? SmbClient.playUri(item.uri, activity.smbUser, activity.smbPass) : item.uri"));
    }

    @Test public void noThumbnailFetchForModuleItems() throws Exception {
        assertTrue(src("MediaAdapter.java").contains("item.sourceModuleId == null"));
        assertTrue(src("DetailsActivity.java").contains("EXTRA_SOURCE_MODULE"));
    }

    @Test public void signInHiddenInModuleMode() throws Exception {
        String err = between(src("BrowserAutoplayChunk.java"), "if (fErr != null && !fErr.isEmpty()) {", "} else if (guestEmpty) {");
        assertTrue(err.contains("MODE_MODULE"));
    }

    @Test public void playerSubLineNotFromLinkFolder() throws Exception {
        String sub = between(src("PlaybackNextChunk.java"), "protected String subLineFor(MediaItem item) {", "String parent =");
        assertTrue(sub.contains("item.sourceModuleId != null"));
    }

    private static MediaItem dlna(String name, String id) {
        MediaItem m = new MediaItem(name, "http://192.168.1.41:10243/WMPNSSv4/" + id + "/0_" + id + ".mp4", false, false, 0);
        m.kind = "video";
        m.sourceModuleId = "neel.nex.dlna";
        return m;
    }

    @Test public void nextEpisodeInModuleListingIgnoresUriFolders() {
        MediaItem e1 = dlna("Episode 1", "111"), e2 = dlna("Episode 2", "222"), e3 = dlna("Episode 3", "333");
        java.util.List<MediaItem> listing = java.util.Arrays.asList(e3, e1, e2);
        assertEquals(e2, PlaybackNextChunk.nextVideoAfter(listing, e1));
        assertEquals(e3, PlaybackNextChunk.nextVideoAfter(listing, e2));
        assertEquals(null, PlaybackNextChunk.nextVideoAfter(listing, e3));
    }
}
