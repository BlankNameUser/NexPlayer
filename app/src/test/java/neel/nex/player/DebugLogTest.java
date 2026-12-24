package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Paths;

import org.junit.Test;

/** 6.0.3 verbose logging: flag commits synchronously,
 *  enabling seeds vlc.log, Save/Share bundles the cast
 *  logs while verbose is on instead of saying "enable
 *  verbose" after cast playback. Plus the cast portrait
 *  latch and circular play button guards. */
public class DebugLogTest {

    private static String read(String path) throws Exception {
        return new String(Files.readAllBytes(Paths.get(path)));
    }

    @Test public void sectionsJoinWithoutBareHeaders() {
        StringBuilder sb = new StringBuilder();
        DebugLog.appendSection(sb, "vlc.log", "line1\n");
        DebugLog.appendSection(sb, "cast-vlc.log", "");
        DebugLog.appendSection(sb, "cast-stage.log", "stage=x");
        assertEquals("===== vlc.log =====\nline1\n\n"
                + "===== cast-stage.log =====\nstage=x\n",
                sb.toString());
    }

    @Test public void verboseFlagCommitsAndSeeds()
            throws Exception {
        String prefs = read(
                "src/main/java/neel/nex/player/Prefs.java");
        assertTrue(prefs.contains(
                "putBoolean(KEY_VERBOSE, v).commit()"));
        String adv = read("src/main/java/neel/nex/player/"
                + "SettingsAdvancedChunk.java");
        assertTrue(adv.contains("DebugLog.ensureSeed"));
        String app = read(
                "src/main/java/neel/nex/player/NexPlayerApp.java");
        assertTrue(app.contains("DebugLog.ensureSeed(this)"));
    }

    @Test public void saveBundlesCastLogsWhenVerbose()
            throws Exception {
        String log = read(
                "src/main/java/neel/nex/player/DebugLog.java");
        assertTrue(log.contains("CAST"));
        assertTrue(log.contains("if (verbose)"));
        assertTrue(log.contains("SecUtil.redact"));
        String about = read(
                "src/main/java/neel/nex/player/AboutActivity.java");
        assertTrue(about.contains("DebugLog.hasSaveable(this)"));
        assertTrue(about.contains("DebugLog.combinedText(this)"));
        assertFalse(about.contains("logFile().exists()"));
    }

    @Test public void minimalEngineKeepsVerbose()
            throws Exception {
        String engine = read("src/main/java/neel/nex/player/"
                + "PlayerEngineChunk.java");
        // Full set + minimal fallback both add the set.
        int first = engine.indexOf("addVerboseOptions(options);");
        int second = engine.indexOf("addVerboseOptions(options);",
                first + 1);
        assertTrue(first >= 0 && second > first);
    }

    @Test public void castNeverRequestsLandscape()
            throws Exception {
        String manifest = read("src/main/AndroidManifest.xml");
        int player = manifest.indexOf(".PlayerActivity");
        String block = manifest.substring(player,
                manifest.indexOf("</activity>", player));
        assertFalse(block.contains("screenOrientation"));
        String activity = read("src/main/java/neel/nex/player/"
                + "PlayerActivity.java");
        int extras = activity.indexOf(
                "applyIntentExtras(getIntent());");
        int latch = activity.indexOf("castPortraitLatch =");
        int orient = activity.indexOf("applyOrientation();",
                latch);
        assertTrue(extras >= 0 && latch > extras
                && orient > latch);
        String layout = read("src/main/java/neel/nex/player/"
                + "PlayerLayoutChunk.java");
        assertTrue(layout.contains(
                "castMode != null || castPortraitLatch"));
    }

    @Test public void castPlayButtonIsCircularOnly()
            throws Exception {
        String ui = read(
                "src/main/java/neel/nex/player/PlayerCastUi.java");
        assertTrue(ui.contains("styleCircularPlayPause"));
        // 6.0.4: one canvas circle clip over every
        // layer; no outline clip (square raster edge
        // at zoom-out on device).
        assertTrue(ui.contains("CirclePlayPauseButton"));
        assertTrue(ui.contains("canvas.clipPath(circle)"));
        assertTrue(ui.contains("drawCircle"));
        assertTrue(ui.contains("setClipToOutline(false)"));
        assertTrue(ui.contains("setBackground(null)"));
        assertTrue(ui.contains("setClipChildren(false)"));
        assertTrue(ui.contains("RippleDrawable"));
        assertTrue(ui.contains("setStateListAnimator(null)"));
        assertTrue(ui.contains("setElevation(0f)"));
    }
}
