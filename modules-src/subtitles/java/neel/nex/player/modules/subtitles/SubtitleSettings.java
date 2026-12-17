package neel.nex.player.modules.subtitles;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** The module's settings: OpenSubtitles API key, optional login and
 *  token (all sealed with this module's own Android Keystore key,
 *  never stored in plain text), the default language, and where its
 *  downloads live. Deleting the module wipes all of it, key included. */
final class SubtitleSettings implements OpenSubtitlesClient.Secrets {
    private static final String PREFS = "nexplayer_subtitles";
    private static final String KEY_ALIAS = "nexplayer-subtitles-key";
    private static final String DIR_NAME = "subtitles";
    private static final String K_API = "api_key_sealed", K_USER = "username",
            K_PASS = "password_sealed", K_TOKEN = "token_sealed", K_LANG = "language";

    private final Context app;
    private final SharedPreferences sp;

    SubtitleSettings(Context c) {
        app = c.getApplicationContext();
        sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Module folder: files/subtitles/ (downloads + index). */
    File dir() { return new File(app.getFilesDir(), DIR_NAME); }
    File downloadsDir() { return new File(dir(), "downloads"); }
    File indexFile() { return new File(dir(), "index.json"); }

    @Override public String apiKey() { return reveal(sp.getString(K_API, "")); }
    @Override public String username() { return sp.getString(K_USER, ""); }
    @Override public String password() { return reveal(sp.getString(K_PASS, "")); }
    @Override public String token() { return reveal(sp.getString(K_TOKEN, "")); }

    String language() {
        String v = sp.getString(K_LANG, "en");
        return v == null || v.isEmpty() ? "en" : v;
    }

    boolean hasKey() { return !apiKey().isEmpty(); }

    /** Returns false when sealing fails; nothing is then stored. */
    boolean save(String apiKey, String user, String pass, String lang) {
        // Keys are letters and digits: drop any spaces pasted with it
        // (including non-breaking ones); refuse anything else.
        String clean = apiKey == null ? "" : apiKey.replaceAll("[\\s\\u00a0\\u2007\\u202f]", "");
        if (!clean.isEmpty() && !OpenSubtitlesClient.validKey(clean)) return false;
        String a = seal(clean);
        String p = seal(pass == null ? "" : pass);
        if (a == null || p == null) return false;
        sp.edit().putString(K_API, a)
                .putString(K_USER, user == null ? "" : user.trim())
                .putString(K_PASS, p)
                .putString(K_LANG, lang == null || lang.isEmpty() ? "en" : lang)
                .remove(K_TOKEN).apply();
        return true;
    }

    /** Only the default language (from the download dialog). */
    void saveLanguage(String lang) {
        if (lang != null && !lang.isEmpty()) sp.edit().putString(K_LANG, lang).apply();
    }

    @Override public void saveToken(String t) {
        String s = seal(t == null ? "" : t);
        if (s != null) sp.edit().putString(K_TOKEN, s).apply();
    }

    @Override public void clearToken() { sp.edit().remove(K_TOKEN).apply(); }

    /** Module deletion: settings, downloads and the Keystore key. */
    void wipe() {
        sp.edit().clear().commit();
        deleteTree(dir());
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(KEY_ALIAS)) ks.deleteEntry(KEY_ALIAS);
        } catch (Exception ignored) {}
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    // ------------------------------------------------ Keystore seal
    private String reveal(String sealed) {
        if (sealed == null || sealed.isEmpty()) return "";
        try {
            byte[] all = Base64.decode(sealed, Base64.NO_WRAP);
            if (all.length <= 12) return "";
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, all, 0, 12));
            return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private String seal(String plain) {
        if (plain.isEmpty()) return "";
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = c.getIV();
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, all, 0, iv.length);
            System.arraycopy(ct, 0, all, iv.length, ct.length);
            return Base64.encodeToString(all, Base64.NO_WRAP);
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
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return g.generateKey();
    }
}
