package neel.nex.player;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Guard: Modules tab toggle mirrors Videos tab. Both hideable
 *  cells must stay independent (per-tab animators + toggle state)
 *  so all four Videos x Modules combinations lay out by weight,
 *  and a hidden tab can never be opened or stranded on. */
public class ModulesTabGuardTest {

    private static String read(String rel) throws Exception {
        String[] candidates = {rel, "app/" + rel, "../app/" + rel};
        for (String c : candidates) {
            File f = new File(c);
            if (f.isFile()) return new String(Files.readAllBytes(f.toPath()),
                    StandardCharsets.UTF_8);
        }
        fail("cannot locate " + rel);
        return "";
    }

    @Test public void tabOrderAndIds() throws Exception {
        String nav = read("src/main/java/neel/nex/player/BottomNav.java");
        assertTrue(nav.contains(
                "HOME = 0, VIDEOS = 1, NETWORK = 2, MODULES = 3, SETTINGS = 4"));
        String layout = read("src/main/res/layout/view_bottom_nav.xml");
        assertTrue(layout.indexOf("navNetwork") < layout.indexOf("navModules"));
        assertTrue(layout.indexOf("navModules") < layout.indexOf("navSettings"));
    }

    @Test public void bothTogglesIndependent() throws Exception {
        String nav = read("src/main/java/neel/nex/player/BottomNav.java");
        // attach applies both cells; go() guards both hidden tabs.
        assertTrue(nav.contains("applyTabWeight(jelly, VIDEOS, videosShown)"));
        assertTrue(nav.contains("applyTabWeight(jelly, MODULES, modulesShown)"));
        assertTrue(nav.contains("to == MODULES && !modulesTabShown(a)"));
        assertTrue(nav.contains("active == MODULES && !modulesShown"));
        // Per-tab toggle state, not one shared slot.
        assertTrue(nav.contains("toggleStartAt[tab]"));
        String jelly = read("src/main/java/neel/nex/player/JellyNavView.java");
        assertTrue(jelly.contains("tabAnimators[tab]"));
        String state = read("src/main/java/neel/nex/player/JellyStateChunk.java");
        assertTrue(state.contains("ValueAnimator[] tabAnimators"));
    }

    @Test public void prefDefaultOffAndSettingsRow() throws Exception {
        String prefs = read("src/main/java/neel/nex/player/Prefs.java");
        assertTrue(prefs.contains("modulesTabShown()"));
        assertTrue(prefs.contains("KEY_MODULES_TAB, false"));
        String settings = read("src/main/java/neel/nex/player/SettingsActivity.java");
        assertTrue(settings.contains("R.id.rowModulesTab"));
        assertTrue(settings.contains("BottomNav.setModulesTabShown"));
    }

    @Test public void placeholderListsFiveModules() throws Exception {
        String strings = read("src/main/res/values/strings_modules.xml");
        for (String name : new String[]{"Private Vault", "Subtitle Downloader",
                "Themes", "Phone SMB Server", "Cast"}) {
            assertTrue(name, strings.contains(name));
        }
        String manifest = read("src/main/AndroidManifest.xml");
        assertTrue(manifest.contains(".ModulesActivity"));
    }
}
