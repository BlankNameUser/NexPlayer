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
        byte[] dex = new byte[256];
        dex[0] = 'd'; dex[1] = 'e'; dex[2] = 'x';
        return dex;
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

    private static byte[] png(int w, int h) {
        byte[] b = new byte[33];
        int[] magic = {0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        for (int i = 0; i < 8; i++) b[i] = (byte) magic[i];
        b[11] = 13;
        b[12] = 'I'; b[13] = 'H'; b[14] = 'D'; b[15] = 'R';
        b[16] = (byte) (w >>> 24); b[17] = (byte) (w >>> 16);
        b[18] = (byte) (w >>> 8); b[19] = (byte) w;
        b[20] = (byte) (h >>> 24); b[21] = (byte) (h >>> 16);
        b[22] = (byte) (h >>> 8); b[23] = (byte) h;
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
        assertTrue(p.icon != null && p.icon.length == 33);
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
}
