package neel.nex.player.modules.host;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Modules are compiled outside the APK and linked at runtime, so
 *  every contract type they implement or call must survive R8 with
 *  its name. A new contract interface without a keep rule works in
 *  debug and breaks every module in release. */
public class ContractKeepRulesTest {
    private static String rules() throws Exception {
        File f = new File("proguard-rules.pro");
        if (!f.exists()) f = new File("app/proguard-rules.pro");
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static void assertKept(String rules, String type) {
        assertTrue("missing -keep for " + type,
                rules.contains("-keep public interface neel.nex.player.modules.host." + type + " { *; }"));
    }

    @Test public void moduleFacingInterfacesAreKept() throws Exception {
        String r = rules();
        assertKept(r, "ModuleHost");
        assertKept(r, "NexModule");
        assertKept(r, "NexModulePlayerControls");
        assertKept(r, "NexModuleBrowser");
        assertKept(r, "NexModuleSettings");
        assertKept(r, "NexModuleTrackActions");
        assertKept(r, "NexModuleItemActions");
        assertKept(r, "NexModuleMediaInfo");
        assertKept(r, "NexModuleNetworkSource");
    }

    @Test public void nestedContractClassesAreKept() throws Exception {
        String r = rules();
        assertTrue(r.contains("-keep public class neel.nex.player.modules.host.ModuleHost$* { *; }"));
        // 5.1 nested interfaces (AppEvents, PlayerEvents, ...) need the
        // interface form of the wildcard rule.
        assertTrue(r.contains("-keep public interface neel.nex.player.modules.host.ModuleHost$* { *; }"));
        assertTrue(r.contains("-keep public class neel.nex.player.modules.host.NexModulePlayerControls$* { *; }"));
        assertTrue(r.contains("-keep public class neel.nex.player.modules.host.NexModuleTrackActions$* { *; }"));
        assertTrue(r.contains("-keep public class neel.nex.player.modules.host.NexModuleItemActions$* { *; }"));
        // 5.3: NetworkRow is nested in NexModuleNetworkSource.
        assertTrue(r.contains("-keep public class neel.nex.player.modules.host.NexModuleNetworkSource$* { *; }"));
    }
}
