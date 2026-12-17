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
}
