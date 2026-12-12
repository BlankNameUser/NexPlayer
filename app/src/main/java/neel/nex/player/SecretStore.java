package neel.nex.player;

import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import androidx.annotation.RequiresApi;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** v3.4: encrypts saved SMB passwords with an AES-256-GCM key that
 *  lives in the Android Keystore. The key never leaves the device
 *  and is never part of a backup, so a stored password is useless
 *  anywhere else.
 *
 *  Stored form: "enc1:" + Base64(12-byte IV + ciphertext).
 *  Android 5.x (API 21-22) has no Keystore AES keys; there the value
 *  is stored as-is. The servers store is excluded from backup on
 *  every version (see res/xml/backup_rules.xml), so even then it
 *  stays on the device.
 *
 *  If decryption fails (the key was wiped, e.g. by "clear
 *  credentials" in Android settings), reveal() returns "" and the
 *  app simply asks for the password again. */
final class SecretStore {
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String ALIAS = "nexplayer_smb_passwords";
    private static final String PREFIX = "enc1:";
    private static final int IV_LEN = 12;
    private static final int TAG_BITS = 128;

    private SecretStore() {}

    static boolean isSealed(String stored) {
        return stored != null && stored.startsWith(PREFIX);
    }

    /** Encrypt for storage. Empty stays empty. Returns null on
     *  failure (after one retry): callers must REFUSE to store
     *  rather than fall back to plaintext. */
    static String seal(String plain) {
        if (plain == null || plain.isEmpty()) return "";
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null;
        for (int attempt = 0; attempt < 2; attempt++) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = c.getIV();
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, all, 0, iv.length);
            System.arraycopy(ct, 0, all, iv.length, ct.length);
            return PREFIX + Base64.encodeToString(all, Base64.NO_WRAP);
        } catch (Exception e) {
            Log.w("SecretStore", "encrypt failed (attempt " + attempt + ")", e);
        }
        }
        return null;
    }

    /** Decrypt a stored value. A value without the prefix is
     *  returned unchanged (API 21-22, or an encrypt that failed). */
    static String reveal(String stored) {
        if (stored == null || stored.isEmpty()) return "";
        if (!isSealed(stored)) return stored;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return "";
        try {
            byte[] all = Base64.decode(stored.substring(PREFIX.length()), Base64.NO_WRAP);
            if (all.length <= IV_LEN) return "";
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(TAG_BITS, all, 0, IV_LEN));
            byte[] pt = c.doFinal(all, IV_LEN, all.length - IV_LEN);
            return new String(pt, StandardCharsets.UTF_8);
        } catch (Exception e) {
            Log.w("SecretStore", "decrypt failed; password must be re-entered", e);
            return "";
        }
    }

    @RequiresApi(Build.VERSION_CODES.M)
    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance(KEYSTORE);
        ks.load(null);
        KeyStore.Entry entry = ks.getEntry(ALIAS, null);
        if (entry instanceof KeyStore.SecretKeyEntry) {
            return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
        }
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        g.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return g.generateKey();
    }
}
