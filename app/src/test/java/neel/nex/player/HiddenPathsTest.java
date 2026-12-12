package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

/** 4.5.2: hidden (dot) path detection for folder privacy. */
public class HiddenPathsTest {

    @Test public void localDotSegmentsAreHidden() {
        assertTrue(HiddenPaths.isHidden("/storage/emulated/0/.hidden/movie.mkv"));
        assertTrue(HiddenPaths.isHidden("/storage/emulated/0/Movies/.thumbs/a.mp4"));
        assertTrue(HiddenPaths.isHidden("/storage/emulated/0/Movies/.movie.mkv"));
        assertTrue(HiddenPaths.isHidden("/storage/emulated/0/.hidden"));
    }

    @Test public void normalPathsAreNotHidden() {
        assertFalse(HiddenPaths.isHidden("/storage/emulated/0/Movies/Movie.Name.2026.mkv"));
        assertFalse(HiddenPaths.isHidden("/storage/emulated/0/Android/media/com.whatsapp/a.mp4"));
        assertFalse(HiddenPaths.isHidden("/storage/emulated/0/Movies/..hidden/a.mp4".replace("..hidden", "a..b")));
        assertFalse(HiddenPaths.isHidden(null));
        assertFalse(HiddenPaths.isHidden(""));
        assertFalse(HiddenPaths.isHidden("/storage/emulated/0/./Movies/a.mp4"));
        assertFalse(HiddenPaths.isHidden("/storage/emulated/0/Movies/../Movies/a.mp4"));
    }

    @Test public void smbPathsIgnoreHostAndCredentials() {
        assertTrue(HiddenPaths.isHidden("smb://nas/share/.hidden/ep.mkv"));
        assertTrue(HiddenPaths.isHidden("smb://nas/.share/ep.mkv"));
        assertTrue(HiddenPaths.isHidden("smb://user:pass@nas/share/.hidden/ep.mkv"));
        assertFalse(HiddenPaths.isHidden("smb://nas.local/share/Movie.Name.mkv"));
        assertFalse(HiddenPaths.isHidden("smb://.nas/share/ep.mkv"));
        assertFalse(HiddenPaths.isHidden("smb://nas"));
        assertFalse(HiddenPaths.isHidden("smb://nas/"));
    }

    @Test public void encodedSegmentsAreDecodedForDetection() {
        assertTrue(HiddenPaths.isHidden("smb://nas/share/%2Ehidden/ep.mkv"));
        assertTrue(HiddenPaths.isHidden("smb://nas/share/.hidden%20name/ep.mkv"));
        assertTrue(HiddenPaths.isHidden("content://media/external/video/%2Ehidden%2Fep.mkv".replace("%2F", "/")));
        assertFalse(HiddenPaths.isHidden("smb://nas/share/Movie%2EName/ep.mkv"));
        assertFalse(HiddenPaths.isHidden("/storage/emulated/0/Movies/100%.mkv"));
    }

    @Test public void filterOutKeepsOrderAndVisibleOnly() {
        List<MediaItem> src = Arrays.asList(
                new MediaItem("a.mkv", "/sd/Movies/a.mkv", false, false, 0),
                new MediaItem("b.mkv", "/sd/.hidden/b.mkv", false, false, 0),
                new MediaItem("c.mkv", "smb://nas/share/c.mkv", false, true, 0),
                new MediaItem("d.mkv", "smb://nas/share/.x/d.mkv", false, true, 0));
        List<MediaItem> out = HiddenPaths.filterOut(src);
        assertEquals(2, out.size());
        assertEquals("a.mkv", out.get(0).name);
        assertEquals("c.mkv", out.get(1).name);
        assertEquals(0, HiddenPaths.filterOut(null).size());
    }
}
