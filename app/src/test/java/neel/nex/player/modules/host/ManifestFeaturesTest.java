package neel.nex.player.modules.host;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.IOException;

/** Contract v1 additions (MODULES_PLAN 2.4, 2.6): "minHost" and the
 *  per-module "features" list that the host shows as switches. */
public class ManifestFeaturesTest {

    private static final String BASE =
            "\"id\":\"neel.nex.playercontrols\",\"name\":\"Player Controls\","
            + "\"version\":\"1.0.0\",\"versionCode\":1,\"contract\":1,"
            + "\"entry\":\"a.b.Entry\",\"author\":\"NexPlayer\"";

    private static NxPackage.Manifest parse(String json) throws IOException {
        NxPackage.Manifest m = NxPackage.parseManifest(json);
        NxPackage.validateManifest(m);
        return m;
    }

    private static String feature(String id, String name, boolean def) {
        return "{\"id\":\"" + id + "\",\"name\":\"" + name + "\",\"default\":" + def + "}";
    }

    private static void assertRefused(String json) {
        try {
            parse(json);
            fail("manifest should be refused: " + json);
        } catch (IOException expected) {
            // refused, as it should be
        }
    }

    @Test public void featuresAreParsedInOrderWithDefaults() throws Exception {
        NxPackage.Manifest m = parse("{" + BASE + ",\"features\":["
                + feature("brightness", "Brightness swipe", true) + ","
                + feature("volume", "Volume swipe", true) + ","
                + feature("lock", "Lock button", false) + "]}");
        assertEquals(3, m.features.size());
        assertEquals("brightness", m.features.get(0).id);
        assertEquals("Brightness swipe", m.features.get(0).name);
        assertTrue(m.features.get(0).enabledByDefault);
        assertEquals("lock", m.features.get(2).id);
        assertFalse(m.features.get(2).enabledByDefault);
    }

    @Test public void featureKeysDoNotLeakIntoTopLevelFields() throws Exception {
        // The flat reader takes the first "id"/"name" it sees; a
        // features list written first must not replace the module's.
        NxPackage.Manifest m = parse("{\"features\":["
                + feature("volume", "Volume swipe", true) + "]," + BASE + "}");
        assertEquals("neel.nex.playercontrols", m.id);
        assertEquals("Player Controls", m.name);
        assertEquals(1, m.features.size());
        assertEquals("volume", m.features.get(0).id);
    }

    @Test public void moduleWithoutFeaturesHasEmptyList() throws Exception {
        assertTrue(parse("{" + BASE + "}").features.isEmpty());
    }

    @Test public void missingDefaultMeansOn() throws Exception {
        NxPackage.Manifest m = parse("{" + BASE
                + ",\"features\":[{\"id\":\"lock\",\"name\":\"Lock button\"}]}");
        assertTrue(m.features.get(0).enabledByDefault);
    }

    @Test public void invalidFeatureIdRefused() {
        assertRefused("{" + BASE + ",\"features\":[" + feature("Bad Id", "x", true) + "]}");
        assertRefused("{" + BASE + ",\"features\":[" + feature("", "x", true) + "]}");
        assertRefused("{" + BASE + ",\"features\":["
                + feature("a234567890123456789012345678901234", "x", true) + "]}");
    }

    @Test public void duplicateFeatureIdRefused() {
        assertRefused("{" + BASE + ",\"features\":[" + feature("lock", "A", true)
                + "," + feature("lock", "B", true) + "]}");
    }

    @Test public void featureWithoutNameRefused() {
        assertRefused("{" + BASE + ",\"features\":[{\"id\":\"lock\"}]}");
    }

    @Test public void moreThanSixteenFeaturesRefused() {
        StringBuilder sb = new StringBuilder("{" + BASE + ",\"features\":[");
        for (int i = 0; i < 17; i++) {
            if (i > 0) sb.append(',');
            sb.append(feature("f" + i, "Feature " + i, true));
        }
        assertRefused(sb.append("]}").toString());
    }

    @Test public void unterminatedFeaturesRefused() {
        assertRefused("{" + BASE + ",\"features\":[" + feature("lock", "Lock", true) + "}");
    }

    @Test public void minHostAboveRunningAppRefused() throws Exception {
        NxPackage.Manifest m = parse("{" + BASE + ",\"minHost\":80}");
        assertEquals(80, m.minHost);
        try {
            NxPackage.checkHost(m, 79);
            fail("module needing a newer app must be refused");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("newer"));
        }
    }

    @Test public void minHostAtOrBelowRunningAppAccepted() throws Exception {
        NxPackage.checkHost(parse("{" + BASE + ",\"minHost\":80}"), 80);
        NxPackage.checkHost(parse("{" + BASE + "}"), 1);
    }
}
