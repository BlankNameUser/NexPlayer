package neel.nex.player;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** 5.4.18 cast info formatting: smart-unit speed
 *  (b/s -> Kb/s -> Mb/s at 1024 Kb), size, bitrate, container. */
public class CastInfoTest {
    @Test public void speedUnits() {
        assertEquals("—", CastInfo.speed(-1));
        assertEquals("800 b/s", CastInfo.speed(100));
        assertEquals("8 Kb/s", CastInfo.speed(1024));
        assertEquals("4 Mb/s", CastInfo.speed(512 * 1024));
        assertEquals("12 Mb/s",
                CastInfo.speed(1.5 * 1024 * 1024));
        assertEquals("96 Mb/s",
                CastInfo.speed(12.0 * 1024 * 1024));
        assertEquals("512 Kb/s", CastInfo.speed(64 * 1024));
    }

    @Test public void sizesAndBitrates() {
        assertEquals("—", CastInfo.fileSize(0, false));
        assertEquals("500 MB",
                CastInfo.fileSize(500L * 1024 * 1024, false));
        assertEquals("~1.25 GB", CastInfo.fileSize(
                (long) (1.25 * 1024 * 1024 * 1024), true));
        assertEquals("—", CastInfo.bitrate(0));
        assertEquals("192 kb/s", CastInfo.bitrate(192_000));
        assertEquals("8.5 Mb/s", CastInfo.bitrate(8_500_000));
        assertEquals("23.98 fps", CastInfo.fps(23.976));
        assertEquals("—", CastInfo.fps(0));
    }

    @Test public void cleanCodecResolutionDuration() {
        assertEquals("H.264 (AVC)", CastInfo.cleanCodec(
                "H264 - MPEG-4 AVC (PART 10)"));
        assertEquals("AAC", CastInfo.cleanCodec("MPEG AAC AUDIO"));
        assertEquals("H.265 (HEVC)",
                CastInfo.cleanCodec("HEVC"));
        assertEquals("1920×1080 · 1080p",
                CastInfo.resolution(1920, 1080));
        assertEquals("3840×2160 · 4K",
                CastInfo.resolution(3840, 2160));
        assertEquals("1:07:00", CastInfo.duration(4020000));
        assertEquals("—", CastInfo.duration(0));
    }

    @Test public void deriveBitratesFromSizeDuration() {
        CastInfo i = new CastInfo();
        i.fileSizeBytes = 500L * 1024 * 1024;
        i.durationMs = 4020000;
        i.audioBitrateBps = 192000;
        i.deriveBitrates();
        org.junit.Assert.assertTrue(i.overallBitrateBps > 900000);
        assertEquals(i.overallBitrateBps - 192000,
                i.videoBitrateBps);
    }

    @Test public void container() {
        assertEquals("MKV", CastInfo.containerOf(
                "Alchemy.of.Souls.S01E01.mkv"));
        assertEquals("MP4", CastInfo.containerOf("clip.mp4?x=1"));
        assertEquals("", CastInfo.containerOf("noext"));
        assertEquals("", CastInfo.containerOf(null));
    }
    @Test public void rowsOmitUnknown() {
        CastInfo i = new CastInfo();
        i.format = "MKV"; i.durationMs = 6600000;
        i.overallBitrateBps = 8000000;
        i.deriveBitrates();
        String rows = i.rows();
        org.junit.Assert.assertTrue(rows.contains("Duration"));
        org.junit.Assert.assertFalse(rows.contains("File size"));
        org.junit.Assert.assertFalse(rows.contains("Overall bitrate"));
        org.junit.Assert.assertFalse(rows.contains("—"));
        org.junit.Assert.assertFalse(rows.contains("Audio bitrate"));
    }
}
