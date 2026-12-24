package neel.nex.player.modules.dlna;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;

/** DLNA module guards: contract-only imports, no Java networking (all
 *  traffic goes through the host's libVLC calls), small files, and the
 *  pack script's manifest. */
public class DlnaGuardTest {
    static File srcDir() {
        String base = "modules-src/dlna/java/neel/nex/player/modules/dlna/";
        File dir = new File(base);
        if (!dir.isDirectory()) dir = new File("../" + base);
        assertTrue("dlna source dir", dir.isDirectory());
        return dir;
    }

    static File repoFile(String rel) {
        File f = new File(rel);
        return f.exists() ? f : new File("../" + rel);
    }

    static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    static File[] sources() {
        File[] fs = srcDir().listFiles((d, n) -> n.endsWith(".java"));
        assertTrue(fs != null && fs.length >= 3);
        return fs;
    }

    @Test public void contractOnlyImports() throws Exception {
        int contract = 0;
        for (File f : sources()) {
            for (String line : read(f).split("\n")) {
                if (line.startsWith("import neel.nex.player.")) {
                    assertTrue(f.getName() + ": " + line,
                            line.startsWith("import neel.nex.player.modules.host."));
                    contract++;
                }
            }
        }
        assertTrue(contract >= 1);
    }

    @Test public void noJavaHttp() throws Exception {
        for (File f : sources()) {
            String s = read(f);
            for (String bad : new String[]{"HttpURLConnection", "openConnection", "java.net.Socket",
                    "DatagramSocket", "MulticastSocket", "okhttp", "java.net.URL;", "new URL("}) {
                assertFalse(f.getName() + " uses " + bad, s.contains(bad));
            }
        }
    }

    @Test public void filesUnderChunkLimit() throws Exception {
        for (File f : sources()) {
            int lines = read(f).split("\n", -1).length;
            assertTrue(f.getName() + " has " + lines + " lines", lines < 599);
        }
    }

    @Test public void packScriptManifest() throws Exception {
        String sh = read(repoFile("tools/pack-dlna-nx.sh"));
        for (String want : new String[]{"\"id\": \"neel.nex.dlna\"", "\"version\": \"1.0.2\"",
                "\"minHost\": 79", "\"signing\": 2", "\"permissions\": [\"lan-media\"]",
                "{\"id\": \"servers\", \"name\": \"DLNA servers in Network\", \"default\": true}",
                "neel.nex.player.modules.dlna.DlnaModule", "--v2", "11-dlna", "dlna-1.0.2.nx",
                "DLNA media servers on your Wi-Fi, right in Network: Jellyfin, Plex, a NAS, a TV or a PC. Browse and play them like any folder."}) {
            assertTrue("pack script missing " + want, sh.contains(want));
        }
        assertTrue(repoFile("modules-src/dlna/make_art.py").exists());
    }
}
