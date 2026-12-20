package neel.nex.player.modules.mediainfo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.view.View;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import neel.nex.player.modules.host.ModuleHost;

/** Media Info on the 5.2 NexModuleMediaInfo hook, against a recording
 *  fake host and fake Details part / player sheet: Details reads and
 *  shows, non-media gets nothing, errors offer Try again, a closed
 *  Details ignores late results, Video information uses the player. */
public class MediaInfoModuleTest {

    private final List<String> reads = new ArrayList<>();
    private final List<String> events = new ArrayList<>();
    private ModuleHost.DetailsCallback cb;
    private ModuleHost.MediaDetails playerDetails;
    private boolean alive = true;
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
        MediaInfoModule.parts = new MediaInfoModule.Parts() {
            @Override public Object create(Activity a, String name) {
                events.add("part " + name);
                return "part";
            }
            @Override public View view(Object part) { return null; }
            @Override public void show(Object part, String name, String summary, String hw,
                                       List<MediaFacts.Section> s) {
                events.add("partShow " + summary);
            }
            @Override public void error(Object part, String text, Runnable again) {
                events.add("partError " + text);
                retry = again;
            }
            @Override public boolean isAlive(Object part) { return alive; }
        };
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
            }
            @Override public boolean isOpen(Object s) { return true; }
            @Override public void dismissAll() { events.add("dismissAll"); }
        };
        MediaInfoModule.decoders = Collections.emptyList();
        m = new MediaInfoModule();
        m.onLoad(fake);
    }

    @After public void tearDown() {
        MediaInfoModule.parts = null;
        MediaInfoModule.sheets = null;
        MediaInfoModule.decoders = null;
    }

    @Test public void features() {
        assertEquals("details", m.detailsFeature());
        assertEquals("video-info", m.videoInfoFeature());
    }

    @Test public void notMediaNoView() {
        assertNull(m.createDetailsView(null, "/sdcard/notes.pdf", "notes.pdf"));
        assertTrue(reads.isEmpty());
        assertTrue(events.isEmpty());
    }

    @Test public void detailsReadsAndShows() {
        m.createDetailsView(null, "smb://nas/share/Movie.mkv", "Movie.mkv");
        assertEquals(Collections.singletonList("smb://nas/share/Movie.mkv"), reads);
        assertEquals("part Movie.mkv", events.get(0));
        cb.onDetails(movie(), null);
        assertEquals("partShow 1080p \u00b7 HEVC 10-bit \u00b7 5.1 E-AC-3", events.get(1));
    }

    @Test public void detailsErrorRetry() {
        m.createDetailsView(null, "/v/a.mkv", "a.mkv");
        cb.onDetails(null, "Can't read this file");
        assertEquals("partError Can't read this file", events.get(events.size() - 1));
        assertNotNull(retry);
        retry.run();
        assertEquals(2, reads.size());
        cb.onDetails(movie(), null);
        assertTrue(events.get(events.size() - 1).startsWith("partShow 1080p"));
    }

    @Test public void lateDetailsResultIgnored() {
        m.createDetailsView(null, "/v/a.mkv", "a.mkv");
        int before = events.size();
        alive = false;
        cb.onDetails(movie(), null);
        cb.onDetails(null, "Timed out");
        assertEquals(before, events.size());
    }

    @Test public void videoInfoUsesPlayer() {
        m.onPlayerScreenStart(null, "/v/Movie.mkv", "Movie.mkv");
        playerDetails = movie();
        assertTrue(m.onVideoInfo(null));
        assertEquals("open Movie.mkv", events.get(0));
        assertEquals("show 1080p \u00b7 HEVC 10-bit \u00b7 5.1 E-AC-3", events.get(1));
        assertTrue(reads.isEmpty());
    }

    @Test public void videoInfoNothingPlaying() {
        playerDetails = null;
        assertTrue(m.onVideoInfo(null));
        assertEquals("error Nothing playing", events.get(events.size() - 1));
    }

    @Test public void stopDismissesSheet() {
        m.onStop(1000, false);
        assertEquals("dismissAll", events.get(events.size() - 1));
    }
}
