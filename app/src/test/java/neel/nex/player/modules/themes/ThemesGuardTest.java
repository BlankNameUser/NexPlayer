package neel.nex.player.modules.themes;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NxPackage;

/** Themes guards: Akatsuki spec/assets, signed .nx assets verify
 *  and tamper is refused, module boundary (themes code imports
 *  only the contract), delete-restore wiring in host + module. */
public class ThemesGuardTest {
    @Test public void akatsukiSpec() {
        ModuleHost.ThemeSpec spec = AkatsukiTheme.spec();
        assertEquals("akatsuki", spec.themeId);
        assertEquals("wallpaper.jpg", spec.wallpaperAsset);
        assertEquals("cloud.png", spec.accentAsset);
        assertEquals(0xFFC1272D, spec.palette.accent);
        assertEquals(0xFFF5E9DC, spec.palette.text);
        // 5.0.16 maker choices: blur mode/intensity, shuriken
        // refresh + launcher slot, cloud Modules/Home tabs, shuriken Settings.
        assertEquals(ModuleHost.ThemeSpec.MODE_BLUR, spec.mode);
        assertEquals(65, spec.blurIntensity);
        assertEquals("shuriken.png", spec.refreshIconAsset);
        assertEquals("cloud.png", spec.navModulesIconAsset);
        assertEquals("", spec.navHomeIconAsset);
        assertEquals("", spec.navVideosIconAsset);
        assertEquals("", spec.navNetworkIconAsset);
        assertEquals("shuriken.png", spec.navSettingsIconAsset);
        assertEquals(ModuleHost.ThemeSpec.LAUNCHER_DEFAULT,
                spec.launcherAlias);
    }

    private static byte[] buildNxWithAssets(byte[] wallpaper) throws Exception {
        return buildNxWithAssets(wallpaper, wallpaper);
    }

    private static byte[] buildNxWithAssets(byte[] signed, byte[] packaged)
            throws Exception {
        KeyPair kp = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        String manifest = "{\"id\":\"neel.nex.themes\",\"name\":\"Themes\","
                + "\"version\":\"1.0.0\",\"versionCode\":1,\"contract\":1,"
                + "\"entry\":\"neel.nex.player.modules.themes.ThemesModule\","
                + "\"author\":\"NexPlayer\",\"description\":\"d\","
                + "\"permissions\":[\"theme\"]}";
        byte[] m = manifest.getBytes(StandardCharsets.UTF_8);
        byte[] dex = neel.nex.player.modules.host.NxPackageTest.validDex(200);
        byte[] cloud = {1, 2, 3};
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(kp.getPrivate());
        s.update(m); s.update(dex); s.update(cloud); s.update(signed);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            put(zip, "manifest.json", m);
            put(zip, "classes.dex", dex);
            put(zip, "assets/cloud.png", cloud);
            put(zip, "assets/wallpaper.jpg", packaged);
            put(zip, "publickey.der", kp.getPublic().getEncoded());
            put(zip, "signature.bin", s.sign());
        }
        return out.toByteArray();
    }

    private static void put(ZipOutputStream zip, String name, byte[] data)
            throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(data);
        zip.closeEntry();
    }

    @Test public void signedAssetsVerify() throws Exception {
        NxPackage.Parsed p = NxPackage.parseAndVerify(
                buildNxWithAssets(new byte[]{9, 8, 7, 6}));
        assertEquals(2, p.assets.size());
        assertEquals(4, p.assets.get("wallpaper.jpg").length);
        NxPackage.checkContract(p.manifest);
    }

    @Test public void tamperedAssetRefused() throws Exception {
        // Signed over {9,8,7,6}, packaged with different bytes.
        byte[] tampered = buildNxWithAssets(new byte[]{9, 8, 7, 6},
                new byte[]{1, 8, 7, 6});
        try {
            NxPackage.parseAndVerify(tampered);
            fail("tampered asset must be refused");
        } catch (Exception expected) {}
    }

    @Test public void boundaryAndDeleteRestore() throws Exception {
        String base = "modules-src/themes/java/neel/nex/player/modules/themes/";
        File dir = new File(base);
        if (!dir.isDirectory()) dir = new File("../" + base);
        assertTrue("themes source dir", dir.isDirectory());
        File[] files = dir.listFiles((d, n) -> n.endsWith(".java"));
        assertTrue(files != null && files.length >= 3);
        for (File f : files) {
            String src = new String(Files.readAllBytes(f.toPath()),
                    StandardCharsets.UTF_8);
            assertFalse(f.getName() + " imports main-player class",
                    src.contains("import neel.nex.player.")
                            && !src.contains("import neel.nex.player.modules."));
            for (String line : src.split("\n")) {
                if (line.startsWith("import neel.nex.player."))
                    assertTrue(line, line.startsWith(
                            "import neel.nex.player.modules."));
            }
        }
        String module = read(dir, "ThemesModule.java");
        assertTrue(module.contains("clearModuleTheme"));
        String host = readHost("ModuleLoader.java");
        assertTrue(host.contains("ThemeEngine.clear(c, loaded.manifest.id)"));
        String themed = readHost("ThemedActivity.java");
        assertTrue(themed.contains("ThemeEngine.decorate(this)"));
        assertTrue(themed.contains("ThemeEngine.clear(this, null)"));
    }

    private static String read(File dir, String name) throws Exception {
        return new String(Files.readAllBytes(new File(dir, name).toPath()),
                StandardCharsets.UTF_8);
    }

    private static String readHost(String name) throws Exception {
        File f = new File("app/src/main/java/neel/nex/player/" + name);
        if (!f.isFile()) f = new File("src/main/java/neel/nex/player/" + name);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test public void launcherAliasesAndRestoreWiring() throws Exception {
        String manifest = readHostFile("src/main/AndroidManifest.xml",
                "app/src/main/AndroidManifest.xml");
        // Exactly the three generic alias slots, default enabled,
        // themed slots disabled until a theme choices them.
        assertTrue(manifest.contains(".LauncherDefault"));
        assertTrue(manifest.contains(".LauncherShuriken"));
        assertTrue(manifest.contains(".LauncherCloud"));
        assertTrue(manifest.contains("@mipmap/ic_launcher_shuriken"));
        assertTrue(manifest.contains("@mipmap/ic_launcher_cloud"));
        assertEquals(3, manifest.split("<activity-alias").length - 1);
        // Remove/delete restores default launcher; apply choices
        // the maker's slot; startup reconciles after updates.
        String engine = readHost("ThemeEngine.java");
        assertTrue(engine.contains(
                "ThemeLauncher.set(c, spec.launcherAlias)"));
        assertTrue(engine.contains("LAUNCHER_DEFAULT"));
        String app = readHost("NexPlayerApp.java");
        assertTrue(app.contains("ThemeLauncher.reconcile(this)"));
        String loader = readHost("ModuleLoader.java");
        assertTrue(loader.contains("ThemeEngine.clear(c, loaded.manifest.id)"));
        // Host controls refresh + nav icon slots.
        String decor = readHost("ThemeDecor.java");
        assertTrue(decor.contains("ThemeIcons.applyRefresh(a, act)"));
        assertTrue(decor.contains("installBlurLayer"));
        // 5.0.17 device evidence: full-screen roots transparent
        // (never frosted over wallpaper), light blur scrim,
        // launcher reconcile on themed screens.
        assertTrue(decor.contains("isFullScreen(v)"));
        // 5.0.21 device evidence: header frosted edge-to-edge
        // (asymmetric clipped corners vs 12dp-inset cards) and
        // the empty toolbar row frosted into a thin strip.
        assertTrue(decor.contains("symmetricHeader(v, act)"));
        assertTrue(decor.contains("R.id.toolbarRow"));
        assertTrue(decor.contains("m.leftMargin = side"));
        assertTrue(decor.contains("m.rightMargin = side"));
        String settings = readHost("SettingsActivity.java");
        assertTrue(settings.contains(
                "https://github.com/BlankNameUser/NexPlayerModules"));
        assertTrue(!settings.contains("Visit repo (coming soon)"));
        assertTrue(decor.contains("ThemeBlur.scrimAlphas"));
        String engine2 = readHost("ThemeEngine.java");
        assertTrue(engine2.contains("ThemeLauncher.reconcile(a)"));
        String nav = readHost("BottomNav.java");
        assertTrue(nav.contains("ThemeIcons.NAV_SLOTS[t]"));
    }

    private static String readHostFile(String a, String b) throws Exception {
        File f = new File(a);
        if (!f.isFile()) f = new File(b);
        return new String(Files.readAllBytes(f.toPath()),
                StandardCharsets.UTF_8);
    }
}
