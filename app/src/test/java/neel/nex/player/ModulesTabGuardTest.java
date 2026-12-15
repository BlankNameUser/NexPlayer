package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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

    @Test public void installedOnlyNoComingSoonAndToggleBlocked() throws Exception {
        String strings = read("src/main/res/values/strings_modules.xml");
        assertFalse(strings.contains("Coming soon"));
        assertFalse(strings.contains("Subtitle Downloader"));
        String layout = read("src/main/res/layout/activity_modules.xml");
        assertTrue(layout.contains("@+id/moduleAdd"));
        assertFalse(layout.contains("moduleVaultCard"));
        String manifest = read("src/main/AndroidManifest.xml");
        assertTrue(manifest.contains(".ModulesActivity"));
        assertTrue(manifest.contains(".ModuleScreenActivity"));
        assertFalse(manifest.contains("VaultActivity"));
        // Toggle off blocked while modules installed.
        String settings = read("src/main/java/neel/nex/player/SettingsActivity.java");
        assertTrue(settings.contains("installedCount"));
        assertTrue(settings.contains("Modules still installed"));
        assertTrue(settings.contains("Delete them in the Modules section first"));
        // Delete runs module onRemove before file deletion.
        String modules = read("src/main/java/neel/nex/player/ModulesActivity.java");
        assertTrue(modules.contains("l.module.onRemove"));
        assertTrue(modules.indexOf("l.module.onRemove")
                < modules.indexOf("ModuleLoader.deleteFile"));
        assertTrue(modules.contains("removalPrompt"));
    }


    @Test public void cardClickOpensNoOpenPill() throws Exception {
        String card = read("src/main/java/neel/nex/player/ModuleCardView.java");
        // Whole card opens; redundant Open pill removed.
        assertTrue(card.contains("root.setOnClickListener(v -> actions.open(l))"));
        assertTrue(card.contains("setContentDescription(\"Open \""));
        assertFalse(card.contains("\u25b6"));
        // No Open pill: no pill opens the module.
        assertFalse(card.contains("\"Open\""));
        assertFalse(card.matches("(?s).*pill\\([^;]*actions\\.open.*"));
        // 5.1: one Features/Settings pill, only for modules that
        // declare features or offer a settings page.
        assertTrue(card.contains("String label = settingsPillLabel("));
        assertTrue(card.contains("v -> actions.features(l)"));
        // Trash Delete pill remains.
        assertTrue(card.contains("deletePill(ctx, d, v -> actions.delete(l))"));
        assertTrue(card.contains("R.drawable.ic_delete"));
    }

    @Test public void modulesSurviveAppUpdate() throws Exception {
        // Installed .nx live in private files/modules (not cache):
        // Android preserves app private storage across APK update
        // with same package+signer; loader rescans disk each start.
        String loader = read("src/main/java/neel/nex/player/ModuleLoader.java");
        assertTrue(loader.contains("new File(c.getFilesDir(), \"modules\")"));
        assertTrue(loader.contains("listFiles((d, n) -> n.endsWith(\".nx\"))"));
        assertFalse(loader.contains("getCacheDir(), \"modules\""));
        // Vault data excluded from backup/transfer, never wiped by
        // update path; no startup deletion of modules/vault dirs.
        String backup = read("src/main/res/xml/backup_rules.xml");
        assertTrue(backup.contains("path=\"vault/\""));
        String extraction = read("src/main/res/xml/data_extraction_rules.xml");
        assertTrue(extraction.contains("path=\"vault/\""));
    }

    @Test public void vaultArtAndColoursLiveInNxOnly() throws Exception {
        // Host APK is bridge only: no vault icon/colour assets in host.
        String card = read("src/main/java/neel/nex/player/ModuleCardView.java");
        assertFalse(card.contains("vault"));
        // Module source carries Dimm palette + artwork, packed to .nx.
        String screen = read("../modules-src/vault/java/neel/nex/player/"
                + "modules/vault/VaultScreen.java");
        assertTrue(screen.contains("0xFFEA9897"));
        assertTrue(screen.contains("0xFFF4EFE8"));
        assertTrue(screen.contains("0xFFBD6868"));
        assertTrue(screen.contains("0xFF403A35"));
        String pack = read("../tools/pack-vault-nx.sh");
        assertTrue(pack.contains("\"version\": \"1.0.3\""));
        assertTrue(pack.contains("vault-1.0.3.nx"));
        assertTrue(pack.contains("modules-src/vault/assets/icon.png"));
        assertTrue(pack.contains("modules-src/vault/assets/banner.png"));
    }

    @Test public void paletteContractAndVaultUsesIt() throws Exception {
        String host = read("src/main/java/neel/nex/player/modules/host/ModuleHost.java");
        assertTrue(host.contains("final class Palette"));
        assertTrue(host.contains("Palette palette(Activity activity)"));
        String bridge = read("src/main/java/neel/nex/player/HostBridge.java");
        assertTrue(bridge.contains("R.attr.nexBg"));
        assertTrue(bridge.contains("R.attr.nexAccentInk"));
        String screen = read("../modules-src/vault/java/neel/nex/player/"
                + "modules/vault/VaultScreen.java");
        assertTrue(screen.contains("host.palette(activity)"));
        assertTrue(screen.contains("palette().background"));
        assertTrue(screen.contains("palette().text"));
    }

    @Test public void repoPopupOnEnableRealLink() throws Exception {
        String settings = read("src/main/java/neel/nex/player/SettingsActivity.java");
        assertTrue(settings.contains("showModulesRepoPopup()"));
        assertTrue(settings.contains("Official modules can be found in the official"));
        assertTrue(settings.contains("\"Visit repo\""));
        assertTrue(settings.contains("Intent.ACTION_VIEW"));
        assertTrue(settings.contains("https://github.com/BlankNameUser/NexPlayerModules"));
    }

    @Test public void nxOpenWithInstallerAndDisabledGate() throws Exception {
        String manifest = read("src/main/AndroidManifest.xml");
        assertTrue(manifest.contains(".NxInstallActivity"));
        assertTrue(manifest.contains("application/x-nx"));
        assertTrue(manifest.contains("application/octet-stream"));
        // Extension-carrying URIs match whatever MIME the manager
        // assigns; file:// must not declare host="*" (empty host).
        assertTrue(manifest.contains("android:pathPattern=\".*\\\\.nx\""));
        assertTrue(manifest.contains("android:mimeType=\"*/*\""));
        assertTrue(manifest.contains("android.intent.action.SEND"));
        assertFalse(manifest.contains("android:scheme=\"file\" android:host"));
        String act = read("src/main/java/neel/nex/player/NxInstallActivity.java");
        assertTrue(act.contains("modulesTabShown()"));
        assertTrue(act.contains("Enable the Modules tab"));
        assertTrue(act.contains("HomeActivity.class"));
        assertTrue(act.contains("ModuleLoader.install"));
        assertTrue(act.contains("Intent.EXTRA_STREAM"));
        assertTrue(act.contains("ModuleLoader.inspect"));
    }

    @Test public void bottomNavHiddenInsideModule() throws Exception {
        String nav = read("src/main/java/neel/nex/player/BottomNav.java");
        assertTrue(nav.contains("hideBarAnimated"));
        assertTrue(nav.contains("showBarAnimated"));
        assertTrue(nav.contains("barHiddenForModule"));
        String screen = read("src/main/java/neel/nex/player/ModuleScreenActivity.java");
        assertTrue(screen.contains("BottomNav.hideBarAnimated(this)"));
        String modules = read("src/main/java/neel/nex/player/ModulesActivity.java");
        assertTrue(modules.contains("BottomNav.showBarAnimated(this)"));
    }

    @Test public void settingsPillLabel() {
        assertEquals(null, ModuleCardView.settingsPillLabel(false, false));
        assertEquals("Features", ModuleCardView.settingsPillLabel(true, false));
        assertEquals("Settings", ModuleCardView.settingsPillLabel(false, true));
        assertEquals("Settings", ModuleCardView.settingsPillLabel(true, true));
    }
}
