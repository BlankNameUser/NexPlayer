package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;

/** v3.4 security fixes: server file names can never steer a copy
 *  outside the destination folder, and diagnostics never reveal
 *  password characters. */
public class CopySafetyTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void normalNamesAreSafe() {
        assertTrue(FolderTree.isSafeName("Episode 01.mkv"));
        assertTrue(FolderTree.isSafeName("..hidden"));
        assertTrue(FolderTree.isSafeName("a..b"));
        assertTrue(FolderTree.isSafeRel("Show/Season 1/ep.mkv"));
    }

    @Test public void traversalNamesAreRejected() {
        assertFalse(FolderTree.isSafeName(".."));
        assertFalse(FolderTree.isSafeName("."));
        assertFalse(FolderTree.isSafeName(""));
        assertFalse(FolderTree.isSafeName(null));
        assertFalse(FolderTree.isSafeName("../../DCIM/x.jpg")); // "..%2F..%2FDCIM%2Fx.jpg" decoded
        assertFalse(FolderTree.isSafeName("a\\b"));
        assertFalse(FolderTree.isSafeName("a\0b"));
        assertFalse(FolderTree.isSafeRel("Show/../../x"));
        assertFalse(FolderTree.isSafeRel("Show//x"));
        assertFalse(FolderTree.isSafeRel("/abs"));
    }

    @Test public void destinationMustStayInsideFolder() throws Exception {
        File dest = tmp.newFolder("dest");
        assertTrue(FileCopier.isInsideLocal(dest.getPath(), new File(dest, "a.mkv").getPath()));
        assertTrue(FileCopier.isInsideLocal(dest.getPath(), new File(dest, "sub/a.mkv").getPath()));
        assertFalse(FileCopier.isInsideLocal(dest.getPath(), dest.getPath() + "/../escape.mkv"));
        assertFalse(FileCopier.isInsideLocal(dest.getPath(), dest.getPath()));
        // a sibling whose name merely starts with the folder's name
        assertFalse(FileCopier.isInsideLocal(dest.getPath(), dest.getPath() + "2/a.mkv"));
    }

    @Test public void fingerprintRevealsNoCharacters() {
        String fp = SmbClient.fingerprint("Secret#Pass9");
        assertTrue(fp.startsWith("len=12 sha256="));
        assertFalse(fp.contains("S"));
        assertFalse(fp.contains("9'"));
        assertEquals(fp, SmbClient.fingerprint("Secret#Pass9"));
        assertEquals("no password", SmbClient.fingerprint(""));
    }
}
