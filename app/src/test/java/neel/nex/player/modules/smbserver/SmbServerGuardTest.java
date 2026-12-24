package neel.nex.player.modules.smbserver;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Guards: module boundary (smbserver code imports only the host
 *  contract), additive contract v1 (no bump, Vault compat),
 *  manifest (service only, no new permissions, no multicast
 *  lock), backup exclusion, read-only default, sealed creds,
 *  chunk sizes, and the pack script. */
public class SmbServerGuardTest {
    private static String read(String path) throws Exception {
        return new String(Files.readAllBytes(new File(path).toPath()),
                StandardCharsets.UTF_8);
    }

    @Test public void moduleBoundaryImports() throws Exception {
        File dir = new File("../modules-src/smbserver/java/neel/nex/player"
                + "/modules/smbserver");
        File[] files = dir.listFiles((d, n) -> n.endsWith(".java"));
        assertTrue(files != null && files.length >= 10);
        for (File f : files) {
            for (String line : read(f.getPath()).split("\n")) {
                String s = line.trim();
                if (!s.startsWith("import neel.nex.player.")) continue;
                assertTrue(f.getName() + ": " + s,
                        s.startsWith("import neel.nex.player.modules.host."));
            }
            // Chunked files, no GOD files.
            int lines = read(f.getPath()).split("\n").length;
            assertTrue(f.getName() + " has " + lines + " lines", lines < 599);
        }
        assertFalse(new File("src/main/java/neel/nex/player/modules/smbserver")
                .exists());
    }

    @Test public void contractAdditiveV1VaultCompat() throws Exception {
        String host = read("src/main/java/neel/nex/player/modules/host"
                + "/ModuleHost.java");
        assertTrue(host.contains("int CONTRACT_VERSION = 1;"));
        assertTrue(host.contains("startModuleService"));
        assertTrue(host.contains("updateModuleService"));
        assertTrue(host.contains("stopModuleService"));
        assertTrue(host.contains("isModuleServiceRunning"));
        assertTrue(host.contains("pickFolder"));
        assertTrue(host.contains("networkState"));
        assertTrue(host.contains("final class NetworkState"));
        // Vault entry still implements only NexModule (unchanged).
        String nex = read("src/main/java/neel/nex/player/modules/host"
                + "/NexModule.java");
        assertFalse(nex.contains("startModuleService"));
        String bridge = read("src/main/java/neel/nex/player/HostBridge.java");
        assertTrue(bridge.contains("public HostBridge(String moduleId)"));
        assertTrue(bridge.contains("EXTRA_PICK_LOCAL_ONLY"));
        String loader = read("src/main/java/neel/nex/player/ModuleLoader.java");
        // Per-module bridge bound to the id (5.1 also passes the
        // manifest permissions).
        assertTrue(loader.contains("new HostBridge(p.manifest.id"));
        assertTrue(loader.contains("forceStop(loaded.manifest.id, \"delete\")"));
    }

    @Test public void manifestServiceOnlyNoNewPermissions() throws Exception {
        String manifest = read("src/main/AndroidManifest.xml");
        assertTrue(manifest.contains(".ModuleForegroundService"));
        assertTrue(manifest.contains("foregroundServiceType=\"dataSync\""));
        // CHANGE_WIFI_MULTICAST_STATE is Cast's (5.4.7 libVLC
        // renderer discovery holds a MulticastLock), not
        // smbserver's; the set below is exact, nothing else.
        String[] expected = {"INTERNET", "USE_BIOMETRIC", "ACCESS_NETWORK_STATE",
                "ACCESS_WIFI_STATE", "CHANGE_WIFI_MULTICAST_STATE",
                "WAKE_LOCK", "READ_EXTERNAL_STORAGE",
                "READ_MEDIA_VIDEO", "READ_MEDIA_AUDIO", "MANAGE_EXTERNAL_STORAGE",
                "POST_NOTIFICATIONS", "REQUEST_INSTALL_PACKAGES",
                "WRITE_EXTERNAL_STORAGE", "FOREGROUND_SERVICE\"",
                "FOREGROUND_SERVICE_MEDIA_PLAYBACK",
                "FOREGROUND_SERVICE_DATA_SYNC"};
        for (String p : expected)
            assertTrue(p, manifest.contains("android.permission." + p));
        int count = manifest.split("uses-permission").length - 1;
        assertEquals(expected.length, count);
    }

    @Test public void backupExcludesSmbServerData() throws Exception {
        assertTrue(read("src/main/res/xml/backup_rules.xml")
                .contains("path=\"smbserver/\""));
        String extraction = read("src/main/res/xml/data_extraction_rules.xml");
        assertEquals(2, extraction.split("path=\"smbserver/\"").length - 1);
    }

    @Test public void readOnlyDefaultSealedCredsAndDeleteWipe()
            throws Exception {
        String settings = read("../modules-src/smbserver/java/neel/nex/player"
                + "/modules/smbserver/SmbSettings.java");
        assertTrue(settings.contains("boolean readOnly = true"));
        assertTrue(settings.contains("nex_smbserver_settings"));
        assertTrue(settings.contains("AES/GCM/NoPadding"));
        assertTrue(settings.contains("deleteEntry(KEY_ALIAS)"));
        String module = read("../modules-src/smbserver/java/neel/nex/player"
                + "/modules/smbserver/SmbServerModule.java");
        assertTrue(module.contains("PORT = 1445"));
        assertTrue(module.contains("new SmbSettings(activity).wipe()"));
        assertTrue(module.contains("shared folder"));
    }

    @Test public void packScriptAndArtwork() throws Exception {
        String pack = read("../tools/pack-smbserver-nx.sh");
        assertTrue(pack.contains("smb-server-1.0.1.nx"));
        assertTrue(pack.contains("\"contract\": 1"));
        assertTrue(pack.contains("modules-src/smbserver/assets/icon.png"));
        assertTrue(pack.contains("modules-src/smbserver/assets/banner.png"));
        assertTrue(pack.contains("vault-signing-private.pem"));
        assertTrue(new File("../modules-src/smbserver/assets/icon.png").isFile());
        assertTrue(new File("../modules-src/smbserver/assets/banner.png").isFile());
    }

    @Test public void hostVersionBumped() throws Exception {
        String gradle = read("build.gradle");
        // At least the 5.0.21 SMB-server host (76); later hosts only
        // go up (5.1.0 = 77).
        java.util.regex.Matcher vc = java.util.regex.Pattern
                .compile("versionCode (\\d+)").matcher(gradle);
        assertTrue(vc.find());
        assertTrue(Integer.parseInt(vc.group(1)) >= 76);
        assertTrue(gradle.contains("../modules-src/smbserver/java"));
    }
}
