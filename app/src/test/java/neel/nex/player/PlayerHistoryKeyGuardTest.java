package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Regression guard for the historyKey deletion (TV 4.5.5 port).
 *
 *  applyIntentExtras needs a real Intent, so it cannot run on the
 *  JVM without Robolectric (not in this tree). The bug was a deleted
 *  source line, so this test pins that line in the source — the
 *  grep-assert form — plus the stripCredentials behaviour it relies
 *  on. It also pins the aspect poison: player.setScale( flips
 *  libVLC into custom-scale mode and undoes setVideoScale, so no
 *  player chunk may call it (comments mentioning it are stripped
 *  before the check). */
public class PlayerHistoryKeyGuardTest {

    private static String source(String fileName) throws Exception {
        String rel = "src/main/java/neel/nex/player/" + fileName;
        String[] candidates = {
                rel,
                "app/" + rel,
                "../app/" + rel,
                "nexplayer/app/" + rel,
        };
        for (String c : candidates) {
            File f = new File(c);
            if (f.isFile()) {
                return new String(Files.readAllBytes(f.toPath()),
                        StandardCharsets.UTF_8);
            }
        }
        fail("cannot locate " + fileName + " from working dir "
                + new File(".").getAbsolutePath());
        return "";
    }

    /** Remove // and block comments so prose about a call does not
     *  trip the call check. Good enough for these sources (no
     *  comment markers inside string literals on the checked lines). */
    private static String stripComments(String s) {
        s = s.replaceAll("(?s)/\\*.*?\\*/", "");
        return s.replaceAll("(?m)//.*$", "");
    }

    @Test public void applyIntentExtrasAssignsHistoryKey() throws Exception {
        String code = stripComments(source("PlayerActivity.java"));
        int start = code.indexOf("void applyIntentExtras");
        assertTrue("applyIntentExtras not found", start >= 0);
        int end = code.indexOf("\n    }", start);
        assertTrue("applyIntentExtras end not found", end > start);
        String body = code.substring(start, end);
        assertTrue("historyKey assignment deleted again — save/"
                        + "resume/up-next/track memory would no-op",
                body.contains("SmbClient.stripCredentials(playUri)"));
    }

    @Test public void noPlayerChunkCallsSetScale() throws Exception {
        String[] chunks = {
                "PlayerActivity.java", "PlayerDialogsChunk.java",
                "PlayerReturnChunk.java", "PlayerStartChunk.java",
                "PlayerPanelChunk.java", "PlayerLifecycleChunk.java",
        };
        for (String chunk : chunks) {
            String code = stripComments(source(chunk));
            assertFalse(chunk + " calls .setScale( — custom-scale mode "
                    + "undoes setVideoScale (aspect no-op)",
                    code.contains(".setScale("));
            assertFalse(chunk + " calls .setAspectRatio( by hand — "
                    + "applyAspectMode owns the native aspect",
                    code.contains(".setAspectRatio("));
        }
    }

    /** 4.5.6: the Playback history toggle hides the Continue
     *  watching card only — recording/resume must never consult it. */
    @Test public void historyToggleNeverBlocksRecording() throws Exception {
        assertFalse("video save gated by history toggle again",
                stripComments(source("PlayerReturnChunk.java"))
                        .contains("historyEnabled"));
        assertFalse("audio save gated by history toggle again",
                stripComments(source("AudioNotifyChunk.java"))
                        .contains("historyEnabled"));
        assertTrue("Continue watching card no longer gated by toggle",
                stripComments(source("HomeContinueChunk.java"))
                        .contains("prefs.historyEnabled()"));
    }

    @Test public void stripCredentialsKeysHistorySafely() {
        assertEquals("smb://host/share/movie.mkv",
                SmbClient.stripCredentials("smb://user:pass@host/share/movie.mkv"));
        assertEquals("smb://host/share/movie.mkv",
                SmbClient.stripCredentials("smb://host/share/movie.mkv"));
        assertEquals("/storage/emulated/0/Movies/a@b.mkv",
                SmbClient.stripCredentials("/storage/emulated/0/Movies/a@b.mkv"));
        assertNull(SmbClient.stripCredentials(null));
    }

    /** 16:9 fix: applyAspectMode (PlayerStateChunk, the one allowed
     *  place) must set the native "16:9" override in 16:9 mode and
     *  clear it otherwise; no chunk may call setScale. */
    @Test public void aspectModeAppliesNative169Override() throws Exception {
        String state = stripComments(source("PlayerStateChunk.java"));
        assertTrue(state.contains("player.setVideoScale(ASPECTS[aspectIndex]);"));
        assertTrue(state.contains("player.setAspectRatio("));
        assertTrue(state.contains("\"16:9\""));
        assertFalse(state.contains(".setScale("));
        for (String chunk : new String[]{"PlayerDialogsChunk.java",
                "PlayerStartChunk.java", "PlayerReturnChunk.java"}) {
            assertTrue(chunk + " must route through applyAspectMode",
                    stripComments(source(chunk)).contains("applyAspectMode();"));
        }
    }

    /** Save debug log: redacted copy to Downloads with a stamped
     *  NexPlayer- name via MediaStore; raw log never written out. */
    @Test public void saveLogIsRedactedStampedDownloads() throws Exception {
        String about = stripComments(source("AboutActivity.java"));
        assertTrue(about.contains("MediaStore.Downloads.EXTERNAL_CONTENT_URI"));
        assertTrue(about.contains("DebugLog.combinedText("));
        assertTrue(stripComments(source("DebugLog.java")).contains("SecUtil.redact("));
        assertTrue(about.contains("NexPlayer-"));
        assertTrue(about.contains("yyyyMMdd-HHmmss"));
    }

    /** Paused-seek audio loss (5.0.4): preview must never capture
     *  the previous preview's mute (0) as the restore volume —
     *  rapid seek fwd+back while paused went permanently silent.
     *  Manual resume re-asserts volume 100 and a deselected
     *  remembered audio track. OpenSL ES is the phone default for
     *  unset preference; saved choice preserved by safeString. */
    @Test public void pausedSeekNeverCapturesMuteAndOpenslesDefault()
            throws Exception {
        String controls = stripComments(source("PlayerControlsChunk.java"));
        assertTrue(controls.contains(
                "previewVolume = startupMuted ? 0 : (v > 0 ? v : 100)"));
        assertFalse(controls.contains("previewVolume = v >= 0"));
        assertTrue(controls.contains("player.setVolume(100)"));
        assertTrue(controls.contains("reassertAudioTrackIfDeselected()"));
        assertTrue(controls.contains("player.getAudioTrack() != -1"));
        String prefs = stripComments(source("PrefsSettingsChunk.java"));
        assertTrue(prefs.contains(
                "safeString(sp, KEY_AUDIO, \"opensles\")"));
    }

    /** Startup-silence fix (5.3.1, TV 5.0.4 ported): startup mute
     *  must never capture a transient 0 volume (audio output not
     *  yet primed over SMB) and restore it on Playing; restore
     *  re-asserts 100 unless audio is deliberately off. */
    @Test public void startupVolumeNeverCapturesZero()
            throws Exception {
        String start = stripComments(source("PlayerStartChunk.java"));
        assertTrue(start.contains("startupVolume = v > 0 ? v : 100"));
        assertFalse(start.contains("startupVolume = v >= 0"));
        String match = stripComments(
                source("PlayerTrackMatchChunk.java"));
        assertTrue(match.contains(
                "int target = audioOff ? startupVolume : 100"));
        assertTrue(match.contains("TrackPrefs.VALUE_OFF.equals(pref)"));
        assertTrue(match.contains(
                "FolderAudioPrefs.VALUE_OFF.equals(pref)"));
    }
}
