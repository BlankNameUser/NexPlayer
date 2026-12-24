package neel.nex.player.modules.skipintro;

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

/** Skip Intro guards: one tool button, no swipes, contract-only
 *  imports, chip texts that fit the host's 40-character cut. */
public class SkipIntroGuardTest {
    static File srcDir() {
        String base = "modules-src/skipintro/java/neel/nex/player/modules/skipintro/";
        File dir = new File(base);
        if (!dir.isDirectory()) dir = new File("../" + base);
        assertTrue("skipintro source dir", dir.isDirectory());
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

    @Test public void toolButtonAndNoDrags() {
        SkipIntroModule m = new SkipIntroModule();
        List<NexModulePlayerControls.ToolButton> b = m.playerToolButtons();
        assertEquals(1, b.size());
        assertEquals("mark", b.get(0).id);
        assertEquals("intro", b.get(0).featureId);
        assertEquals("skip.png", b.get(0).iconAsset);
        assertNull(b.get(0).replaces);
        assertNull(m.playerDragFeature(NexModulePlayerControls.SIDE_LEFT));
        assertNull(m.playerDragFeature(NexModulePlayerControls.SIDE_RIGHT));
        assertNull(m.itemMenuLabel());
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

    @Test public void screenAndSettingsAreReal() throws Exception {
        String m = read(new File(srcDir(), "SkipIntroModule.java"));
        assertTrue(m.contains("SkipScreen.create("));
        assertTrue(m.contains("SkipSettingsView.create("));
    }

    @Test public void packScriptManifest() throws Exception {
        File f = new File("tools/pack-skipintro-nx.sh");
        if (!f.isFile()) f = new File("../tools/pack-skipintro-nx.sh");
        assertTrue("pack script", f.isFile());
        String s = read(f);
        assertTrue(s.contains("\"id\": \"neel.nex.skipintro\""));
        assertTrue(s.contains("\"minHost\": 77"));
        assertTrue(s.contains("\"signing\": 2"));
        assertTrue(s.contains("[\"player-events\", \"player-controls\"]"));
        assertTrue(s.contains("{\"id\": \"intro\""));
        assertTrue(s.contains("{\"id\": \"credits\""));
        assertTrue(s.contains("8-skip-intro/skip-intro-1.0.2.nx"));
        assertTrue(s.contains("vault-signing-private.pem"));
    }
}
