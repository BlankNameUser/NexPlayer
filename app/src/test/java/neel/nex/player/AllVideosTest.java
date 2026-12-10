package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** All Videos: what is listed, the sort order, and search. */
public class AllVideosTest {
    private static final String ROOT = "/storage/emulated/0/";

    @Test public void deepFoldersAreListed() {
        // depth 5 — the 2.5.8 walk (depth <= 4) never reached it.
        assertTrue(VideoIndex.isListable(
                ROOT + "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/VID-1.mp4", ROOT));
    }

    @Test public void hiddenAndOutsideAreNotListed() {
        assertFalse(VideoIndex.isListable(ROOT + ".hidden/a.mp4", ROOT));
        assertFalse(VideoIndex.isListable(ROOT + "Movies/.thumbs/a.mp4", ROOT));
        assertFalse(VideoIndex.isListable("/storage/ABCD-1234/a.mp4", ROOT));
        assertFalse(VideoIndex.isListable(null, ROOT));
    }

    @Test public void sortsNewestFirstThenNaturalName() {
        List<VideoIndex.Entry> l = new ArrayList<>(Arrays.asList(
                entry("Ep10.mkv", 100), entry("Ep2.mkv", 100), entry("New.mkv", 500), entry("Old.mkv", 1)));
        VideoIndex.sortNewestFirst(l);
        assertEquals("New.mkv", l.get(0).item.name);
        assertEquals("Ep2.mkv", l.get(1).item.name);
        assertEquals("Ep10.mkv", l.get(2).item.name);
        assertEquals("Old.mkv", l.get(3).item.name);
    }

    @Test public void searchMatchesRawAndHumanizedNames() {
        List<MediaItem> src = Arrays.asList(
                item("Bleach.S04E10.mkv"), item("Monster_E01.mp4"), item("Other.mp4"));
        assertEquals(1, BrowserActivity.filterVideos(src, "bleach s04").size());
        assertEquals(1, BrowserActivity.filterVideos(src, "monster e01").size());
        assertEquals(3, BrowserActivity.filterVideos(src, "  ").size());
        assertEquals(0, BrowserActivity.filterVideos(src, "zzz").size());
        assertEquals(0, BrowserActivity.filterVideos(null, "a").size());
    }

    private static MediaItem item(String name) {
        return new MediaItem(name, ROOT + name, false, false, 0);
    }

    private static VideoIndex.Entry entry(String name, long t) {
        return new VideoIndex.Entry(item(name), t);
    }
}
