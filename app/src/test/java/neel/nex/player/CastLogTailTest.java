package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 5.4.9 cast-vlc.log tail filter: only sout/chromecast/
 *  transcode/error lines, credentials redacted, capped,
 *  appended to the error detail for diagnostics. */
public class CastLogTailTest {
    @Test public void keepsOnlyRelevantLines() {
        String log = "main debug: starting\n"
                + "chromecast debug: connecting\n"
                + "main debug: picture shown\n"
                + "sout error: cannot start stream\n"
                + "transcode warning: scaler failed\n"
                + "access debug: reading\n";
        String tail = CastLogTail.summarize(log);
        assertTrue(tail.contains("chromecast debug"));
        assertTrue(tail.contains("sout error"));
        assertTrue(tail.contains("transcode warning"));
        assertFalse(tail.contains("picture shown"));
        assertFalse(tail.contains("access debug"));
        assertEquals("", CastLogTail.summarize(""));
        assertEquals("", CastLogTail.summarize((String) null));
        assertEquals("", CastLogTail.summarize("all quiet\n"));
    }

    @Test public void redactsSmbUserinfoAndSecrets() {
        String log = "sout error: smb://user:secret@192.168.1.1"
                + "/share/movie.mkv failed\n"
                + "chromecast error: smb://a@b.c:p@ss@host/s/f.mkv\n"
                + "sout error: --smb-pwd=hunter2 rejected\n";
        String tail = CastLogTail.summarize(log);
        assertFalse(tail.contains("secret"));
        assertFalse(tail.contains("p@ss"));
        assertFalse(tail.contains("a@b.c"));
        assertFalse(tail.contains("hunter2"));
        assertTrue(tail.contains("192.168.1.1"));
        assertTrue(tail.contains("***@"));
    }

    @Test public void capsLinesAndCharsKeepingTheEnd() {
        StringBuilder log = new StringBuilder();
        for (int i = 0; i < 40; i++)
            log.append("sout error: line ").append(i)
                    .append('\n');
        String tail = CastLogTail.summarize(log.toString());
        assertEquals(CastLogTail.MAX_LINES,
                tail.split("\n").length);
        assertTrue(tail.contains("line 39"));
        assertFalse(tail.contains("line 0\n"));
        assertTrue(tail.length() <= CastLogTail.MAX_CHARS);
    }

    @Test public void appendsToDetailAndErrorText() {
        assertEquals("scheme=file",
                CastLogTail.appendToDetail("scheme=file", ""));
        String detail = CastLogTail.appendToDetail(
                "scheme=file", "sout error: boom");
        assertEquals("scheme=file\nvlc-log:\nsout error: boom",
                detail);
        CastError e = CastError.encountered(false, "file")
                .withLogTail("sout error: boom");
        // Line one stays the plain user wording; the tail
        // follows for diagnostics.
        assertTrue(e.userText().startsWith(
                "TV couldn't start that file (scheme=file)"));
        assertTrue(e.userText().contains("vlc-log:"));
        assertTrue(e.userText().contains("sout error: boom"));
        // No tail -> error unchanged.
        assertEquals(CastError.encountered(false, "file")
                .userText(),
                CastError.encountered(false, "file")
                        .withLogTail("").userText());
    }
}
