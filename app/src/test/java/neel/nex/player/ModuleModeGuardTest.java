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

    /** Phone test: a DLNA row in Network took the SMB server branch
     *  ("show its shares") with an empty host. The module branch must
     *  come before every Network / shares branch. */
    @Test public void moduleRowTapBeforeSmbServerBranch() throws Exception {
        String click = src("PlaybackClickChunk.java");
        int mod = click.indexOf("if (item.sourceModuleId != null && item.isDirectory) {");
        assertTrue(mod >= 0);
        assertTrue("before the shares branch", mod < click.indexOf("// Tapped a share -> open it as an SMB folder."));
        assertTrue("before the server branch", mod < click.indexOf("// Tapped a server -> show its shares in this list."));
    }

    /** Phone test: the line under the title showed the raw UPnP link.
     *  It shows the trail of names instead: server › folder › … */
    @Test public void crumbIsNamesNotLink() {
        assertEquals("Laptop", BrowserActivity.childCrumb(null, "Laptop"));
        assertEquals("Laptop \u203a Videos", BrowserActivity.childCrumb("Laptop", "Videos"));
        assertEquals("Laptop \u203a Videos \u203a All Videos",
                BrowserActivity.childCrumb("Laptop \u203a Videos", "All Videos"));
    }

    @Test public void crumbWiredForModuleMode() throws Exception {
        String bc = between(src("BrowserActivity.java"), "protected void updateBreadcrumb() {", "\n    }\n");
        assertTrue(bc.contains("mode == MODE_MODULE"));
        assertTrue(bc.contains("moduleCrumb"));
        String dir = between(src("PlaybackClickChunk.java"), "if (item.sourceModuleId != null && item.isDirectory) {", "return;");
        assertTrue(dir.contains("EXTRA_MODULE_CRUMB"));
        // the trail is where you came from: the opening folder's own
        // title is appended, the new folder's name is not (it is the title)
        assertTrue(dir.contains("R.id.tvTitle"));
        assertFalse(dir.contains("childCrumb(\n                    activity.mode == BrowserActivity.MODE_MODULE ? activity.moduleCrumb : null, item.name)"));
    }

    /** A DLNA folder can't be a Home favourite (it would reopen as a
     *  local folder): the star is hidden in MODE_MODULE. */
    @Test public void noFavouriteStarInModuleMode() throws Exception {
        String pin = between(src("BrowserMiscChunk.java"), "protected void updatePinButton() {", "\n    }\n");
        assertTrue(pin.contains("MODE_MODULE"));
    }

    /** A DLNA folder with nothing playable (Pictures) says so. */
    @Test public void moduleEmptyFolderMessage() throws Exception {
        String a = src("BrowserAutoplayChunk.java");
        assertTrue(a.contains("mode == MODE_MODULE) {\n                                    emptyView.setText(R.string.browser_module_empty);"));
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
