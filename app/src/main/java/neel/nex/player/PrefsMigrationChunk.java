package neel.nex.player;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** NexPlayer settings + saved servers + pinned favourites (SharedPreferences). */
/** Chunk of Prefs — split for size only; behavior identical to the
 *  original single file. See Prefs for the assembled class. */
abstract class PrefsMigrationChunk extends PrefsServersChunk {
    protected PrefsMigrationChunk(Context ctx) { super(ctx); }
    protected void migrateServersOnce() {
        // A lost main (missing, corrupt, or empty) with a non-empty
        // last-known-good backup is restored from the backup first,
        // so the legacy migration below can never overwrite saved
        // logins that only survive in the backup. Deliberate clears
        // scrub the backup, so this cannot resurrect a forgotten
        // login. No backup (first migration) — no effect.
        String bak = safeString(secure, KEY_SERVERS_JSON_BAK, null);
        if (JsonBackupChunk.arrayLength(bak) > 0) {
            String raw = safeString(secure, KEY_SERVERS_JSON, null);
            String resolved = JsonBackupChunk.resolveArray(raw, bak, true);
            if (!resolved.equals(raw)) {
                secure.edit().putString(KEY_SERVERS_JSON, resolved).commit();
            }
        }
        // No early return that strands legacy plaintext: even when
        // the new store already has entries, any legacy copy still
        // present (plain string set in the backed-up main prefs, or
        // the legacy file) is merged (new store wins per host) and
        // then scrubbed. Only a truly legacy-free state is a no-op.
        boolean hadLegacyFile = new java.io.File(appCtx.getApplicationInfo().dataDir,
                "shared_prefs/" + LEGACY_SECURE_NAME + ".xml").exists();
        java.util.Set<String> plainLegacy = safeStringSet(sp, KEY_SERVERS, null);
        boolean hadPlainLegacy = plainLegacy != null && !plainLegacy.isEmpty();
        if (!hadLegacyFile && !hadPlainLegacy) {
            if (secure.contains(KEY_SERVERS_JSON)) return;
            // First run, nothing anywhere: create the empty store.
            secure.edit().putString(KEY_SERVERS_JSON, "[]").commit();
            return;
        }
        java.util.LinkedHashMap<String, SavedServer> byHost = new java.util.LinkedHashMap<>();
        for (SavedServer s : parseServersJson(safeString(secure, KEY_SERVERS_JSON, "[]"))) {
            byHost.put(s.host, s);
        }
        boolean[] sealFailed = {false};
        for (SavedServer s : parseLegacyServers(plainLegacy)) {
            if (byHost.containsKey(s.host)) continue;
            String sealed = SecretStore.seal(s.pass);
            if (sealed == null) { sealFailed[0] = true; continue; }
            byHost.put(s.host, new SavedServer(s.host, s.share, s.user, sealed));
        }
        if (hadLegacyFile) {
            java.util.Set<String> encrypted = readEncryptedLegacyServers();
            if (encrypted != null && !encrypted.isEmpty()) {
                for (SavedServer s : parseLegacyServers(encrypted)) {
                    if (byHost.containsKey(s.host)) continue;
                    String sealed = SecretStore.seal(s.pass);
                    if (sealed == null) { sealFailed[0] = true; continue; }
                    byHost.put(s.host, new SavedServer(s.host, s.share, s.user, sealed));
                }
            } else {
                SharedPreferences plainOld = appCtx.getSharedPreferences(LEGACY_SECURE_NAME, Context.MODE_PRIVATE);
                String oldJson = plainOld.getString(KEY_SERVERS_JSON, null);
                if (oldJson != null) {
                    for (SavedServer s : parseServersJson(oldJson)) {
                        if (!s.user.isEmpty() && !byHost.containsKey(s.host)) {
                            byHost.put(s.host, s); // pass already sealed
                        }
                    }
                }
            }
        }
        if (sealFailed[0]) {
            // Do not scrub the legacy copies — retry next launch
            // rather than lose the login or store it in plaintext.
            Log.w(TAG, "server migration: encryption failed; legacy kept for retry");
            return;
        }
        if (byHost.isEmpty() && hadLegacyFile) {
            Log.w(TAG, "server migration found no logins but the legacy file exists; retrying next launch");
            return;
        }
        if (secure.edit().putString(KEY_SERVERS_JSON,
                serversToJson(new ArrayList<>(byHost.values()))).commit()) {
            sp.edit().remove(KEY_SERVERS).commit();
            if (hadLegacyFile) {
                appCtx.getSharedPreferences(LEGACY_SECURE_NAME, Context.MODE_PRIVATE)
                        .edit().clear().commit();
                new java.io.File(appCtx.getApplicationInfo().dataDir,
                        "shared_prefs/" + LEGACY_SECURE_NAME + ".xml").delete();
            }
        }
    }

    /** The "servers" set from the 3.4-3.5.5 EncryptedSharedPreferences
     *  file, or null if it cannot be opened (e.g. the Keystore key is
     *  gone): then those logins are simply asked for again. */
    protected Set<String> readEncryptedLegacyServers() {
        try {
            MasterKey key = new MasterKey.Builder(appCtx)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build();
            SharedPreferences old = EncryptedSharedPreferences.create(appCtx, LEGACY_SECURE_NAME, key,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM);
            return old.getStringSet(KEY_SERVERS, null);
        } catch (Exception e) {
            Log.w(TAG, "3.4-3.5.5 encrypted logins unreadable; user signs in again: " + e);
            return null;
        }
    }

    /** Parse the pre-3.4 string set. Only the first three '|' are
     *  separators: everything after the third belongs to the
     *  password, so a saved "ab|cd" password is recovered in full.
     *  Guest (empty-user) and host-less entries are dropped, the
     *  same rule saveServer always applied; saveServer also kept
     *  one entry per host, so the first one seen is kept. */
    static List<SavedServer> parseLegacyServers(Set<String> legacy) {
        List<SavedServer> out = new ArrayList<>();
        if (legacy == null) return out;
        Set<String> seen = new HashSet<>();
        for (String e : legacy) {
            if (e == null) continue;
            String[] p = e.split("\\|", 4);
            if (p.length < 3 || p[0].isEmpty() || p[2].isEmpty()) continue;
            if (!seen.add(p[0])) continue;
            out.add(new SavedServer(p[0], p[1], p[2], p.length > 3 ? p[3] : ""));
        }
        return out;
    }

    /** Parse the JSON store. Bad JSON or bad entries are skipped,
     *  never a crash — the user is simply asked to sign in again. */
    static List<SavedServer> parseServersJson(String json) {
        List<SavedServer> out = new ArrayList<>();
        if (json == null || json.isEmpty()) return out;
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) {
                org.json.JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                String host = o.optString("host", "");
                if (host.isEmpty()) continue;
                out.add(new SavedServer(host, o.optString("share", ""),
                        o.optString("user", ""), o.optString("pass", "")));
            }
        } catch (JSONException ignored) {
            // Corrupt store — treat as no saved logins.
        }
        return out;
    }

    static String serversToJson(List<SavedServer> servers) {
        JSONArray a = new JSONArray();
        try {
            for (SavedServer s : servers) {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("host", s.host);
                o.put("share", s.share);
                o.put("user", s.user);
                o.put("pass", s.pass);
                a.put(o);
            }
        } catch (JSONException ignored) {
            // put() only throws for NaN numbers; strings never do.
        }
        return a.toString();
    }

    // ---- v8 settings ----

    /** Prefer SMB1 (like stock VLC's "Prefer SMB 1"). Default
     *  FALSE since v3.4 (was true): the router offers every
     *  dialect up to SMB 3.1.1 (nmap, 10 Dec 2026), so SMB2/3 is
     *  the default and SMB1 is now an opt-in escape hatch for
     *  old servers only. Fresh installs get false; an existing
     *  saved choice is untouched. */
}
