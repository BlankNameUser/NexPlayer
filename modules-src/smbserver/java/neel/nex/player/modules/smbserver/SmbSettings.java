package neel.nex.player.modules.smbserver;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Properties;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** SMB Server module settings, in host private storage under
 *  files/smbserver/ (excluded from backup/transfer by the host).
 *  The password (for the eye reveal) and its NT hash (what the
 *  server actually uses) are both sealed with the module's OWN
 *  Android Keystore AES-GCM key — never plaintext, never the
 *  host's saved-login key. Deleting the module wipes this whole
 *  directory and the Keystore alias; the shared folder itself
 *  is never touched. */
final class SmbSettings {
    static final String DIR_NAME = "smbserver";
    private static final String FILE_NAME = "settings.properties";
    private static final String KEY_ALIAS = "nex_smbserver_settings";

    String folder = "";
    String shareName = "Share";
    String username = "";
    boolean readOnly = true;   // safe default
    boolean enabled = false;
    int autoOffMinutes = 0;    // 0 = never
    String serverGuidHex = "";
    private String sealedPassword = "";
    private String sealedNtHash = "";

    private final Context app;

    SmbSettings(Context context) {
        this.app = context.getApplicationContext();
        load();
    }

    File dir() {
        File d = new File(app.getFilesDir(), DIR_NAME);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    boolean hasPassword() { return !sealedPassword.isEmpty(); }

    /** Plaintext password for the eye toggle only. */
    String revealPassword() {
        byte[] raw = unseal(sealedPassword);
        return raw == null ? "" : new String(raw, StandardCharsets.UTF_8);
    }

    /** NT hash for the server; null when no password is stored. */
    byte[] ntHash() {
        byte[] raw = unseal(sealedNtHash);
        return raw != null && raw.length == 16 ? raw : null;
    }

    /** Set a new password: seals both the password (eye) and its
     *  NT hash (server). Returns false when sealing fails — the
     *  caller must refuse to save rather than store plaintext. */
    boolean setPassword(String password) {
        String pw = seal(password.getBytes(StandardCharsets.UTF_8));
        String hash = seal(Ntlm.ntHash(password));
        if (pw == null || hash == null) return false;
        sealedPassword = pw;
        sealedNtHash = hash;
        return true;
    }

    byte[] serverGuid() {
        if (serverGuidHex.length() == 32) {
            byte[] out = new byte[16];
            for (int i = 0; i < 16; i++)
                out[i] = (byte) Integer.parseInt(
                        serverGuidHex.substring(i * 2, i * 2 + 2), 16);
            return out;
        }
        byte[] guid = Ntlm.randomBytes(16);
        StringBuilder sb = new StringBuilder();
        for (byte b : guid) sb.append(String.format("%02x", b));
        serverGuidHex = sb.toString();
        return guid;
    }

    void load() {
        File f = new File(dir(), FILE_NAME);
        if (!f.isFile()) return;
        Properties p = new Properties();
        try (FileInputStream in = new FileInputStream(f)) {
            p.load(in);
        } catch (Exception e) {
            return;
        }
        folder = p.getProperty("folder", "");
        shareName = p.getProperty("shareName", "Share");
        username = p.getProperty("username", "");
        readOnly = Boolean.parseBoolean(p.getProperty("readOnly", "true"));
        enabled = Boolean.parseBoolean(p.getProperty("enabled", "false"));
        try {
            autoOffMinutes = Integer.parseInt(p.getProperty("autoOffMinutes", "0"));
        } catch (NumberFormatException e) {
            autoOffMinutes = 0;
        }
        serverGuidHex = p.getProperty("serverGuid", "");
        sealedPassword = p.getProperty("sealedPassword", "");
        sealedNtHash = p.getProperty("sealedNtHash", "");
    }

    boolean save() {
        Properties p = new Properties();
        p.setProperty("folder", folder);
        p.setProperty("shareName", shareName);
        p.setProperty("username", username);
        p.setProperty("readOnly", Boolean.toString(readOnly));
        p.setProperty("enabled", Boolean.toString(enabled));
        p.setProperty("autoOffMinutes", Integer.toString(autoOffMinutes));
        p.setProperty("serverGuid", serverGuidHex);
        p.setProperty("sealedPassword", sealedPassword);
        p.setProperty("sealedNtHash", sealedNtHash);
        File f = new File(dir(), FILE_NAME);
        try (FileOutputStream out = new FileOutputStream(f)) {
            p.store(out, "NexPlayer SMB Server module settings");
            out.getFD().sync();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Module deletion: wipe settings + sealed credentials + the
     *  Keystore key. The shared folder is NOT touched. */
    void wipe() {
        File d = new File(app.getFilesDir(), DIR_NAME);
        deleteTree(d);
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(KEY_ALIAS)) ks.deleteEntry(KEY_ALIAS);
        } catch (Exception ignored) {}
        folder = ""; username = ""; sealedPassword = ""; sealedNtHash = "";
        enabled = false;
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    // ------------------------------------------------ Keystore seal
    private String seal(byte[] plain) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = c.getIV();
            byte[] ct = c.doFinal(plain);
            byte[] all = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, all, 0, iv.length);
            System.arraycopy(ct, 0, all, iv.length, ct.length);
            return Base64.encodeToString(all, Base64.NO_WRAP);
        } catch (Exception e) {
            return null;
        }
    }

    private byte[] unseal(String sealed) {
        if (sealed == null || sealed.isEmpty()) return null;
        try {
            byte[] all = Base64.decode(sealed, Base64.NO_WRAP);
            if (all.length <= 12) return null;
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(),
                    new GCMParameterSpec(128, all, 0, 12));
            return c.doFinal(all, 12, all.length - 12);
        } catch (Exception e) {
            return null;
        }
    }

    private SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        KeyStore.Entry entry = ks.getEntry(KEY_ALIAS, null);
        if (entry instanceof KeyStore.SecretKeyEntry)
            return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
        KeyGenerator g = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return g.generateKey();
    }
}
