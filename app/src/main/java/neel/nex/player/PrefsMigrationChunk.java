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
        String bak = secure.getString(KEY_SERVERS_JSON_BAK, null);
        if (JsonBackupChunk.arrayLength(bak) > 0) {
            String raw = secure.getString(KEY_SERVERS_JSON, null);
            String resolved = JsonBackupChunk.resolveArray(raw, bak, true);
            if (!resolved.equals(raw)) {
                secure.edit().putString(KEY_SERVERS_JSON, resolved).commit();
            }
        }
        // v4.0.1: if a store already exists AND has entries, we are
        // done. But if it exists yet is EMPTY while the legacy file
        // is still there, the 4.0 migration wrote an empty store
        // (its plain-first read came back empty) — drop the empty
        // store and re-run the migration so the saved servers come
        // back instead of the Local Network card staying empty.
        if (secure.contains(KEY_SERVERS_JSON)) {
            boolean legacyStillThere = new java.io.File(appCtx.getApplicationInfo().dataDir,
                    "shared_prefs/" + LEGACY_SECURE_NAME + ".xml").exists();
            if (!legacyStillThere) return;
            if (!parseServersJson(secure.getString(KEY_SERVERS_JSON, "[]")).isEmpty()) return;
            secure.edit().remove(KEY_SERVERS_JSON).commit();
        }
        java.util.LinkedHashMap<String, SavedServer> byHost = new java.util.LinkedHashMap<>();
        for (SavedServer s : parseLegacyServers(sp.getStringSet(KEY_SERVERS, null))) {
            byHost.put(s.host, new SavedServer(s.host, s.share, s.user, SecretStore.seal(s.pass)));
        }
        boolean hadLegacyFile = new java.io.File(appCtx.getApplicationInfo().dataDir,
                "shared_prefs/" + LEGACY_SECURE_NAME + ".xml").exists();
        if (hadLegacyFile) {
            // v4.0.1: try the RELEASED 3.4-3.5.5 format first — the
            // EncryptedSharedPreferences string set. The old code
            // opened this file as a PLAIN prefs first to look for
            // the unreleased feature-branch JSON; on a 3.5.5 install
            // that plain open cached a plain instance for this file
            // and the encrypted read that followed came back empty,
            // so the Local Network card showed no saved servers.
            // Only if the encrypted read finds nothing do we try
            // the plain-JSON (unreleased feature-branch) format.
            java.util.Set<String> encrypted = readEncryptedLegacyServers();
            if (encrypted != null && !encrypted.isEmpty()) {
                for (SavedServer s : parseLegacyServers(encrypted)) {
                    byHost.put(s.host, new SavedServer(s.host, s.share, s.user, SecretStore.seal(s.pass)));
                }
            } else {
                SharedPreferences plainOld = appCtx.getSharedPreferences(LEGACY_SECURE_NAME, Context.MODE_PRIVATE);
                String oldJson = plainOld.getString(KEY_SERVERS_JSON, null);
                if (oldJson != null) {
                    for (SavedServer s : parseServersJson(oldJson)) {
                        if (!s.user.isEmpty()) byHost.put(s.host, s); // pass already sealed
                    }
                }
            }
        }
        // v4.0.1: never commit an empty store while a legacy file
        // still exists — that would wipe the saved logins and leave
        // the Local Network card empty with nothing to retry from.
        // Leave the legacy file alone and try again next launch.
        if (byHost.isEmpty() && hadLegacyFile) {
            Log.w(TAG, "server migration found no logins but the legacy file exists; retrying next launch");
            return;
        }
        // commit(), not apply(): the old copies must not be removed
        // before the new store is safely on disk.
        if (secure.edit().putString(KEY_SERVERS_JSON,
                serversToJson(new ArrayList<>(byHost.values()))).commit()) {
            sp.edit().remove(KEY_SERVERS).apply();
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
