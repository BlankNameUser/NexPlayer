package neel.nex.player.modules.playercontrols;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import neel.nex.player.modules.host.NexModulePlayerControls;

/** Player Controls guards: swipe math clamps, slots and features,
 *  module boundary (code imports only the contract). */
public class PlayerControlsGuardTest {
    @Test public void brightnessMath() {
        assertEquals(0.5f, ControlsMath.brightness(-1f, 0f), 1e-6);
        assertEquals(0.01f, ControlsMath.brightness(0.2f, -5f), 1e-6);
        assertEquals(1f, ControlsMath.brightness(0.9f, 0.5f), 1e-6);
        assertEquals(0.7f, ControlsMath.brightness(0.5f, 0.2f), 1e-6);
    }

    @Test public void volumeMath() {
        assertEquals(0, ControlsMath.volume(0, 15, -0.5f));
        assertEquals(15, ControlsMath.volume(15, 15, 0.3f));
        assertEquals(9, ControlsMath.volume(6, 15, 0.2f));
        assertEquals(0, ControlsMath.volume(3, 0, 0.5f));
        assertEquals(0f, ControlsMath.volumeLevel(5, 0), 0f);
        assertEquals(0.6f, ControlsMath.volumeLevel(9, 15), 1e-6);
    }

    @Test public void slotsAndFeatures() {
        PlayerControlsModule m = new PlayerControlsModule();
        assertEquals("brightness", m.playerDragFeature(NexModulePlayerControls.SIDE_LEFT));
        assertEquals("volume", m.playerDragFeature(NexModulePlayerControls.SIDE_RIGHT));
        List<NexModulePlayerControls.ToolButton> b = m.playerToolButtons();
        assertEquals(1, b.size());
        assertEquals("lock", b.get(0).id);
        assertEquals("lock", b.get(0).featureId);
        assertEquals(NexModulePlayerControls.TOOL_LOCK, b.get(0).replaces);
        assertNull(b.get(0).iconAsset);
    }

    @Test public void importsOnlyContract() throws Exception {
        String base = "modules-src/playercontrols/java/neel/nex/player/modules/playercontrols/";
        File dir = new File(base);
        if (!dir.isDirectory()) dir = new File("../" + base);
        assertTrue("playercontrols source dir", dir.isDirectory());
        String[] names = {"ControlsMath.java", "PlayerControlsModule.java"};
        int contractImports = 0;
        for (String n : names) {
            String src = new String(Files.readAllBytes(new File(dir, n).toPath()),
                    StandardCharsets.UTF_8);
            for (String line : src.split("\n")) {
                if (line.startsWith("import neel.nex.player.")) {
                    assertTrue(n + ": " + line,
                            line.startsWith("import neel.nex.player.modules.host."));
                    contractImports++;
                }
            }
        }
        assertTrue("at least one contract import", contractImports >= 1);
    }
}
