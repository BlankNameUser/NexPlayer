package neel.nex.player.modules.vault;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import neel.nex.player.modules.host.ModuleHost;

/** Vault encryption: per-file random AES-256 DEK wrapped by a
 *  Keystore KEK, data in AES-GCM chunks so playback can decrypt
 *  any byte range (seek) without decrypting the file. New blobs
 *  use 4 MiB chunks (fewer syscalls, better pipeline); old 1 MiB
 *  blobs stay readable — chunk size is stored in the header.
 *  Chunk IV = random 8-byte base nonce + chunk counter; AAD binds
 *  chunk index, so chunks cannot be reordered or spliced.
 *  Bulk encrypt/decrypt runs through VaultPipeline. */
final class VaultCrypto {
    static final int CHUNK = 4 * 1024 * 1024;        // new blobs
    static final int LEGACY_CHUNK = 1024 * 1024;      // 5.0.7 blobs
    private static final byte[] MAGIC = {'N','X','V','1'};
    private static final String ALIAS = "nexplayer_vault_kek";
    private VaultCrypto() {}

    static final class Header {
        long plainSize; int headerLen; int chunkSize;
        byte[] baseNonce; SecretKey dek;
    }

    private static SecretKey kek() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        KeyStore.Entry e = ks.getEntry(ALIAS, null);
        if (e instanceof KeyStore.SecretKeyEntry) return ((KeyStore.SecretKeyEntry) e).getSecretKey();
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return g.generateKey();
    }

    static byte[] sealBytes(byte[] plain) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, kek());
        byte[] iv = c.getIV(), ct = c.doFinal(plain);
        byte[] out = new byte[iv.length + ct.length];
        System.arraycopy(iv, 0, out, 0, iv.length);
        System.arraycopy(ct, 0, out, iv.length, ct.length);
        return out;
    }
    static byte[] openBytes(byte[] sealed) throws Exception {
        if (sealed.length <= 12) throw new IOException("sealed blob too short");
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, kek(), new GCMParameterSpec(128, sealed, 0, 12));
        return c.doFinal(sealed, 12, sealed.length - 12);
    }

    static long encrypt(InputStream in, OutputStream rawOut, long plainSize,
                        ModuleHost.Progress progress) throws Exception {
        SecureRandom rnd = new SecureRandom();
        byte[] dekBytes = new byte[32]; rnd.nextBytes(dekBytes);
        byte[] baseNonce = new byte[8]; rnd.nextBytes(baseNonce);
        SecretKey dek = new SecretKeySpec(dekBytes, "AES");
        byte[] wrapped = sealBytes(dekBytes);
        Arrays.fill(dekBytes, (byte) 0);
        return encryptWithKey(in, rawOut, plainSize, dek, wrapped, baseNonce,
                CHUNK, progress);
    }

    /** Header + pipelined chunks. Package-private with explicit
     *  key/chunk so unit tests can build old-format (1 MiB) blobs
     *  without Android Keystore and prove they still decrypt. */
    static long encryptWithKey(InputStream in, OutputStream rawOut, long plainSize,
                               SecretKey dek, byte[] wrapped, byte[] baseNonce,
                               int chunkSize, ModuleHost.Progress progress)
            throws Exception {
        DataOutputStream out = new DataOutputStream(rawOut);
        out.write(MAGIC); out.writeInt(wrapped.length); out.write(wrapped);
        out.write(baseNonce); out.writeInt(chunkSize); out.writeLong(plainSize);
        out.flush();
        VaultPipeline.encryptChunks(in, rawOut, dek, baseNonce, chunkSize,
                plainSize, progress);
        return plainSize;
    }

    static Header readHeader(File blob) throws Exception {
        try (DataInputStream in = new DataInputStream(new FileInputStream(blob))) {
            return parseHeader(in, null);
        }
    }

    /** Parse header; dekOverride skips Keystore unwrap (tests). */
    static Header parseHeader(DataInputStream in, SecretKey dekOverride) throws Exception {
        byte[] magic = new byte[4]; in.readFully(magic);
        if (!Arrays.equals(magic, MAGIC)) throw new IOException("not a vault blob");
        int wl = in.readInt();
        if (wl <= 12 || wl > 4096) throw new IOException("bad wrapped key");
        byte[] wrapped = new byte[wl]; in.readFully(wrapped);
        byte[] baseNonce = new byte[8]; in.readFully(baseNonce);
        int chunk = in.readInt();
        if (chunk < 64 * 1024 || chunk > 16 * 1024 * 1024
                || (chunk & (chunk - 1)) != 0)
            throw new IOException("unsupported chunk size");
        Header h = new Header();
        h.plainSize = in.readLong();
        if (h.plainSize < 0) throw new IOException("bad size");
        h.baseNonce = baseNonce;
        h.chunkSize = chunk;
        h.headerLen = 4 + 4 + wl + 8 + 4 + 8;
        h.dek = dekOverride != null ? dekOverride
                : new SecretKeySpec(openBytes(wrapped), "AES");
        return h;
    }

    static long chunkCount(long plainSize, int chunkSize) {
        return plainSize == 0 ? 0 : (plainSize + chunkSize - 1) / chunkSize;
    }
    static long cipherOffset(int headerLen, long chunkIdx, int chunkSize) {
        return headerLen + chunkIdx * (chunkSize + 16L);
    }
    /** Exact blob size, for preallocation before writing. */
    static long blobSize(long plainSize) {
        // wrapped DEK: 12 IV + 32 key + 16 tag = 60 bytes
        return 4 + 4 + 60 + 8 + 4 + 8 + plainSize
                + chunkCount(plainSize, CHUNK) * 16L;
    }

    /** Decrypt plain bytes [start, start+len) into out (playback
     *  range path; buffers reused across chunks). */
    static void decryptRange(File blob, Header h, long start, long len, OutputStream out)
            throws Exception {
        if (start < 0 || len < 0 || start + len > h.plainSize)
            throw new IOException("range outside vault file");
        int cs = h.chunkSize;
        byte[] ct = new byte[cs + 16], pt = new byte[cs];
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        try (RandomAccessFile raf = new RandomAccessFile(blob, "r")) {
            long pos = start, remaining = len;
            while (remaining > 0) {
                long idx = pos / cs;
                int within = (int) (pos % cs);
                int plainChunk = (int) Math.min(cs, h.plainSize - idx * cs);
                raf.seek(cipherOffset(h.headerLen, idx, cs));
                raf.readFully(ct, 0, plainChunk + 16);
                c.init(Cipher.DECRYPT_MODE, h.dek,
                        new GCMParameterSpec(128, iv(h.baseNonce, (int) idx)));
                c.updateAAD(aad((int) idx));
                c.doFinal(ct, 0, plainChunk + 16, pt, 0);
                int n = (int) Math.min(remaining, plainChunk - within);
                out.write(pt, within, n);
                pos += n; remaining -= n;
            }
        }
        Arrays.fill(pt, (byte) 0);
        out.flush();
    }

    static void decryptAll(File blob, OutputStream out, ModuleHost.Progress progress)
            throws Exception {
        VaultPipeline.decryptAll(blob, readHeader(blob), out, progress);
    }

    static byte[] iv(byte[] baseNonce, int idx) {
        byte[] iv = new byte[12];
        System.arraycopy(baseNonce, 0, iv, 0, 8);
        iv[8] = (byte) (idx >>> 24); iv[9] = (byte) (idx >>> 16);
        iv[10] = (byte) (idx >>> 8); iv[11] = (byte) idx;
        return iv;
    }
    static byte[] aad(int idx) {
        return ("NXV1:" + idx).getBytes(StandardCharsets.UTF_8);
    }
}
