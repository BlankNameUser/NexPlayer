package neel.nex.player;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** VAPT hardening guards: subtitle download size caps (zip bomb),
 *  build/manifest lock-down, backup exclusions. */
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

    private static byte[] zip(String name, byte[] content, int extraEntries) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bo)) {
            for (int i = 0; i < extraEntries; i++) {
                z.putNextEntry(new ZipEntry("junk" + i + ".txt"));
                z.write(1);
                z.closeEntry();
            }
            z.putNextEntry(new ZipEntry(name));
            z.write(content);
            z.closeEntry();
        }
        return bo.toByteArray();
    }

    @Test public void unzipReturnsSubtitleBytes() throws Exception {
        byte[] srt = "1\n00:00:01,000 --> 00:00:02,000\nHi\n".getBytes(StandardCharsets.UTF_8);
        assertArrayEquals(srt, SubtitleModuleApi.unzipFirstSubtitle(zip("../../evil.srt", srt, 0)));
    }

    @Test public void zipBombIsRefused() throws Exception {
        byte[] big = new byte[SubtitleModuleApi.MAX_SUBTITLE_BYTES + 1];
        try {
            SubtitleModuleApi.unzipFirstSubtitle(zip("a.srt", big, 0));
            fail("oversized entry accepted");
        } catch (SubtitleModuleApi.ApiException e) {
            assertTrue(e.getMessage().contains("too large"));
        }
    }

    @Test public void tooManyEntriesRefused() throws Exception {
        try {
            SubtitleModuleApi.unzipFirstSubtitle(zip("a.srt", new byte[]{1},
                    SubtitleModuleApi.MAX_ZIP_ENTRIES + 1));
            fail("archive with too many entries accepted");
        } catch (SubtitleModuleApi.ApiException e) {
            assertTrue(e.getMessage().contains("too many"));
        }
    }

    @Test public void readCappedStopsAtLimit() throws Exception {
        assertEquals(5, SubtitleModuleApi.readCapped(new ByteArrayInputStream(new byte[5]), 5).length);
        try {
            SubtitleModuleApi.readCapped(new ByteArrayInputStream(new byte[6]), 5);
            fail("over-limit stream accepted");
        } catch (SubtitleModuleApi.ApiException expected) { }
    }

    @Test public void downloadLinkMustBeHttps() throws Exception {
        String api = read("src/main/java/neel/nex/player/SubtitleModuleApi.java");
        assertTrue(api.contains("\"https\".equalsIgnoreCase(url.getProtocol())"));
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
