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


    /** 5.3.1 Modules UI mechanism: rows not cards, uniform
     *  soft-accent glyph tile, theme tokens only, no banner/blur/
     *  per-module colour/pills on the list; Delete and the Open
     *  button live inside the detail page only. */
    @Test public void moduleRowsNotCardsDeleteInsideDetail() throws Exception {
        String row = read("src/main/java/neel/nex/player/ModuleRowView.java");
        String detail = read("src/main/java/neel/nex/player/ModuleDetailView.java");
        String modules = read("src/main/java/neel/nex/player/ModulesActivity.java");
        // Row: tile + name + one-line description + version + chevron.
        assertTrue(row.contains("R.attr.nexAccentSoft"));
        assertTrue(row.contains("R.attr.nexAccentInk"));
        assertTrue(row.contains("R.drawable.ic_chevron_right"));
        assertTrue(row.contains("actions.detail(l)"));
        // No banner artwork, blur, per-module accent or pills.
        assertFalse(row.contains("l.banner"));
        assertFalse(row.contains("RenderEffect"));
        assertFalse(row.contains("manifest.accent"));
        assertFalse(row.contains("Color.parseColor"));
        assertFalse(row.contains("pill(ctx"));
        assertFalse(row.contains("actions.delete"));
        // No hardcoded colours at all in row/detail (tokens only,
        // delete red is the fixed nex_red resource).
        assertFalse(row.contains("0xFF"));
        assertFalse(detail.contains("0xFF"));
        assertTrue(detail.contains("R.color.nex_red"));
        // Detail: one primary Open button, real feature switches,
        // Delete inside.
        assertTrue(detail.contains("\"Open \" + l.manifest.name"));
        assertTrue(detail.contains("R.drawable.btn_primary"));
        assertTrue(detail.contains("ModuleFeatureStore.set"));
        assertTrue(detail.contains("\"Delete module\""));
        assertTrue(detail.contains("actions.delete(l)"));
        // List wires rows to detail; back returns to list.
        assertTrue(modules.contains("ModuleRowView.build"));
        assertTrue(modules.contains("ModuleDetailView.build"));
        assertTrue(modules.contains("onBackPressed"));
        assertFalse(modules.contains("ModuleCardView"));
    }

    @Test public void moduleIconsLiveInNxHostKeepsGenericOnly() throws Exception {
        // 5.3.3 (Neel's rule): tile icons live in each .nx as the
        // signed icon.png alpha mask; the host only loads it and
        // tints nexAccentInk. The host ships NO per-module icons —
        // only the generic fallback for a missing/bad icon.
        String row = read("src/main/java/neel/nex/player/ModuleRowView.java");
        assertTrue(row.contains("moduleIcon(l.icon)"));
        assertTrue(row.contains("R.drawable.ic_module_generic"));
        assertTrue(row.contains("setColorFilter(Themes.color(ctx, R.attr.nexAccentInk))"));
        assertTrue(row.contains("R.attr.nexAccentSoft"));
        // No per-module glyph mapping or host assets left.
        assertFalse(row.contains("glyphFor"));
        for (String name : new String[]{"abrepeat","cast","dlna","mediainfo",
                "playercontrols","playertheme","skipintro","smbserver",
                "subtitles","themes","updates","vault"}) {
            assertFalse(name, row.contains("ic_module_" + name));
            String rel = "src/main/res/drawable-xxxhdpi/ic_module_" + name + ".png";
            for (String c : new String[]{rel, "app/" + rel})
                assertFalse("host still ships " + rel, new File(c).isFile());
        }
        // Generic fallback: 96x96 white alpha mask (24dp at xxxhdpi).
        String rel = "src/main/res/drawable-xxxhdpi/ic_module_generic.png";
        File f = null;
        for (String c : new String[]{rel, "app/" + rel}) {
            if (new File(c).isFile()) { f = new File(c); break; }
        }
        assertTrue("missing " + rel, f != null);
        byte[] png = Files.readAllBytes(f.toPath());
        int w = ((png[16]&0xFF)<<24)|((png[17]&0xFF)<<16)|((png[18]&0xFF)<<8)|(png[19]&0xFF);
        int h = ((png[20]&0xFF)<<24)|((png[21]&0xFF)<<16)|((png[22]&0xFF)<<8)|(png[23]&0xFF);
        assertEquals("generic width", 96, w);
        assertEquals("generic height", 96, h);
        // icon.png is part of the signed package, validated on load.
        String pkg = read("src/main/java/neel/nex/player/modules/host/NxPackage.java");
        assertTrue(pkg.contains("\"icon.png\""));
        assertTrue(pkg.contains("validatePng(icon"));
        // Pack scripts: no rainbow accent in official manifests.
        for (String script : new String[]{"abrepeat","dlna","mediainfo",
                "nexplayertheme","playercontrols","skipintro","subtitles",
                "updates","vault"}) {
            String sh = read("../tools/pack-" + script + "-nx.sh");
            assertFalse(script + " accent", sh.contains("\"accent\""));
            assertFalse(script + " old user", sh.contains("BlankNameUser"));
        }
    }

    @Test public void modulesPagePlainRowsHonestInstall() throws Exception {
        // 5.3.3: plain rows on nexBg + hairlines (no card surface,
        // accent-soft only on the tile), short one-liners that
        // finish, honest Install-from-file label, Visit repo kept.
        String row = read("src/main/java/neel/nex/player/ModuleRowView.java");
        assertFalse(row.contains("R.drawable.row_bg"));
        assertFalse(row.contains("R.attr.nexCard"));
        for (String line : new String[]{
                "Loop part of a video exactly",
                "DLNA servers on your Wi-Fi",
                "Quality and codecs in Details",
                "Chromecast / built-in TV cast",
                "Build your own theme",
                "Brightness, volume and lock",
                "Skip intros and credits",
                "Online subtitle search",
                "Daily check, one-tap install",
                "Biometric encrypted files"}) {
            assertTrue(line, row.contains(line));
            assertTrue(line + " too long", line.length() <= 30);
        }
        String layout = read("src/main/res/layout/activity_modules.xml");
        assertTrue(layout.contains("@+id/moduleAdd"));
        assertTrue(layout.contains("@+id/moduleVisitRepo"));
        assertFalse(layout.contains("Browse"));
        String strings = read("src/main/res/values/strings_modules.xml");
        assertTrue(strings.contains(">Install module<"));
        assertTrue(strings.contains("Install module from a .nx file"));
        assertTrue(strings.contains(">Visit repo<"));
        String modules = read("src/main/java/neel/nex/player/ModulesActivity.java");
        assertTrue(modules.contains("hairline()"));
        assertTrue(modules.contains("R.attr.nexDivider"));
        assertTrue(modules.contains("https://github.com/OverhaulxNeel/NexPlayerModules"));
        assertTrue(modules.contains("pickModule()"));
    }

    @Test public void smbLoginSlotGatedByPermission() throws Exception {
        // 5.3.3 contract addition for Cast: saved SMB login only
        // with the declared "smb-login" permission; item actions
        // and player events stay login-free.
        String host = read("src/main/java/neel/nex/player/modules/host/ModuleHost.java");
        assertTrue(host.contains("SmbLogin smbLogin(Context context, String host)"));
        assertTrue(host.contains("\"smb-login\""));
        String bridge = read("src/main/java/neel/nex/player/HostBridge.java");
        assertTrue(bridge.contains("!permissions.contains(\"smb-login\")"));
        assertTrue(bridge.contains("new Prefs(context).credsFor(host)"));
        String item = read("src/main/java/neel/nex/player/modules/host/NexModuleItemActions.java");
        assertTrue(item.contains("with no login"));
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
        String card = read("src/main/java/neel/nex/player/ModuleRowView.java");
        assertFalse(card.contains("0xFFEA9897"));
        // Module source carries Dimm palette + artwork, packed to .nx.
        String screen = read("../modules-src/vault/java/neel/nex/player/"
                + "modules/vault/VaultScreen.java");
        assertTrue(screen.contains("0xFFEA9897"));
        assertTrue(screen.contains("0xFFF4EFE8"));
        assertTrue(screen.contains("0xFFBD6868"));
        assertTrue(screen.contains("0xFF403A35"));
        String pack = read("../tools/pack-vault-nx.sh");
        assertTrue(pack.contains("\"version\": \"1.0.6\""));
        assertTrue(pack.contains("vault-1.0.6.nx"));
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
        assertTrue(settings.contains("https://github.com/OverhaulxNeel/NexPlayerModules"));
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
        assertTrue(screen.contains("BottomNav.attachHidden(this)"));
        String modules = read("src/main/java/neel/nex/player/ModulesActivity.java");
        assertTrue(modules.contains("BottomNav.showBarAnimated(this)"));
    }

}
