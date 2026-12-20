package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import neel.nex.player.modules.host.NexModule;
import neel.nex.player.modules.host.NexModuleMediaInfo;

/** 5.2 Media Info slot: who serves Details and Video information. */
public class MediaInfoSlotsTest {

    private final Set<String> off = new HashSet<>();
    private final PlayerModuleSlots.FeatureCheck check =
            (id, f) -> !off.contains(id + "/" + f);

    static NexModuleMediaInfo serving(String details, String video, boolean throwing) {
        return (NexModuleMediaInfo) Proxy.newProxyInstance(
                NexModuleMediaInfo.class.getClassLoader(),
                new Class<?>[]{NexModuleMediaInfo.class},
                (p, m, a) -> {
                    if (throwing) throw new IllegalStateException("boom");
                    switch (m.getName()) {
                        case "detailsFeature": return details;
                        case "videoInfoFeature": return video;
                        case "hashCode": return System.identityHashCode(p);
                        case "equals": return p == a[0];
                        default: break;
                    }
                    Class<?> r = m.getReturnType();
                    if (r == boolean.class) return false;
                    if (r == int.class) return 0;
                    return null;
                });
    }

    static MediaInfoSlots.Entry entry(String id, NexModule m, String... perms) {
        return new MediaInfoSlots.Entry(id, Arrays.asList(perms), m);
    }

    @Test public void noModuleNoSlot() {
        assertNull(MediaInfoSlots.pick(Collections.emptyList(), check,
                MediaInfoSlots.Kind.DETAILS));
    }

    @Test public void firstWithFeatureWins() {
        NexModuleMediaInfo a = serving("details", "video-info", false);
        NexModuleMediaInfo b = serving("details", "video-info", false);
        List<MediaInfoSlots.Entry> l = Arrays.asList(
                entry("a", a, "media-info"), entry("b", b, "media-info"));
        assertSame(a, MediaInfoSlots.pick(l, check, MediaInfoSlots.Kind.DETAILS));
        off.add("a/details");
        assertSame(b, MediaInfoSlots.pick(l, check, MediaInfoSlots.Kind.DETAILS));
        assertSame(a, MediaInfoSlots.pick(l, check, MediaInfoSlots.Kind.VIDEO_INFO));
    }

    @Test public void featureOffSkipped() {
        off.add("a/video-info");
        assertNull(MediaInfoSlots.pick(Collections.singletonList(
                entry("a", serving("details", "video-info", false), "media-info")),
                check, MediaInfoSlots.Kind.VIDEO_INFO));
    }

    @Test public void permissionRequired() {
        assertNull(MediaInfoSlots.pick(Collections.singletonList(
                entry("a", serving("details", "video-info", false), "player-events")),
                check, MediaInfoSlots.Kind.DETAILS));
    }

    @Test public void nonImplementerSkipped() {
        NexModule plain = (NexModule) Proxy.newProxyInstance(NexModule.class.getClassLoader(),
                new Class<?>[]{NexModule.class}, (p, m, a) -> null);
        assertNull(MediaInfoSlots.pick(Collections.singletonList(
                entry("a", plain, "media-info")), check, MediaInfoSlots.Kind.DETAILS));
    }

    @Test public void nullFeatureSkipped() {
        NexModuleMediaInfo a = serving(null, "video-info", false);
        List<MediaInfoSlots.Entry> l = Collections.singletonList(entry("a", a, "media-info"));
        assertNull(MediaInfoSlots.pick(l, check, MediaInfoSlots.Kind.DETAILS));
        assertSame(a, MediaInfoSlots.pick(l, check, MediaInfoSlots.Kind.VIDEO_INFO));
    }

    @Test public void throwingModuleFallsBack() {
        NexModuleMediaInfo good = serving("details", "video-info", false);
        assertSame(good, MediaInfoSlots.pick(Arrays.asList(
                entry("bad", serving("details", "video-info", true), "media-info"),
                entry("good", good, "media-info")), check, MediaInfoSlots.Kind.DETAILS));
    }

    @Test public void smbUriSanitized() {
        assertEquals("smb://nas/s/a.mkv",
                ItemActionSlots.moduleUri("smb://u:p@nas/s/a.mkv?x#y", true));
        assertEquals("/sdcard/a.mkv", ItemActionSlots.moduleUri("/sdcard/a.mkv", false));
    }
}
