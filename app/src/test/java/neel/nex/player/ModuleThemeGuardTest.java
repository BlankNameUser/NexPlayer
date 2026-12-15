package neel.nex.player;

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

import neel.nex.player.modules.host.NxPackage;

/** Module-theme guards salvaged from the removed preloaded-theme
 *  module: signed assets/ entries verify and tamper is refused,
 *  header decor stays symmetric, exactly one launcher alias
 *  exists (themes cannot change the drawer icon), and the
 *  abandoned module sources stay gone. Actual modules are
 *  Private Vault and the neutral NexPlayer Theme builder. */
public class ModuleThemeGuardTest {
    private static byte[] buildNxWithAssets(byte[] signed, byte[] packaged)
            throws Exception {
        KeyPair kp = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        String manifest = "{\"id\":\"neel.nex.example\",\"name\":\"Example\","
                + "\"version\":\"1.0.0\",\"versionCode\":1,\"contract\":1,"
                + "\"entry\":\"neel.nex.player.modules.example.ExampleModule\","
                + "\"author\":\"NexPlayer\",\"description\":\"d\","
                + "\"permissions\":[\"theme\"]}";
        byte[] m = manifest.getBytes(StandardCharsets.UTF_8);
        byte[] dex = new byte[200];
        byte[] accent = {1, 2, 3};
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(kp.getPrivate());
        s.update(m); s.update(dex); s.update(accent); s.update(signed);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            put(zip, "manifest.json", m);
            put(zip, "classes.dex", dex);
            put(zip, "assets/accent.png", accent);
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
        byte[] wp = {9, 8, 7, 6};
        NxPackage.Parsed p = NxPackage.parseAndVerify(
                buildNxWithAssets(wp, wp));
        assertEquals(2, p.assets.size());
        assertEquals(4, p.assets.get("wallpaper.jpg").length);
        NxPackage.checkContract(p.manifest);
    }

    @Test public void tamperedAssetRefused() throws Exception {
        byte[] tampered = buildNxWithAssets(
                new byte[]{9, 8, 7, 6}, new byte[]{1, 8, 7, 6});
        try {
            NxPackage.parseAndVerify(tampered);
            fail("tampered asset must be refused");
        } catch (Exception expected) {}
    }

    private static String read(String... paths) throws Exception {
        for (String path : paths) {
            File f = new File(path);
            if (f.isFile()) return new String(Files.readAllBytes(f.toPath()),
                    StandardCharsets.UTF_8);
        }
        throw new AssertionError("missing " + paths[0]);
    }

    private static File dir(String... paths) {
        for (String path : paths) {
            File f = new File(path);
            if (f.isDirectory()) return f;
        }
        return new File(paths[0]);
    }

    @Test public void headerSymmetricAndSingleLauncherAlias()
            throws Exception {
        String decor = read(
                "app/src/main/java/neel/nex/player/ThemeDecor.java",
                "src/main/java/neel/nex/player/ThemeDecor.java");
        assertTrue(decor.contains("isFullScreen(v)"));
        assertTrue(decor.contains("symmetricHeader(v, act)"));
        assertTrue(decor.contains("R.id.toolbarRow"));
        assertTrue(decor.contains("m.leftMargin = side"));
        assertTrue(decor.contains("m.rightMargin = side"));
        assertTrue(decor.contains("ThemeBlur.scrimAlphas"));
        assertTrue(decor.contains("ThemeIcons.applyRefresh(a, act)"));
        String manifest = read("app/src/main/AndroidManifest.xml",
                "src/main/AndroidManifest.xml");
        assertTrue(manifest.contains(".LauncherDefault"));
        assertEquals(1, manifest.split("<activity-alias").length - 1);
        String settings = read(
                "app/src/main/java/neel/nex/player/SettingsActivity.java",
                "src/main/java/neel/nex/player/SettingsActivity.java");
        assertTrue(settings.contains(
                "https://github.com/BlankNameUser/NexPlayerModules"));
        assertFalse(settings.contains("Visit repo (coming soon)"));
        String loader = read(
                "app/src/main/java/neel/nex/player/ModuleLoader.java",
                "src/main/java/neel/nex/player/ModuleLoader.java");
        assertTrue(loader.contains("ThemeEngine.clear(c, loaded.manifest.id)"));
    }

    @Test public void onlyActualModuleSourcesExist() {
        File modules = dir("modules-src", "../modules-src");
        assertTrue(new File(modules, "vault").isDirectory());
        assertTrue(new File(modules, "nexplayertheme").isDirectory());
        assertFalse(new File(modules, "smbserver").exists());
        assertFalse(new File(modules, "themes").exists());
        File tools = dir("tools", "../tools");
        assertTrue(new File(tools, "pack-vault-nx.sh").isFile());
        assertTrue(new File(tools, "pack-nexplayertheme-nx.sh").isFile());
        assertFalse(new File(tools, "pack-smbserver-nx.sh").exists());
        assertFalse(new File(tools, "pack-themes-nx.sh").exists());
    }
}
