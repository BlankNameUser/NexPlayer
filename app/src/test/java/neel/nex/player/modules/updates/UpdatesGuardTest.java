package neel.nex.player.modules.updates;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Updates module guards: HTTPS + official repo only, installs only
 *  through the host's self-update call, daily check off the main
 *  thread, no host internals. */
public class UpdatesGuardTest {
    static final String[] FILES = {"UpdateCheck.java", "UpdateState.java", "DailyCheck.java",
            "UpdateDownloader.java", "UpdatesModule.java", "UpdatesScreen.java",
            "UpdatesSettingsView.java"};

    static String src(String name) throws Exception {
        String rel = "modules-src/updates/java/neel/nex/player/modules/updates/" + name;
        for (String c : new String[]{rel, "../" + rel}) {
            File f = new File(c);
            if (f.isFile()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("cannot locate " + rel);
        return "";
    }

    static String file(String rel) throws Exception {
        for (String c : new String[]{rel, "../" + rel, "app/" + rel}) {
            File f = new File(c);
            if (f.isFile()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("cannot locate " + rel);
        return "";
    }

    @Test public void packScriptManifest() throws Exception {
        String s = file("tools/pack-updates-nx.sh");
        assertTrue(s.contains("\"id\": \"neel.nex.updates\""));
        assertTrue(s.contains("\"minHost\": 77"));
        assertTrue(s.contains("\"permissions\": [\"app-update\"]"));
        assertTrue(s.contains("\"id\": \"daily-check\""));
        assertTrue(s.contains("\"id\": \"install\""));
        assertTrue(s.contains("\"entry\": \"neel.nex.player.modules.updates.UpdatesModule\""));
        assertTrue(s.contains("nx-test-kit/7-updates"));
        assertTrue(s.contains("updates-1.0.1.nx"));
        assertTrue(s.contains("--v2"));
    }

    @Test public void backupExcludesUpdates() throws Exception {
        for (String rel : new String[]{"src/main/res/xml/backup_rules.xml",
                "src/main/res/xml/data_extraction_rules.xml"}) {
            String x = file(rel);
            assertTrue(rel, x.contains("path=\"nexplayer_updates.xml\""));
            assertTrue(rel, x.contains("path=\"updates/\""));
        }
    }

    @Test public void onlyHttpsAndOfficialRepo() throws Exception {
        for (String f : FILES) assertFalse(f, src(f).contains("http://"));
        assertTrue(src("UpdateCheck.java").contains(
                "\"https://api.github.com/repos/BlankNameUser/NexPlayer/releases/latest\""));
    }

    @Test public void installGoesThroughHost() throws Exception {
        String s = src("UpdatesScreen.java");
        assertTrue(s.contains("installAppUpdate("));
        for (String f : FILES) {
            assertFalse(f, src(f).contains("application/vnd.android.package-archive"));
            assertFalse(f, src(f).contains("FileProvider"));
        }
    }

    @Test public void dailyCheckOffThread() throws Exception {
        String m = src("UpdatesModule.java");
        assertTrue(m.contains("ModuleHost.AppEvents"));
        int at = m.indexOf("public void onAppStart(");
        assertTrue(at >= 0);
        String body = m.substring(at, m.indexOf("\n    }", at));
        assertTrue(body.contains("featureEnabled(app, F_DAILY)"));
        assertTrue(body.contains("new Thread(") || body.contains("execute("));
        assertTrue(m.contains("F_DAILY = \"daily-check\""));
        assertTrue(m.contains("F_INSTALL = \"install\""));
    }

    @Test public void noHostInternals() throws Exception {
        Pattern imp = Pattern.compile("neel\\.nex\\.player\\.([A-Za-z0-9_.]+)");
        for (String f : FILES) {
            Matcher m = imp.matcher(src(f));
            while (m.find()) {
                String ref = m.group(1);
                assertTrue(f + " -> " + ref, ref.startsWith("modules.host.")
                        || ref.startsWith("modules.updates"));
            }
        }
    }
}
