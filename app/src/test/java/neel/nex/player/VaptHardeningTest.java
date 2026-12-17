package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** VAPT hardening guards: build/manifest lock-down, backup exclusions.
 *  (Subtitle download caps moved with the code to the subtitles module.) */
public class VaptHardeningTest {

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

    @Test public void manifestLockedDown() throws Exception {
        String m = read("src/main/AndroidManifest.xml");
        assertTrue(m.contains("android:allowBackup=\"false\""));
        assertTrue(m.contains("android:usesCleartextTraffic=\"false\""));
        assertTrue(m.contains("android:networkSecurityConfig=\"@xml/network_security_config\""));
        String nsc = read("src/main/res/xml/network_security_config.xml");
        assertTrue(nsc.contains("cleartextTrafficPermitted=\"false\""));
        assertTrue("release must not trust user CAs", !nsc.contains("src=\"user\""));
    }

    @Test public void releaseIsMinifiedAndNotDebuggable() throws Exception {
        String g = read("build.gradle");
        int rel = g.indexOf("release {", g.indexOf("buildTypes"));
        String block = g.substring(rel, g.indexOf("}", rel));
        assertTrue(block.contains("debuggable false"));
        assertTrue(block.contains("minifyEnabled true"));
        assertTrue(block.contains("shrinkResources true"));
    }

    @Test public void subtitleModuleExcludedFromBackup() throws Exception {
        assertTrue(read("src/main/res/xml/backup_rules.xml").contains("subtitle_module.xml"));
        String dx = read("src/main/res/xml/data_extraction_rules.xml");
        assertEquals(2, dx.split("subtitle_module.xml", -1).length - 1);
    }

    @Test public void credentialWindowsGuarded() throws Exception {
        for (String f : new String[]{"SmbSetupActivity", "ModulesActivity", "FileOps",
                "BrowserAutoplayChunk"}) {
            assertTrue(f, read("src/main/java/neel/nex/player/" + f + ".java")
                    .contains("SecUtil.guardSensitiveWindow("));
        }
    }
}
