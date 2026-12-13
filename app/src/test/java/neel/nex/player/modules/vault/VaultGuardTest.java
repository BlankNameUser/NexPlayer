package neel.nex.player.modules.vault;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Random;

import javax.crypto.spec.SecretKeySpec;

/** Vault guards: traversal-safe paths, conflict-safe restore,
 *  chunk math, OLD 1 MiB blob decrypt (5.0.7 format), new 4 MiB
 *  pipelined roundtrip, subtitle module gone, biometric-only,
 *  and the module boundary (vault code imports no main-player
 *  classes except host R + modules.host contract). */
public class VaultGuardTest {
    @Test public void sanitizeRelBlocksTraversal() {
        assertEquals("Movies/a.mkv", VaultStore.sanitizeRel("/Movies/../a.mkv"));
        assertEquals("a/b.mkv", VaultStore.sanitizeRel("a\\..\\b.mkv"));
        assertEquals("file", VaultStore.sanitizeRel("../.."));
        assertEquals("x.mkv", VaultStore.safeName("../../x.mkv"));
    }
    @Test public void uniqueFileAvoidsOverwrite() throws Exception {
        File dir = Files.createTempDirectory("vault-test").toFile();
        File dest = new File(dir, "movie.mkv");
        assertTrue(dest.createNewFile());
        assertEquals("movie (1).mkv", VaultStore.uniqueFile(dest).getName());
        assertTrue(new File(dir, "movie (1).mkv").createNewFile());
        assertEquals("movie (2).mkv", VaultStore.uniqueFile(dest).getName());
    }
    @Test public void chunkMath() {
        assertEquals(0, VaultCrypto.chunkCount(0, VaultCrypto.CHUNK));
        assertEquals(1, VaultCrypto.chunkCount(1, VaultCrypto.CHUNK));
        assertEquals(2, VaultCrypto.chunkCount(VaultCrypto.CHUNK + 1L, VaultCrypto.CHUNK));
        assertEquals(100 + 2L * (VaultCrypto.CHUNK + 16),
                VaultCrypto.cipherOffset(100, 2, VaultCrypto.CHUNK));
        assertEquals(4 * 1024 * 1024, VaultCrypto.CHUNK);
        assertEquals(1024 * 1024, VaultCrypto.LEGACY_CHUNK);
    }

    /** Build a blob exactly like 5.0.7 (1 MiB chunks) and prove
     *  the new code decrypts it whole and by range. */
    @Test public void oldFormatBlobStillDecrypts() throws Exception {
        byte[] plain = new byte[VaultCrypto.LEGACY_CHUNK + 12345];
        new Random(42).nextBytes(plain);
        File blob = writeBlob(plain, VaultCrypto.LEGACY_CHUNK);
        VaultCrypto.Header h;
        try (DataInputStream in = new DataInputStream(new FileInputStream(blob))) {
            h = VaultCrypto.parseHeader(in, testKey());
        }
        assertEquals(VaultCrypto.LEGACY_CHUNK, h.chunkSize);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        VaultPipeline.decryptAll(blob, h, out, null);
        assertArrayEquals(plain, out.toByteArray());
        ByteArrayOutputStream range = new ByteArrayOutputStream();
        VaultCrypto.decryptRange(blob, h, VaultCrypto.LEGACY_CHUNK - 10, 100, range);
        byte[] expect = new byte[100];
        System.arraycopy(plain, VaultCrypto.LEGACY_CHUNK - 10, expect, 0, 100);
        assertArrayEquals(expect, range.toByteArray());
    }

    /** New 4 MiB pipelined encrypt (>8 MiB = parallel path)
     *  roundtrips byte-exact and reports progress to 100%. */
    @Test public void pipelinedRoundtrip() throws Exception {
        byte[] plain = new byte[10 * 1024 * 1024 + 777];
        new Random(7).nextBytes(plain);
        final long[] lastDone = {0};
        File blob = Files.createTempFile("vault-new", ".bin").toFile();
        try (FileOutputStream out = new FileOutputStream(blob)) {
            VaultCrypto.encryptWithKey(new ByteArrayInputStream(plain), out,
                    plain.length, testKey(), new byte[60], new byte[8],
                    VaultCrypto.CHUNK,
                    (done, total, mbps) -> lastDone[0] = done);
        }
        assertEquals(plain.length, lastDone[0]);
        VaultCrypto.Header h;
        try (DataInputStream in = new DataInputStream(new FileInputStream(blob))) {
            h = VaultCrypto.parseHeader(in, testKey());
        }
        assertEquals(VaultCrypto.CHUNK, h.chunkSize);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        VaultPipeline.decryptAll(blob, h, out, null);
        assertArrayEquals(plain, out.toByteArray());
    }

    private static SecretKeySpec testKey() {
        byte[] k = new byte[32];
        new Random(1).nextBytes(k);
        return new SecretKeySpec(k, "AES");
    }
    private static File writeBlob(byte[] plain, int chunkSize) throws Exception {
        File blob = Files.createTempFile("vault-old", ".bin").toFile();
        try (FileOutputStream out = new FileOutputStream(blob)) {
            VaultCrypto.encryptWithKey(new ByteArrayInputStream(plain), out,
                    plain.length, testKey(), new byte[60], new byte[8],
                    chunkSize, null);
        }
        return blob;
    }

    @Test public void vaultNotInApkAndBiometricOnly() throws Exception {
        String main = "src/main/java/neel/nex/player/";
        assertFalse(new File(main + "modules/vault").exists());
        String vault = read("../modules-src/vault/java/neel/nex/player/"
                + "modules/vault/VaultScreen.java");
        assertTrue(vault.contains("authenticateBiometric"));
        assertFalse(vault.contains("DEVICE_CREDENTIAL"));
        assertTrue(vault.contains("FLAG_SECURE"));
        String bridge = read(main + "HostBridge.java");
        assertTrue(bridge.contains("BIOMETRIC_WEAK"));
        assertFalse(bridge.contains("DEVICE_CREDENTIAL"));
        String settings = read(main + "SettingsActivity.java");
        assertFalse(settings.contains("VaultStore"));
        assertFalse(settings.contains("restoreAllVault"));
    }

    /** Boundary: vault module imports only the modules.host
     *  contract — no main-player classes, no host R. Host reaches
     *  modules only via ModuleRegistry/NexModule. */
    @Test public void moduleBoundaryImports() throws Exception {
        File dir = new File("../modules-src/vault/java/neel/nex/player/modules/vault");
        File[] files = dir.listFiles((d, n) -> n.endsWith(".java"));
        assertTrue(files != null && files.length >= 6);
        for (File f : files) {
            for (String line : read(f.getPath()).split("\n")) {
                String s = line.trim();
                if (!s.startsWith("import neel.nex.player.")) continue;
                assertTrue(f.getName() + ": " + s,
                        s.startsWith("import neel.nex.player.modules.host."));
            }
        }
        String itemMenu = read("src/main/java/neel/nex/player/ItemMenu.java");
        assertTrue(itemMenu.contains("ModuleRegistry.itemMenuModule"));
        assertFalse(itemMenu.contains("VaultStore"));
        String entry = read("../modules-src/vault/java/neel/nex/player/"
                + "modules/vault/VaultModule.java");
        assertTrue(entry.contains("implements NexModule"));
        assertTrue(entry.contains("removalPrompt"));
        assertTrue(entry.contains("onRemove"));
    }

    private static String read(String path) throws Exception {
        return new String(Files.readAllBytes(new File(path).toPath()),
                StandardCharsets.UTF_8);
    }
}
