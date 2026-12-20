package neel.nex.player.modules.mediainfo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NexModuleItemActions;
import neel.nex.player.modules.host.NexModulePlayerControls;

/** Media Info against a recording fake host and a fake sheet: the ⋮ row
 *  reads and shows, non-media files are not read, errors offer Try
 *  again, a closed sheet ignores late results, the player button uses
 *  what the player has. */
public class MediaInfoModuleTest {

    private final List<String> reads = new ArrayList<>();
    private final List<String> events = new ArrayList<>();
    private ModuleHost.DetailsCallback cb;
    private ModuleHost.MediaDetails playerDetails;
    private boolean open = true;
    private Runnable retry;
    private MediaInfoModule m;

    static ModuleHost.MediaDetails movie() {
        return MediaFactsTest.details("MKV", MediaFactsTest.video("hevc", 2, 1920, 1080),
                MediaFactsTest.audio("eac3", "eng", 6, 48000, 640000));
    }

    @Before public void setUp() {
        ModuleHost fake = (ModuleHost) Proxy.newProxyInstance(
                ModuleHost.class.getClassLoader(), new Class<?>[]{ModuleHost.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "readMediaDetails":
                            reads.add((String) args[1]);
                            cb = (ModuleHost.DetailsCallback) args[2];
                            return null;
                        case "playerMediaDetails": return playerDetails;
                        default: break;
                    }
                    Class<?> r = method.getReturnType();
                    if (r == boolean.class) return true;
                    if (r == long.class) return 0L;
                    if (r == int.class) return 0;
                    return null;
                });
        MediaInfoModule.sheets = new MediaInfoModule.Sheets() {
            @Override public Object open(Activity a, String name) {
                events.add("open " + name);
                return "sheet";
            }
            @Override public void show(Object s, String name, String summary, String hw,
                                       List<MediaFacts.Section> sec) {
                events.add("show " + summary);
            }
            @Override public void error(Object s, String text, Runnable again) {
                events.add("error " + text);
                retry = again;
            }
            @Override public boolean isOpen(Object s) { return open; }
        };
        MediaInfoModule.decoders = Collections.emptyList();
        m = new MediaInfoModule();
        m.onLoad(fake);
    }

    @After public void tearDown() {
        MediaInfoModule.sheets = null;
        MediaInfoModule.decoders = null;
    }

    @Test public void itemActionRow() {
        List<NexModuleItemActions.ItemAction> a = m.itemActions();
        assertEquals(1, a.size());
        NexModuleItemActions.ItemAction x = a.get(0);
        assertEquals("info", x.id);
        assertEquals("Media info", x.label);
        assertEquals("info.png", x.iconAsset);
        assertEquals("menu", x.featureId);
        assertTrue(x.files);
        assertFalse(x.folders);
    }

    @Test public void toolButton() {
        List<NexModulePlayerControls.ToolButton> b = m.playerToolButtons();
        assertEquals(1, b.size());
        assertEquals("info", b.get(0).id);
        assertEquals("Media info", b.get(0).label);
        assertEquals("info.png", b.get(0).iconAsset);
        assertEquals("player", b.get(0).featureId);
        assertNull(b.get(0).replaces);
        assertNull(m.playerDragFeature(NexModulePlayerControls.SIDE_LEFT));
    }

    @Test public void menuReadsAndShows() {
        m.onItemAction(null, "info", "smb://nas/share/Movie.mkv", false, "Movie.mkv", null);
        assertEquals(Collections.singletonList("smb://nas/share/Movie.mkv"), reads);
        assertEquals("open Movie.mkv", events.get(0));
        cb.onDetails(movie(), null);
        assertEquals("show 1080p \u00b7 HEVC 10-bit \u00b7 5.1 E-AC-3", events.get(1));
    }

    @Test public void notMediaNoRead() {
        m.onItemAction(null, "info", "/sdcard/notes.pdf", false, "notes.pdf", null);
        assertTrue(reads.isEmpty());
        assertEquals("error Not a video or audio file", events.get(events.size() - 1));
    }

    @Test public void readErrorOffersRetry() {
        m.onItemAction(null, "info", "/v/a.mkv", false, "a.mkv", null);
        cb.onDetails(null, "Can't read this file");
        assertEquals("error Can't read this file", events.get(events.size() - 1));
        assertNotNull(retry);
        retry.run();
        assertEquals(2, reads.size());
        cb.onDetails(movie(), null);
        assertTrue(events.get(events.size() - 1).startsWith("show 1080p"));
    }

    @Test public void lateResultAfterCloseIgnored() {
        m.onItemAction(null, "info", "/v/a.mkv", false, "a.mkv", null);
        int before = events.size();
        open = false;
        cb.onDetails(movie(), null);
        cb.onDetails(null, "Timed out");
        assertEquals(before, events.size());
    }

    @Test public void playerButtonUsesPlayerDetails() {
        m.onPlayerScreenStart(null, "/v/Movie.mkv", "Movie.mkv");
        playerDetails = movie();
        m.onToolButton(null, "info");
        assertEquals("open Movie.mkv", events.get(0));
        assertEquals("show 1080p \u00b7 HEVC 10-bit \u00b7 5.1 E-AC-3", events.get(1));
        assertTrue(reads.isEmpty());
    }

    @Test public void playerNothingPlaying() {
        playerDetails = null;
        m.onToolButton(null, "info");
        assertEquals("error Nothing playing", events.get(events.size() - 1));
    }
}
