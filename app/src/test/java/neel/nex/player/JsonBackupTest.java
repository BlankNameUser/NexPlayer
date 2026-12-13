package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** JSON store backup + 1,000-entry cap rules (JsonBackupChunk):
 *  validated backup-before-overwrite, load fallback, scrubbing
 *  removed entries from backups, and each store's prune rule. */
public class JsonBackupTest {

    private static DataWipe.KeyMatcher matching(final String needle) {
        return new DataWipe.KeyMatcher() {
            @Override public boolean matches(String key) {
                return key != null && key.contains(needle);
            }
        };
    }

    @Test public void backupCandidateOnlyWhenRawParses() {
        assertEquals("[\"a\"]",
                JsonBackupChunk.backupCandidateArray("[\"a\"]"));
        assertEquals("[]", JsonBackupChunk.backupCandidateArray("[]"));
        assertNull(JsonBackupChunk.backupCandidateArray("{not json"));
        assertNull(JsonBackupChunk.backupCandidateArray("{\"a\":1}"));
        assertNull(JsonBackupChunk.backupCandidateArray(""));
        assertNull(JsonBackupChunk.backupCandidateArray(null));

        assertEquals("{\"a\":\"x\"}",
                JsonBackupChunk.backupCandidateObject("{\"a\":\"x\"}"));
        assertNull(JsonBackupChunk.backupCandidateObject("[\"a\"]"));
        assertNull(JsonBackupChunk.backupCandidateObject("{not json"));
        assertNull(JsonBackupChunk.backupCandidateObject(null));
    }

    @Test public void corruptMainFallsBackToBackup() {
        assertEquals("[\"a\"]", JsonBackupChunk.resolveArray(
                "{corrupt", "[\"a\"]", false));
        assertEquals("[\"a\"]", JsonBackupChunk.resolveArray(
                null, "[\"a\"]", true));
        // A main that parses always wins over the backup.
        assertEquals("[\"b\"]", JsonBackupChunk.resolveArray(
                "[\"b\"]", "[\"a\"]", true));
        // Neither parses: empty store, never a crash.
        assertEquals("[]", JsonBackupChunk.resolveArray(
                "{corrupt", "{also corrupt", true));
        assertEquals("[]", JsonBackupChunk.resolveArray(null, null, false));
    }

    @Test public void emptyMainFallbackDependsOnStore() {
        // Saved servers: empty main + non-empty backup = lost main.
        assertEquals("[\"a\"]", JsonBackupChunk.resolveArray(
                "[]", "[\"a\"]", true));
        // Favourites: empty main is a deliberate unpin-all.
        assertEquals("[]", JsonBackupChunk.resolveArray(
                "[]", "[\"a\"]", false));
        // An empty backup never overrides anything.
        assertEquals("[]", JsonBackupChunk.resolveArray("[]", "[]", true));
        assertEquals("[\"b\"]", JsonBackupChunk.resolveArray(
                "[\"b\"]", "[]", true));
    }

    @Test public void capFrontPrunesOldestFirst() {
        List<String> in = new ArrayList<>();
        for (int i = 0; i < 1005; i++) in.add("fav" + i);
        List<String> out = JsonBackupChunk.capFront(
                in, JsonBackupChunk.MAX_ENTRIES);
        assertEquals(1000, out.size());
        assertEquals("fav5", out.get(0));
        assertEquals("fav1004", out.get(999));
        // Under the cap: unchanged, and a copy (input untouched).
        List<String> small = new ArrayList<>();
        small.add("a");
        List<String> capped = JsonBackupChunk.capFront(small, 1000);
        assertEquals(small, capped);
        capped.add("b");
        assertEquals(1, small.size());
        assertTrue(JsonBackupChunk.capFront(null, 1000).isEmpty());
    }

    @Test public void serverCapRefusesNewHostNeverPrunes() {
        assertTrue(JsonBackupChunk.serverAddAllowed(999, true, 1000));
        assertFalse(JsonBackupChunk.serverAddAllowed(1000, true, 1000));
        assertFalse(JsonBackupChunk.serverAddAllowed(1001, true, 1000));
        // Replacing an existing host stays allowed at/over the cap.
        assertTrue(JsonBackupChunk.serverAddAllowed(1000, false, 1000));
        assertTrue(JsonBackupChunk.serverAddAllowed(1001, false, 1000));
    }

    @Test public void scrubStringArrayDropsMatchingOnly() {
        String bak = "[\"Movies|smb://nas/share/\","
                + "\"Local|/storage/Movies\",\"broken\"]";
        String out = JsonBackupChunk.scrubStringArray(bak, matching("nas"));
        assertEquals("[\"Local|/storage/Movies\",\"broken\"]", out);
        // Corrupt backup becomes empty rather than resurrecting.
        assertEquals("[]",
                JsonBackupChunk.scrubStringArray("{corrupt", matching("x")));
        assertEquals("[]",
                JsonBackupChunk.scrubStringArray(null, matching("x")));
    }

    @Test public void scrubServerArrayDropsMatchingHostOnly() {
        String bak = "[{\"host\":\"nas\",\"share\":\"s\",\"user\":\"u\","
                + "\"pass\":\"sealed\"},{\"host\":\"pc\",\"user\":\"v\"},"
                + "{\"host\":\"\"},5]";
        String out = JsonBackupChunk.scrubServerArray(bak, matching("nas"));
        List<Prefs.SavedServer> kept = Prefs.parseServersJson(out);
        assertEquals(1, kept.size());
        assertEquals("pc", kept.get(0).host);
        assertEquals("[]",
                JsonBackupChunk.scrubServerArray("{corrupt", matching("x")));
    }

    @Test public void folderPruneOldestBySidecarTimestamp() throws Exception {
        JSONObject store = new JSONObject();
        JSONObject ts = new JSONObject();
        for (int i = 0; i < 5; i++) {
            store.put("folder" + i, "track" + i);
            ts.put("folder" + i, 1000L + i);
        }
        ts.put("orphan", 1L); // stamp for a key no longer present
        int pruned = JsonBackupChunk.pruneObjectByTimestamp(store, ts, 3);
        assertEquals(2, pruned);
        assertEquals(3, store.length());
        assertFalse(store.has("folder0"));
        assertFalse(store.has("folder1"));
        assertTrue(store.has("folder4"));
        // Sidecar pruned with the store, orphans included.
        assertEquals(3, ts.length());
        assertFalse(ts.has("orphan"));
        assertFalse(ts.has("folder0"));
    }

    @Test public void folderPruneMissingStampCountsOldest()
            throws Exception {
        JSONObject store = new JSONObject();
        store.put("legacy", "x"); // no stamp: oldest, pruned first
        store.put("newer", "y");
        JSONObject ts = new JSONObject();
        ts.put("newer", 5000L);
        assertEquals(1,
                JsonBackupChunk.pruneObjectByTimestamp(store, ts, 1));
        assertFalse(store.has("legacy"));
        assertTrue(store.has("newer"));
        // Under the cap nothing is pruned from the store.
        assertEquals(0,
                JsonBackupChunk.pruneObjectByTimestamp(store, ts, 1000));
        assertEquals(1, store.length());
    }

    @Test public void touchTimestampIsMonotonic() throws Exception {
        JSONObject ts = new JSONObject();
        JsonBackupChunk.touchTimestamp(ts, "a", 1000L);
        assertEquals(1000L, ts.optLong("a"));
        // Same millisecond / clock behind: still strictly newer,
        // so the just-written entry is never the oldest.
        JsonBackupChunk.touchTimestamp(ts, "b", 1000L);
        assertEquals(1001L, ts.optLong("b"));
        JsonBackupChunk.touchTimestamp(ts, "a", 900L);
        assertEquals(1002L, ts.optLong("a"));
        JsonBackupChunk.touchTimestamp(ts, "c", 5000L);
        assertEquals(5000L, ts.optLong("c"));
    }

    @Test public void removeObjectKeysScrubsSidecar() throws Exception {
        JSONObject ts = new JSONObject();
        ts.put("smb://nas/share/", 1L);
        ts.put("/storage/Movies", 2L);
        assertEquals(1,
                JsonBackupChunk.removeObjectKeys(ts, matching("nas")));
        assertEquals(1, ts.length());
        assertTrue(ts.has("/storage/Movies"));
    }
}
