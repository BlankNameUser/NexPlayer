package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Diagnostics ring (host 5.4.13; moved with the UI from the Cast module): last 20, timestamped, redacted
 *  on the way in, copy text names the one engine. */
public class CastLogTest {
    @Test public void timestampsAndCapsAt20() {
        long[] now = {0L};
        CastLog log = new CastLog(() -> now[0]);
        assertEquals("No cast events yet.", log.text());
        for (int i = 0; i < 25; i++) {
            now[0] = i * 1000L;
            log.add("event" + i);
        }
        assertEquals(20, log.size());
        assertEquals(20, CastLog.MAX);
        String text = log.text();
        assertTrue(text.contains("event24"));
        assertTrue(text.contains("event5"));
        assertFalse(text.contains("event4\n"));
        assertTrue(text.lines().allMatch(
                l -> l.matches("\\d{2}:\\d{2}:\\d{2} .*")));
    }

    @Test public void redactsCredentialsAndCopyText() {
        CastLog log = new CastLog(() -> 0L);
        log.add("LOAD uri=smb://user:s3cret@192.168.1.1/sda1/F.mkv"
                + " engine=vlc-renderer");
        String text = log.text();
        assertFalse(text.contains("s3cret"));
        assertTrue(text.contains("smb://***@192.168.1.1"));
        String copy = log.copyText();
        assertTrue(copy.startsWith(
                "Cast diagnostics engine=vlc-renderer\n"));
        assertFalse(copy.contains("s3cret"));
        assertFalse(copy.toLowerCase(java.util.Locale.ROOT)
                .contains("goo" + "gle"));
    }
}
