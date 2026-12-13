package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class UpdateCheckerTest {
    @Test public void newerVersionWins() {
        assertTrue(UpdateChecker.compareVersions("v4.5.3", "4.5.2") > 0);
        assertTrue(UpdateChecker.compareVersions("4.10", "4.9") > 0);
        assertTrue(UpdateChecker.compareVersions("v5", "4.9.9") > 0);
    }

    @Test public void equalOrOlderDoesNotWin() {
        assertEquals(0, UpdateChecker.compareVersions("v4.5.3", "4.5.3"));
        assertTrue(UpdateChecker.compareVersions("v4.5.2", "4.5.3") < 0);
        assertEquals(0, UpdateChecker.compareVersions("4.5", "4.5.0"));
    }

    @Test public void changelogMarkdownCleaned() {
        String out = UpdateChecker.cleanChangelog(
                "## Notes\n- **Fixed** thing\n- [link](https://example.com)");
        assertTrue(out.contains("Notes"));
        assertTrue(out.contains("\u2022 Fixed thing"));
        assertTrue(out.contains("link"));
    }
}
