package neel.nex.player.modules.mediainfo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Media Info guards: contract-only imports, small files, and the sheet
 *  never sees the file's URI (name only). */
public class MediaInfoGuardTest {
    static File srcDir() {
        String base = "modules-src/mediainfo/java/neel/nex/player/modules/mediainfo/";
        File dir = new File(base);
        if (!dir.isDirectory()) dir = new File("../" + base);
        assertTrue("mediainfo source dir", dir.isDirectory());
        return dir;
    }

    static File repoFile(String rel) {
        File f = new File(rel);
        return f.exists() ? f : new File("../" + rel);
    }

    static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    static File[] sources() {
        File[] fs = srcDir().listFiles((d, n) -> n.endsWith(".java"));
        assertTrue(fs != null && fs.length > 0);
        return fs;
    }

    @Test public void importsOnlyContract() throws Exception {
        int contract = 0;
        for (File f : sources()) {
            for (String line : read(f).split("\n")) {
                if (line.startsWith("import neel.nex.player.")) {
                    assertTrue(f.getName() + ": " + line,
                            line.startsWith("import neel.nex.player.modules.host."));
                    contract++;
                }
            }
        }
        assertTrue(contract >= 1);
    }

    @Test public void filesUnderChunkLimit() throws Exception {
        for (File f : sources()) {
            int lines = read(f).split("\n", -1).length;
            assertTrue(f.getName() + " has " + lines + " lines", lines < 599);
        }
    }

    @Test public void noPathInSheet() throws Exception {
        String sheet = read(new File(srcDir(), "InfoSheet.java"));
        assertFalse("InfoSheet must not take a uri", sheet.toLowerCase().contains("uri"));
        assertFalse(sheet.contains("smb://"));
    }

    @Test public void packScriptAndArtwork() throws Exception {
        String sh = read(repoFile("tools/pack-mediainfo-nx.sh"));
        for (String want : new String[]{"\"minHost\": 78", "neel.nex.mediainfo", "--v2",
                "\"details\"", "\"video-info\"", "\"media-info\"", "\"player-events\"",
                "media-info-1.0.0.nx"}) {
            assertTrue(want, sh.contains(want));
        }
        assertFalse(sh.contains("\"item-actions\""));
        assertFalse(sh.contains("\"player-controls\""));
        String art = read(repoFile("modules-src/mediainfo/make_art.py"));
        assertFalse("no tool icon any more", art.contains("info.png"));
        assertTrue(art.contains("SUPERSAMPLE = 4"));
    }

    @Test public void notItemActionsOrToolButtons() throws Exception {
        String mod = read(new File(srcDir(), "MediaInfoModule.java"));
        assertFalse(mod.contains("NexModuleItemActions"));
        assertFalse(mod.contains("NexModulePlayerControls"));
        assertTrue(mod.contains("NexModuleMediaInfo"));
    }

    @Test public void screenUsesPalette() throws Exception {
        String screen = read(new File(srcDir(), "MiScreen.java"));
        assertTrue(screen.contains("host.palette("));
        assertFalse("no colour literals in MiScreen", screen.matches("(?s).*0x[0-9A-Fa-f]{8}.*"));
        assertTrue(read(new File(srcDir(), "MediaInfoModule.java")).contains("MiScreen.create("));
    }

    @Test public void statusText() {
        assertEquals("On", MiScreen.status(true));
        assertEquals("Off", MiScreen.status(false));
    }
}
