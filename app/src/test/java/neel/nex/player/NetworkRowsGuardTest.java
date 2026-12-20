package neel.nex.player;

import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;

/** 5.3 guards: module rows in the Network list — SMB rows first and
 *  never waiting, rows read on the UI thread, visibility follows the
 *  screen, Forget only on module rows. */
public class NetworkRowsGuardTest {
    static String src(String name) throws Exception {
        String base = "app/src/main/java/neel/nex/player/";
        File f = new File(base + name);
        if (!f.exists()) f = new File("src/main/java/neel/nex/player/" + name);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static String between(String s, String from, String to) {
        int a = s.indexOf(from);
        assertTrue("missing: " + from, a >= 0);
        int b = s.indexOf(to, a + from.length());
        assertTrue("missing after " + from + ": " + to, b >= 0);
        return s.substring(a, b);
    }

    @Test public void smbRowsBuiltBeforeModuleRows() throws Exception {
        String root = between(src("ItemSource.java"), "if (mode == BrowserActivity.MODE_LOCAL && !showingShares)", "return out;");
        int smb = root.indexOf("savedHosts()");
        int mod = root.indexOf("moduleRows");
        assertTrue("SMB rows loop present", smb >= 0);
        assertTrue("module rows appended", mod > smb);
    }

    @Test public void moduleRowsSnapshottedOnUiThread() throws Exception {
        String load = between(src("BrowserAutoplayChunk.java"), "protected void load() {", "new Thread(");
        assertTrue(load.contains("NetworkSourceSlots.rows("));
    }

    @Test public void networkVisibleTrueOnResume() throws Exception {
        String resume = between(src("BrowserActivity.java"), "protected void onResume() {", "protected void onPause()");
        assertTrue(resume.contains("syncNetworkVisible("));
    }

    @Test public void networkVisibleFalseOnPause() throws Exception {
        String pause = between(src("BrowserActivity.java"), "protected void onPause() {", "protected void onUsbVolumesChanged()");
        assertTrue(pause.contains("NetworkSourceSlots.visible(") || pause.contains("syncNetworkVisible(false)"));
        String sync = between(src("BrowserActivity.java"), "void syncNetworkVisible(", "\n    }\n");
        assertTrue(sync.contains("clearRefreshTarget("));
    }

    @Test public void notInPickMode() throws Exception {
        String root = between(src("BrowserActivity.java"), "boolean isNetworkRoot()", "\n    }\n");
        assertTrue(root.contains("!pickMode"));
        assertTrue(root.contains("!showingShares"));
        assertTrue(root.contains("MODE_LOCAL"));
    }

    @Test public void loadRechecksVisibility() throws Exception {
        String load = between(src("BrowserAutoplayChunk.java"), "protected void load() {", "new Thread(");
        assertTrue(load.contains("syncNetworkVisible("));
    }

    @Test public void forgetOnlyOnModuleRows() throws Exception {
        String show = between(src("ItemMenu.java"), "void show(final MediaItem item) {", "boolean video =");
        assertTrue(show.contains("item.sourceRowId != null"));
        assertTrue(show.contains("onForgetRow("));
    }

    @Test public void longPressModuleRowOpensMenu() throws Exception {
        String lp = between(src("BrowserMiscChunk.java"), "protected void onItemLongClick(final MediaItem item) {", "SmbClient.isServerRoot(item.uri)");
        assertTrue(lp.contains("item.sourceRowId != null"));
    }

    @Test public void refreshWired() throws Exception {
        String bridge = between(src("HostBridge.java"), "public void refreshNetworkRows()", "\n    }");
        assertTrue(bridge.contains("NetworkSourceSlots.requestRefresh()"));
    }

    @Test public void rowSubLineShown() throws Exception {
        assertTrue(src("MediaAdapter.java").contains("item.subLine"));
    }
}
