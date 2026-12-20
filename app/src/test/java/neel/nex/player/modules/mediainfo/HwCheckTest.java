package neel.nex.player.modules.mediainfo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** The hardware decoding verdict over a faked decoder list. */
public class HwCheckTest {

    static HwCheck.Decoder dec(String mime, boolean hw, int maxW, int maxH, Integer... profiles) {
        List<Integer> p = Arrays.asList(profiles);
        return new HwCheck.Decoder() {
            @Override public String mime() { return mime; }
            @Override public boolean hardware() { return hw; }
            @Override public boolean supportsSize(int w, int h) { return w <= maxW && h <= maxH; }
            @Override public boolean hasProfile(int ap) { return p.contains(ap); }
        };
    }

    @Test public void hardwareWhenSupported() {
        assertEquals(HwCheck.Verdict.HARDWARE, HwCheck.verdict(
                Collections.singletonList(dec("video/hevc", true, 3840, 2160, 1, 2)),
                "hevc", 1920, 1080, 2));
    }

    @Test public void softwareWhenOnlySoftwareDecoder() {
        assertEquals(HwCheck.Verdict.SOFTWARE, HwCheck.verdict(
                Collections.singletonList(dec("video/hevc", false, 3840, 2160, 1, 2)),
                "hevc", 1920, 1080, 2));
    }

    @Test public void softwareWhenTooLarge() {
        assertEquals(HwCheck.Verdict.SOFTWARE, HwCheck.verdict(
                Collections.singletonList(dec("video/avc", true, 1920, 1088, 8)),
                "h264", 3840, 2160, 100));
    }

    @Test public void profileMustMatchWhenKnown() {
        assertEquals(HwCheck.Verdict.SOFTWARE, HwCheck.verdict(
                Arrays.asList(dec("video/avc", true, 3840, 2160, 2),
                        dec("video/hevc", true, 3840, 2160, 1)),
                "hevc", 1920, 1080, 2));
    }

    @Test public void unknownProfileSizeOnly() {
        assertEquals(HwCheck.Verdict.HARDWARE, HwCheck.verdict(
                Collections.singletonList(dec("video/hevc", true, 3840, 2160)),
                "hevc", 1920, 1080, -1));
    }

    @Test public void unknownCodec() {
        assertEquals(HwCheck.Verdict.UNKNOWN, HwCheck.verdict(
                Collections.singletonList(dec("video/hevc", true, 3840, 2160)),
                "xyz1", 1920, 1080, -1));
        assertEquals(HwCheck.Verdict.UNKNOWN, HwCheck.verdict(
                Collections.singletonList(dec("video/hevc", true, 3840, 2160)),
                "hevc", 0, 0, 2));
    }

    @Test public void lineCopy() {
        assertEquals("\u2713 Hardware decoding on this phone", HwCheck.line(HwCheck.Verdict.HARDWARE));
        assertEquals("Software decoding: high resolutions may stutter",
                HwCheck.line(HwCheck.Verdict.SOFTWARE));
        assertNull(HwCheck.line(HwCheck.Verdict.UNKNOWN));
    }
}
