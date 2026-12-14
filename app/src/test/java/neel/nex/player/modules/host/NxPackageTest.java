package neel.nex.player.modules.host;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.Adler32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** .nx package guards: valid signature verifies, tampered dex or
 *  manifest refused, wrong contract refused, junk refused. */
public class NxPackageTest {
    private static byte[] buildNx(int contract, byte[] dex) throws Exception {
        KeyPair kp = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        String manifest = "{\"id\":\"test.mod\",\"name\":\"Test\","
                + "\"version\":\"1.0\",\"versionCode\":1,"
                + "\"contract\":" + contract + ","
                + "\"entry\":\"test.mod.Entry\",\"author\":\"Tester\","
                + "\"description\":\"d\",\"permissions\":[\"biometric\"]}";
        byte[] m = manifest.getBytes(StandardCharsets.UTF_8);
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(kp.getPrivate());
        s.update(m);
        s.update(dex);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            put(zip, "manifest.json", m);
            put(zip, "classes.dex", dex);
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

    private static byte[] fakeDex() {
        return validDex(256);
    }

    /** Smallest header the verifier accepts: magic, file_size and
     *  Adler-32 checksum. Shared with other module tests. */
    public static byte[] validDex(int size) {
        byte[] dex = new byte[size];
        byte[] magic = {'d', 'e', 'x', '\n', '0', '3', '5', 0};
        System.arraycopy(magic, 0, dex, 0, magic.length);
        for (int i = 112; i < size; i++) dex[i] = (byte) (i * 31);
        putLe32(dex, 32, size);
        Adler32 a = new Adler32();
        a.update(dex, 12, size - 12);
        putLe32(dex, 8, (int) a.getValue());
        return dex;
    }

    private static void putLe32(byte[] b, int off, int v) {
        b[off] = (byte) v; b[off + 1] = (byte) (v >>> 8);
        b[off + 2] = (byte) (v >>> 16); b[off + 3] = (byte) (v >>> 24);
    }

    @Test public void validPackageVerifies() throws Exception {
        NxPackage.Parsed p = NxPackage.parseAndVerify(buildNx(1, fakeDex()));
        assertEquals("test.mod", p.manifest.id);
        assertEquals("Test", p.manifest.name);
        assertEquals(1, p.manifest.contract);
        assertEquals(1, p.manifest.permissions.size());
        assertEquals(64, p.fingerprint.length());
        NxPackage.checkContract(p.manifest);
    }

    @Test public void tamperedDexRefused() throws Exception {
        byte[] nx = buildNx(1, fakeDex());
        // Flip a byte inside the stored dex payload region.
        nx[nx.length / 2] ^= 0xFF;
        try {
            NxPackage.parseAndVerify(nx);
            fail("tampered package must be refused");
        } catch (Exception expected) {
            assertTrue(expected.getMessage() != null);
        }
    }

    @Test public void wrongContractRefused() throws Exception {
        NxPackage.Parsed p = NxPackage.parseAndVerify(buildNx(99, fakeDex()));
        try {
            NxPackage.checkContract(p.manifest);
            fail("wrong contract must be refused");
        } catch (Exception expected) {
            assertTrue(expected.getMessage().contains("contract"));
        }
    }

    @Test public void junkRefused() {
        try {
            NxPackage.parseAndVerify("not a module".getBytes(StandardCharsets.UTF_8));
            fail("junk must be refused");
        } catch (Exception expected) {
            assertTrue(expected.getMessage() != null);
        }
    }

    /** Signature, IHDR chunk and IEND chunk (CRCs not checked). */
    public static byte[] png(int w, int h) {
        byte[] b = new byte[45];
        int[] magic = {0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        for (int i = 0; i < 8; i++) b[i] = (byte) magic[i];
        b[11] = 13;
        b[12] = 'I'; b[13] = 'H'; b[14] = 'D'; b[15] = 'R';
        b[16] = (byte) (w >>> 24); b[17] = (byte) (w >>> 16);
        b[18] = (byte) (w >>> 8); b[19] = (byte) w;
        b[20] = (byte) (h >>> 24); b[21] = (byte) (h >>> 16);
        b[22] = (byte) (h >>> 8); b[23] = (byte) h;
        b[37] = 'I'; b[38] = 'E'; b[39] = 'N'; b[40] = 'D';
        return b;
    }

    private static byte[] buildNxArt(byte[] icon, boolean signArt)
            throws Exception {
        KeyPair kp = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        String manifest = "{\"id\":\"test.mod\",\"name\":\"Test\","
                + "\"version\":\"1.0\",\"versionCode\":1,"
                + "\"contract\":1,\"entry\":\"test.mod.Entry\","
                + "\"author\":\"Tester\",\"description\":\"d\","
                + "\"accent\":\"#BD6868\",\"permissions\":[]}";
        byte[] m = manifest.getBytes(StandardCharsets.UTF_8);
        byte[] dex = fakeDex();
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(kp.getPrivate());
        s.update(m); s.update(dex);
        if (signArt && icon != null) s.update(icon);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            put(zip, "manifest.json", m);
            put(zip, "classes.dex", dex);
            if (icon != null) put(zip, "icon.png", icon);
            put(zip, "publickey.der", kp.getPublic().getEncoded());
            put(zip, "signature.bin", s.sign());
        }
        return out.toByteArray();
    }

    @Test public void signedArtworkVerifies() throws Exception {
        NxPackage.Parsed p = NxPackage.parseAndVerify(
                buildNxArt(png(512, 512), true));
        assertEquals("#BD6868", p.manifest.accent);
        assertTrue(p.icon != null && p.icon.length == 45);
    }

    @Test public void unsignedArtworkRefused() throws Exception {
        try {
            NxPackage.parseAndVerify(buildNxArt(png(512, 512), false));
            fail("artwork outside signature must be refused");
        } catch (Exception expected) {
            assertTrue(expected.getMessage() != null);
        }
    }

    @Test public void badArtworkRefused() throws Exception {
        try {
            NxPackage.parseAndVerify(buildNxArt(new byte[40], true));
            fail("non-PNG icon must be refused");
        } catch (Exception expected) {
            assertTrue(expected.getMessage() != null);
        }
        try {
            NxPackage.parseAndVerify(buildNxArt(png(4096, 4096), true));
            fail("oversize icon dimensions must be refused");
        } catch (Exception expected) {
            assertTrue(expected.getMessage() != null);
        }
    }

    // ---- entry boundaries and signature v2 (VAPT, Dec 2026) ----

    private static final String MANIFEST = "{\"id\":\"test.mod\",\"name\":\"Test\","
            + "\"version\":\"1.0\",\"versionCode\":1,\"contract\":1,"
            + "\"entry\":\"test.mod.Entry\",\"author\":\"Tester\","
            + "\"description\":\"d\",\"permissions\":[]%s}";

    private static byte[] manifest(String extra) {
        return String.format(MANIFEST, extra).getBytes(StandardCharsets.UTF_8);
    }

    /** v1 stream exactly as the host builds it: manifest, dex,
     *  icon, banner, then assets in sorted bare-name order. */
    private static byte[] signV1(KeyPair kp, Map<String, byte[]> e) throws Exception {
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(kp.getPrivate());
        for (String n : new String[]{"manifest.json", "classes.dex", "icon.png", "banner.png"})
            if (e.containsKey(n)) s.update(e.get(n));
        Map<String, byte[]> assets = new TreeMap<>();
        for (Map.Entry<String, byte[]> x : e.entrySet())
            if (x.getKey().startsWith("assets/"))
                assets.put(x.getKey().substring(7), x.getValue());
        for (byte[] a : assets.values()) s.update(a);
        return s.sign();
    }

    private static byte[] signV2(KeyPair kp, Map<String, byte[]> e) throws Exception {
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(kp.getPrivate());
        s.update(NxPackage.v2SignedText(e));
        return s.sign();
    }

    private static byte[] zip(Map<String, byte[]> e) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, byte[]> x : e.entrySet()) put(zip, x.getKey(), x.getValue());
        }
        return out.toByteArray();
    }

    private static Map<String, byte[]> entries(KeyPair kp, byte[] m) {
        Map<String, byte[]> e = new LinkedHashMap<>();
        e.put("manifest.json", m);
        e.put("classes.dex", fakeDex());
        e.put("icon.png", png(64, 64));
        e.put("banner.png", png(128, 64));
        e.put("assets/a.png", png(8, 8));
        e.put("assets/b.png", png(16, 16));
        e.put("publickey.der", kp.getPublic().getEncoded());
        return e;
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] r = new byte[a.length + b.length];
        System.arraycopy(a, 0, r, 0, a.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    private static void assertRefused(byte[] nx, String why) {
        try {
            NxPackage.parseAndVerify(nx);
            fail(why);
        } catch (Exception expected) {
            assertTrue(expected.getMessage() != null);
        }
    }

    @Test public void v1ShiftedBoundariesRefused() throws Exception {
        KeyPair kp = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        Map<String, byte[]> e = entries(kp, manifest(""));
        byte[] sig = signV1(kp, e);
        Map<String, byte[]> ok = new LinkedHashMap<>(e);
        ok.put("signature.bin", sig);
        NxPackage.parseAndVerify(zip(ok)); // the honest package verifies

        // Same signed byte stream, split differently: drop the icon
        // and prepend its bytes to the banner.
        Map<String, byte[]> merged = new LinkedHashMap<>(e);
        merged.remove("icon.png");
        merged.put("banner.png", concat(e.get("icon.png"), e.get("banner.png")));
        merged.put("signature.bin", sig);
        assertRefused(zip(merged), "icon bytes moved into banner must be refused");

        // Move the first asset's bytes onto the end of the banner.
        Map<String, byte[]> shifted = new LinkedHashMap<>(e);
        shifted.remove("assets/a.png");
        shifted.put("banner.png", concat(e.get("banner.png"), e.get("assets/a.png")));
        shifted.put("signature.bin", sig);
        assertRefused(zip(shifted), "asset bytes moved into banner must be refused");

        // Move the dex's first byte onto the end of the manifest.
        byte[] dex = e.get("classes.dex");
        Map<String, byte[]> dexShift = new LinkedHashMap<>(e);
        dexShift.put("manifest.json", concat(e.get("manifest.json"), new byte[]{dex[0]}));
        dexShift.put("classes.dex", java.util.Arrays.copyOfRange(dex, 1, dex.length));
        dexShift.put("signature.bin", sig);
        assertRefused(zip(dexShift), "manifest/dex boundary shift must be refused");
    }

    @Test public void dexHeaderMismatchRefused() throws Exception {
        byte[] dex = fakeDex();
        dex[200] ^= 1; // checksum no longer matches
        assertRefused(buildNx(1, dex), "dex with a bad checksum must be refused");
        assertRefused(buildNx(1, java.util.Arrays.copyOf(fakeDex(), 300)),
                "dex longer than its header must be refused");
    }

    @Test public void v2Verifies() throws Exception {
        KeyPair kp = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        Map<String, byte[]> e = entries(kp, manifest(",\"signing\":2"));
        Map<String, byte[]> nx = new LinkedHashMap<>(e);
        nx.put("signature.bin", signV1(kp, e)); // for older hosts
        nx.put("signature-v2.bin", signV2(kp, e));
        NxPackage.Parsed p = NxPackage.parseAndVerify(zip(nx));
        assertEquals(2, p.manifest.signing);
        assertEquals(2, p.assets.size());

        // v2 alone (no v1 signature) is also accepted.
        Map<String, byte[]> only = new LinkedHashMap<>(e);
        only.put("signature-v2.bin", signV2(kp, e));
        NxPackage.parseAndVerify(zip(only));
    }

    @Test public void v2RenamedAssetRefused() throws Exception {
        KeyPair kp = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        Map<String, byte[]> e = entries(kp, manifest(""));
        byte[] sig2 = signV2(kp, e);
        // Renaming keeps the v1 byte stream (order a < b < c holds),
        // but v2 signs the names.
        Map<String, byte[]> renamed = new LinkedHashMap<>(e);
        renamed.put("assets/c.png", renamed.remove("assets/b.png"));
        renamed.put("signature-v2.bin", sig2);
        assertRefused(zip(renamed), "renamed asset must be refused under v2");
    }

    @Test public void v2BadSignatureNotRescuedByV1() throws Exception {
        KeyPair kp = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        Map<String, byte[]> e = entries(kp, manifest(""));
        Map<String, byte[]> nx = new LinkedHashMap<>(e);
        nx.put("signature.bin", signV1(kp, e));
        byte[] bad = signV2(kp, e);
        bad[0] ^= 1;
        nx.put("signature-v2.bin", bad);
        assertRefused(zip(nx), "a present v2 signature must verify");
    }

    @Test public void v2RequiredButStrippedRefused() throws Exception {
        KeyPair kp = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        Map<String, byte[]> e = entries(kp, manifest(",\"signing\":2"));
        Map<String, byte[]> nx = new LinkedHashMap<>(e);
        nx.put("signature.bin", signV1(kp, e)); // valid v1, v2 stripped
        assertRefused(zip(nx), "signing:2 without signature-v2.bin must be refused");
    }
}
