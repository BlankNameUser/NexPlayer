package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 5.4.12 cast crash diagnostics: stage-log parsing,
 *  applied-renderer tracking, SMB userinfo check. */
public class CastStageLogTest {

    @Test public void previousStageNamesLastUncleanStage() {
        String log = "stage=discovery-start\n"
                + "stage=connect\n"
                + "stage=load-submit scheme=smb\n"
                + "stage=resolve-ok scheme=smb\n"
                + "stage=set-media\n"
                + "stage=parse-start\n";
        assertEquals("parse-start",
                CastStageLog.previousStage(log));
    }

    @Test public void cleanShutdownReportsNothing() {
        String log = "stage=connect\nstage=play\n"
                + "stage=event-playing\nstage=stop\n"
                + "stage=release\nstage=clean-shutdown\n";
        assertEquals("", CastStageLog.previousStage(log));
    }

    @Test public void emptyAndGarbageLogsReportNothing() {
        assertEquals("", CastStageLog.previousStage(null));
        assertEquals("", CastStageLog.previousStage(""));
        assertEquals("", CastStageLog.previousStage(
                "not a stage line\n\n"));
    }

    @Test public void sessionAfterCleanMarkerIsThePreviousOne() {
        String log = "stage=play\nstage=clean-shutdown\n"
                + "stage=connect\nstage=load-submit scheme=file\n";
        assertEquals("load-submit",
                CastStageLog.previousStage(log));
    }

    @Test public void idleSelectEndIsNotADeath() {
        // 5.4.15: select TV then close app ended at
        // renderer-apply and read as a crash. Idle ends
        // and done markers report nothing; a bare
        // renderer-apply (no done) still names the death.
        assertEquals("", CastStageLog.previousStage(
                "stage=connect\nstage=renderer-apply\n"
                + "stage=renderer-apply-done\n"));
        assertEquals("", CastStageLog.previousStage(
                "stage=connect\n"));
        assertEquals("", CastStageLog.previousStage(
                "stage=play\nstage=event-error\n"));
        assertEquals("renderer-apply",
                CastStageLog.previousStage(
                        "stage=connect\n"
                        + "stage=renderer-apply\n"));
    }

    @Test public void lineIsRedactedToTokens() {
        assertEquals("stage=load-submit scheme=smb\n",
                CastStageLog.line("load-submit", "smb"));
        // Nothing URI- or credential-shaped can survive.
        String line = CastStageLog.line(
                "smb://user:pass@host/file.mkv", "smb");
        assertFalse(line.contains("@"));
        assertFalse(line.contains("pass@"));
        assertFalse(line.contains("/"));
        assertEquals("stage=stop\n",
                CastStageLog.line("stop", ""));
        assertEquals("stage=stop\n",
                CastStageLog.line("stop", null));
    }

    @Test public void previousMessageNamesTheStage() {
        assertEquals("Previous cast session ended at stage "
                        + "parse-start without a clean shutdown",
                CastStageLog.previousMessage("parse-start"));
        assertEquals("", CastStageLog.previousMessage(""));
        assertEquals("", CastStageLog.previousMessage(null));
    }

    @Test public void rendererAppliedOnlyAtCreationAndOnChange() {
        // Nothing applied to this player yet: apply once.
        assertTrue(CastStageLog.rendererNeedsApply(null, "tv|cast"));
        assertTrue(CastStageLog.rendererNeedsApply(null, ""));
        // Same selection on a repeat load: never re-apply.
        assertFalse(CastStageLog.rendererNeedsApply(
                "tv|cast", "tv|cast"));
        assertFalse(CastStageLog.rendererNeedsApply("", ""));
        assertFalse(CastStageLog.rendererNeedsApply("", null));
        // Selection actually changed (incl. cleared): apply.
        assertTrue(CastStageLog.rendererNeedsApply(
                "tv|cast", "other|cast"));
        assertTrue(CastStageLog.rendererNeedsApply("tv|cast", ""));
        assertTrue(CastStageLog.rendererNeedsApply("", "tv|cast"));
    }

    @Test public void smbUserinfoDetection() {
        assertTrue(CastStageLog.hasUserinfo(
                "smb://user:pass@192.168.1.1/share/ep.mkv"));
        assertTrue(CastStageLog.hasUserinfo(
                "smb://user%40mail.example:pass@host/share"));
        assertTrue(CastStageLog.hasUserinfo(
                "smb://user@host/share"));
        assertFalse(CastStageLog.hasUserinfo(
                "smb://192.168.1.1/share/ep.mkv"));
        assertFalse(CastStageLog.hasUserinfo(
                "smb://host/share/user@file.mkv"));
        assertFalse(CastStageLog.hasUserinfo(
                "smb://host/share?x=a@b"));
        assertFalse(CastStageLog.hasUserinfo("/storage/ep.mkv"));
        assertFalse(CastStageLog.hasUserinfo("file:///storage/ep.mkv"));
        assertFalse(CastStageLog.hasUserinfo(""));
        assertFalse(CastStageLog.hasUserinfo(null));
    }
}
