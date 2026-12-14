package neel.nex.player.modules.nxtheme;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** NexPlayer Theme builder guards (1.0.2): icon rows stack
 *  Pick/Clear under a full-width label, so no label truncates
 *  at phone widths ("Header l...", "Nav · Ho..." device bug). */
public class NexPlayerThemeGuardTest {
    @Test public void iconLabelsFitPhoneWidths() {
        // Screen padding 20dp x2 + card padding 18dp x2 = 76dp.
        // Longest label "Nav · Settings" at 15sp needs ~115dp;
        // stacked rows leave far more even at 320dp wide.
        for (int screenDp : new int[]{320, 360, 393, 412}) {
            int content = screenDp - 76;
            assertTrue("screen " + screenDp,
                    ThemeCards.iconLabelWidthDp(content) >= 150);
        }
    }

    @Test public void iconRowsNeverEllipsise() throws Exception {
        String src = new String(Files.readAllBytes(new File(
                "../modules-src/nexplayertheme/java/neel/nex/player"
                        + "/modules/nxtheme/ThemeCards.java").toPath()),
                StandardCharsets.UTF_8);
        assertFalse(src.contains("setEllipsize"));
        assertFalse(src.contains("TruncateAt"));
        // Buttons stacked under the label, equal weight.
        assertTrue(src.contains("btnRow.setPadding"));
    }
}
