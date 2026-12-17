package neel.nex.player.modules.subtitles;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Subtitles module guards: secrets sealed with the module's own
 *  Keystore key, never the old app names, nothing logged. */
public class SubtitlesGuardTest {

    static String src(String name) throws Exception {
        String rel = "modules-src/subtitles/java/neel/nex/player/modules/subtitles/" + name;
        for (String c : new String[]{rel, "../" + rel}) {
            File f = new File(c);
            if (f.isFile()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("cannot locate " + rel);
        return "";
    }

    @Test public void secretsAreSealedWithModuleKey() throws Exception {
        String s = src("SubtitleSettings.java");
        assertTrue(s.contains("\"nexplayer-subtitles-key\""));
        assertTrue(s.contains("\"AndroidKeyStore\""));
        assertTrue(s.contains("\"AES/GCM/NoPadding\""));
        assertTrue(s.contains("\"nexplayer_subtitles\""));
        assertTrue(s.contains("deleteEntry"));
        assertTrue(s.contains("implements OpenSubtitlesClient.Secrets"));
        // Never the old app-side names (the app wipes those on start).
        assertFalse(s.contains("subtitle_module"));
        assertFalse(s.contains("Log."));
    }

    @Test public void oneDownloadRowGatedByItsFeature() {
        java.util.List<neel.nex.player.modules.host.NexModuleTrackActions.TrackAction> a =
                new SubtitlesModule().subtitleActions();
        org.junit.Assert.assertEquals(1, a.size());
        org.junit.Assert.assertEquals("download", a.get(0).id);
        org.junit.Assert.assertEquals("Download subtitles", a.get(0).label);
        org.junit.Assert.assertEquals("download", a.get(0).featureId);
    }

    @Test public void autoAttachIsGatedAndLocalOnly() throws Exception {
        String m = src("SubtitlesModule.java");
        assertTrue(m.contains("registerPlayerEvents(this)"));
        assertTrue(m.contains("implements NexModuleTrackActions, NexModuleSettings"));
        assertTrue(m.contains("ModuleHost.PlayerScreenEvents"));
        assertTrue(m.contains("featureEnabled(player, F_AUTO_ATTACH)"));
        assertTrue(m.contains("playerAddSubtitle"));
        assertTrue(m.contains("settings.wipe()"));
        // Auto re-attach never touches the network.
        int at = m.indexOf("onPlayerScreenStart");
        int end = m.indexOf("\n    }", at);
        assertFalse(m.substring(at, end).contains("OpenSubtitlesClient"));
    }

    @Test public void dialogWorksOffTheUiThread() throws Exception {
        String d = src("SubtitleDialog.java");
        assertTrue(d.contains("Executors"));
        assertTrue(d.contains("runOnUiThread"));
        assertTrue(d.contains("movieHash"));
        assertTrue(d.contains("playerAddSubtitle"));
    }

    @Test public void settingsPageHasHowToAndCleanup() throws Exception {
        String v = src("SubtitleSettingsView.java");
        assertTrue(v.contains("API consumers"));
        assertTrue(v.contains("Delete selected"));
        assertTrue(v.contains("Clean all"));
    }

    @Test public void noCleartextAnywhere() throws Exception {
        for (String f : new String[]{"SubtitlesModule.java", "SubtitleDialog.java",
                "SubtitleSettingsView.java", "SubtitleSettings.java",
                "OpenSubtitlesClient.java", "SubtitleIndex.java", "SubtitleText.java"}) {
            assertFalse(f, src(f).contains("http://"));
        }
    }

    @Test public void moduleDataExcludedFromBackupAndTransfer() throws Exception {
        String b = null, d = null;
        for (String root : new String[]{"src/main/res/xml/", "app/src/main/res/xml/"}) {
            File f = new File(root + "backup_rules.xml");
            if (f.isFile()) {
                b = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                d = new String(Files.readAllBytes(new File(root + "data_extraction_rules.xml").toPath()),
                        StandardCharsets.UTF_8);
            }
        }
        assertTrue(b != null);
        assertTrue(b.contains("path=\"nexplayer_subtitles.xml\""));
        assertTrue(b.contains("<exclude domain=\"file\" path=\"subtitles/\" />"));
        org.junit.Assert.assertEquals(2, d.split("path=\"nexplayer_subtitles.xml\"", -1).length - 1);
        org.junit.Assert.assertEquals(2, d.split("path=\"subtitles/\"", -1).length - 1);
    }
}
