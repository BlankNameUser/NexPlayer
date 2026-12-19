package neel.nex.player.modules.skipintro;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Skip Intro: folder key, display name, JSON, m:ss time text. */
public class SkipMarksTest {
    @Test public void folderOfVariants() {
        assertEquals("smb://host/share/Show S01", SkipMarks.folderOf("smb://host/share/Show S01/ep1.mkv"));
        assertEquals("/storage/emulated/0/Show", SkipMarks.folderOf("/storage/emulated/0/Show/ep.mkv"));
        assertEquals("smb://host/share/Show", SkipMarks.folderOf("smb://host/share/Show/ep.mkv?x=1#t"));
        assertEquals("", SkipMarks.folderOf("content://x/42"));
        assertEquals("", SkipMarks.folderOf("content://media/external/video/media/1234"));
        assertEquals("", SkipMarks.folderOf("content://x"));
        assertEquals("", SkipMarks.folderOf("ep.mkv"));
        assertEquals("", SkipMarks.folderOf(null));
    }

    @Test public void displayNameDecodes() {
        assertEquals("Show S01", SkipMarks.displayName("smb://h/s/Show%20S01"));
        assertEquals("A+B", SkipMarks.displayName("/x/A+B"));
        assertEquals("Unknown folder", SkipMarks.displayName(""));
    }

    @Test public void keyIsStableHex() {
        String k = SkipMarks.key("smb://h/s/Show");
        assertEquals(64, k.length());
        assertEquals(k, SkipMarks.key("smb://h/s/Show"));
        assertNotEquals(k, SkipMarks.key("smb://h/s/show"));
    }

    @Test public void jsonRoundTrip() {
        SkipMarks m = new SkipMarks();
        m.folder = "smb://h/s/Show";
        m.name = "Show";
        m.startMs = 65000;
        m.endMs = 155000;
        m.creditsMs = 1300000;
        m.auto = false;
        SkipMarks r = SkipMarks.fromJson(m.toJson());
        assertEquals(65000, r.startMs);
        assertEquals(155000, r.endMs);
        assertEquals(1300000, r.creditsMs);
        assertFalse(r.auto);
        assertEquals("Show", r.name);
        assertEquals("smb://h/s/Show", r.folder);
    }

    @Test public void badJsonIsNull() {
        assertNull(SkipMarks.fromJson(null));
        assertNull(SkipMarks.fromJson(""));
        assertNull(SkipMarks.fromJson("not json"));
        assertNull(SkipMarks.fromJson("{\"start\":5}"));
        SkipMarks r = SkipMarks.fromJson("{\"folder\":\"/x\"}");
        assertEquals(-1, r.startMs);
        assertTrue(r.auto);
        assertTrue(r.isEmpty());
    }

    @Test public void timeText() {
        assertEquals("1:05", SkipMarks.formatTime(65000));
        assertEquals("0:00", SkipMarks.formatTime(0));
        assertEquals("1:02:03", SkipMarks.formatTime(3723000));
        assertEquals("\u2014", SkipMarks.formatTime(-1));
        assertEquals(65000, SkipMarks.parseTime(" 1:05 "));
        assertEquals(45000, SkipMarks.parseTime("45"));
        assertEquals(3723000, SkipMarks.parseTime("1:02:03"));
        assertEquals(-1, SkipMarks.parseTime("1:75"));
        assertEquals(-1, SkipMarks.parseTime(""));
        assertEquals(-1, SkipMarks.parseTime("abc"));
    }

    @Test public void readinessAndSummary() {
        SkipMarks m = new SkipMarks();
        m.startMs = 65000;
        m.endMs = 69000;
        assertFalse(m.introReady());
        m.endMs = 155000;
        assertTrue(m.introReady());
        assertEquals("Intro 1:05\u20132:35", m.summary());
        m.creditsMs = 1300000;
        assertEquals("Intro 1:05\u20132:35 \u00B7 Credits 21:40", m.summary());
        assertEquals("No times saved", new SkipMarks().summary());
    }
}
