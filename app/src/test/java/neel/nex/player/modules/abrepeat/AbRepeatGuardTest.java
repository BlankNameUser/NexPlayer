package neel.nex.player.modules.abrepeat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import neel.nex.player.modules.host.NexModulePlayerControls;

/** A-B Repeat guards: three tool buttons, contract-only imports, chip
 *  texts that fit the host's 40-character cut, small files. */
public class AbRepeatGuardTest {
    static File srcDir() {
        String base = "modules-src/abrepeat/java/neel/nex/player/modules/abrepeat/";
        File dir = new File(base);
        if (!dir.isDirectory()) dir = new File("../" + base);
        assertTrue("abrepeat source dir", dir.isDirectory());
        return dir;
    }

    static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    static File[] sources() {
        File[] fs = srcDir().listFiles((d, n) -> n.endsWith(".java"));
        assertTrue(fs != null && fs.length > 0);
        return fs;
    }

    @Test public void buttons() {
        List<NexModulePlayerControls.ToolButton> b = new AbRepeatModule().playerToolButtons();
        assertEquals(3, b.size());
        String[][] want = {
                {"ab", "A-B repeat", "ab.png", "loop"},
                {"prev", "Previous frame", "prev_frame.png", "frame-step"},
                {"next", "Next frame", "next_frame.png", "frame-step"}};
        for (int i = 0; i < 3; i++) {
            assertEquals(want[i][0], b.get(i).id);
            assertEquals(want[i][1], b.get(i).label);
            assertEquals(want[i][2], b.get(i).iconAsset);
            assertEquals(want[i][3], b.get(i).featureId);
            assertNull(b.get(i).replaces);
        }
        AbRepeatModule m = new AbRepeatModule();
        assertNull(m.playerDragFeature(NexModulePlayerControls.SIDE_LEFT));
        assertNull(m.playerDragFeature(NexModulePlayerControls.SIDE_RIGHT));
    }

    @Test public void importsOnlyContract() throws Exception {
        int contractImports = 0;
        for (File f : sources()) {
            for (String line : read(f).split("\n")) {
                if (line.startsWith("import neel.nex.player.")) {
                    assertTrue(f.getName() + ": " + line,
                            line.startsWith("import neel.nex.player.modules.host."));
                    contractImports++;
                }
            }
        }
        assertTrue("at least one contract import", contractImports >= 1);
    }

    @Test public void chipTextsFit() throws Exception {
        Pattern p = Pattern.compile("playerShowChip\\([^,]+,\\s*\"([^\"]*)\"");
        int seen = 0;
        for (File f : sources()) {
            Matcher m = p.matcher(read(f));
            while (m.find()) {
                seen++;
                assertTrue(f.getName() + ": " + m.group(1), m.group(1).length() <= 40);
            }
        }
        assertTrue("chip calls found", seen >= 3);
    }

    @Test public void filesUnderChunkLimit() throws Exception {
        for (File f : sources()) {
            int lines = read(f).split("\n", -1).length;
            assertTrue(f.getName() + " has " + lines + " lines", lines < 599);
        }
    }

    static File repoFile(String rel) {
        File f = new File(rel);
        return f.exists() ? f : new File("../" + rel);
    }

    @Test public void packScriptAndArtwork() throws Exception {
        String sh = read(repoFile("tools/pack-abrepeat-nx.sh"));
        assertTrue(sh.contains("\"minHost\": 78"));
        assertTrue(sh.contains("neel.nex.abrepeat"));
        assertTrue(sh.contains("--v2"));
        assertTrue(sh.contains("\"loop\""));
        assertTrue(sh.contains("\"frame-step\""));
        assertTrue(sh.contains("ab-repeat-1.0.2.nx"));
        String art = read(repoFile("modules-src/abrepeat/make_art.py"));
        for (String a : new String[]{"ab.png", "prev_frame.png", "next_frame.png"})
            assertTrue(a, art.contains(a));
    }

    /** The player draws tool icons at 24dp (72-96 px on phones): ship
     *  96 px, antialiased, so they are never stretched. */
    @Test public void toolIconsSharp() throws Exception {
        String art = read(repoFile("modules-src/abrepeat/make_art.py"));
        assertTrue(art.contains("TOOL_PX = 96"));
        assertTrue(art.contains("SUPERSAMPLE = 4"));
    }

    /** The module screen follows the app theme: colours come from the
     *  host palette, never hard-coded (AbUi's no-palette fallback aside). */
    @Test public void screenUsesPalette() throws Exception {
        String screen = read(new File(srcDir(), "AbScreen.java"));
        assertTrue(screen.contains("host.palette("));
        assertTrue("no colour literals in AbScreen", !screen.matches("(?s).*0x[0-9A-Fa-f]{8}.*"));
        assertTrue(read(new File(srcDir(), "AbRepeatModule.java")).contains("AbScreen.create("));
    }

    @Test public void statusText() {
        assertEquals("On", AbScreen.status(true));
        assertEquals("Off", AbScreen.status(false));
    }
}
