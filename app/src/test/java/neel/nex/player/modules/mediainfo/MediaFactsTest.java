package neel.nex.player.modules.mediainfo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import neel.nex.player.modules.host.ModuleHost;

/** Media Info's facts: names, labels, bit depth, summary, sections and
 *  copy text, from host MediaDetails as libVLC fills them. */
public class MediaFactsTest {

    static ModuleHost.Track video(String codec, int profile, int w, int h) {
        return new ModuleHost.Track("video", codec, "", "", profile, 0, 0,
                w, h, 24000, 1001, 1, 1, 0, 0, 0);
    }

    static ModuleHost.Track audio(String codec, String lang, int ch, int rate, int bitrate) {
        return new ModuleHost.Track("audio", codec, lang, "", -1, 0, bitrate,
                0, 0, 0, 0, 0, 0, 0, ch, rate);
    }

    static ModuleHost.Track sub(String codec, String lang) {
        return new ModuleHost.Track("subtitle", codec, lang, "", -1, 0, 0,
                0, 0, 0, 0, 0, 0, 0, 0, 0);
    }

    static ModuleHost.MediaDetails details(String container, ModuleHost.Track... t) {
        return new ModuleHost.MediaDetails(container, 7274000, 4509715660L, 4600000,
                Arrays.asList(t));
    }

    static MediaFacts.Section section(List<MediaFacts.Section> s, String title) {
        for (MediaFacts.Section x : s) if (x.title.equals(title)) return x;
        return null;
    }

    @Test public void codecNamesTolerant() {
        assertEquals("HEVC", MediaFacts.codecName("hevc"));
        assertEquals("AC-3", MediaFacts.codecName("a52 "));
        assertEquals("VP9", MediaFacts.codecName("VP90"));
        assertEquals("E-AC-3", MediaFacts.codecName("EAC3"));
        assertEquals("XYZ1", MediaFacts.codecName("xyz1 "));
    }

    @Test public void bitDepthFromProfile() {
        assertEquals("10-bit", MediaFacts.bitDepth("hevc", 2));
        assertEquals("8-bit", MediaFacts.bitDepth("hevc", 1));
        assertEquals("10-bit", MediaFacts.bitDepth("h264", 110));
        assertEquals("10-bit", MediaFacts.bitDepth("VP90", 2));
        assertNull(MediaFacts.bitDepth("av01", 0));
    }

    @Test public void unknownProfileNoDepth() {
        assertNull(MediaFacts.bitDepth("hevc", -1));
        assertNull(MediaFacts.bitDepth("h264", 0));
    }

    @Test public void androidProfileMap() {
        assertEquals(2, MediaFacts.androidProfile("hevc", 2));
        assertEquals(8, MediaFacts.androidProfile("h264", 100));
        assertEquals(8, MediaFacts.androidProfile("vp90", 3));
        assertEquals(-1, MediaFacts.androidProfile("hevc", -1));
    }

    @Test public void mimeTypes() {
        assertEquals("video/hevc", MediaFacts.mime("hevc"));
        assertEquals("video/avc", MediaFacts.mime("H264"));
        assertEquals("video/x-vnd.on2.vp9", MediaFacts.mime("VP90"));
        assertNull(MediaFacts.mime("xyz1"));
    }

    @Test public void resolutionLabels() {
        assertEquals("1080p", MediaFacts.resLabel(1920, 800));
        assertEquals("2160p", MediaFacts.resLabel(3840, 2160));
        assertEquals("720p", MediaFacts.resLabel(1280, 720));
        assertEquals("SD", MediaFacts.resLabel(640, 360));
        assertNull(MediaFacts.resLabel(0, 0));
    }

    @Test public void smallFormats() {
        assertEquals("5.1", MediaFacts.channels(6));
        assertEquals("3 ch", MediaFacts.channels(3));
        assertNull(MediaFacts.channels(0));
        assertEquals("23.976 fps", MediaFacts.fps(24000, 1001));
        assertEquals("25 fps", MediaFacts.fps(25, 1));
        assertNull(MediaFacts.fps(25, 0));
        assertEquals("4.2 GB", MediaFacts.size(4509715660L));
        assertEquals("640 kb/s", MediaFacts.rate(640000));
        assertEquals("4.6 Mb/s", MediaFacts.rate(4600000));
        assertEquals("2:01:14", MediaFacts.clock(7274000));
        assertEquals("3:05", MediaFacts.clock(185000));
        assertEquals("Matroska", MediaFacts.format("MKV"));
        assertEquals("FLV", MediaFacts.format("FLV"));
    }

    @Test public void videoSummary() {
        ModuleHost.MediaDetails d = details("MKV", video("hevc", 2, 1920, 1080),
                audio("eac3", "eng", 6, 48000, 640000));
        assertEquals("1080p \u00b7 HEVC 10-bit \u00b7 5.1 E-AC-3", MediaFacts.summary(d));
        MediaFacts.Section v = section(MediaFacts.sections(d), "Video");
        assertEquals("HEVC Main 10 \u00b7 1920\u00d71080 \u00b7 23.976 fps", v.lines.get(0));
        MediaFacts.Section f = section(MediaFacts.sections(d), "File");
        assertTrue(f.lines.contains("Format Matroska"));
        assertTrue(f.lines.contains("Size 4.2 GB"));
        assertTrue(f.lines.contains("Length 2:01:14"));
        assertTrue(f.lines.contains("Bitrate 4.6 Mb/s"));
        assertEquals("E-AC-3 \u00b7 5.1 \u00b7 48 kHz \u00b7 640 kb/s",
                section(MediaFacts.sections(d), "Audio 1 \u00b7 eng").lines.get(0));
    }

    @Test public void audioOnlySummary() {
        ModuleHost.MediaDetails d = details("FLAC", audio("flac", "", 2, 44100, 0));
        assertEquals("FLAC \u00b7 Stereo \u00b7 44.1 kHz", MediaFacts.summary(d));
        assertNull(section(MediaFacts.sections(d), "Video"));
    }

    @Test public void audioTracksNumbered() {
        ModuleHost.MediaDetails d = details("MKV", video("h264", 100, 1280, 720),
                audio("mp4a", "", 2, 48000, 0), audio("a52 ", "", 6, 48000, 0));
        List<MediaFacts.Section> s = MediaFacts.sections(d);
        assertEquals("AAC \u00b7 Stereo \u00b7 48 kHz", section(s, "Audio 1").lines.get(0));
        assertEquals("AC-3 \u00b7 5.1 \u00b7 48 kHz", section(s, "Audio 2").lines.get(0));
        for (MediaFacts.Section x : s) for (String l : x.lines) {
            assertFalse(l, l.contains(" \u00b7  \u00b7"));
            assertFalse(l, l.endsWith(" \u00b7") || l.startsWith("\u00b7"));
        }
    }

    @Test public void subtitleLine() {
        ModuleHost.MediaDetails d = details("MKV", video("h264", 100, 1280, 720),
                sub("subt", "eng"), sub("ssa ", "hin"));
        assertEquals("eng (SRT), hin (ASS)",
                section(MediaFacts.sections(d), "Subtitles").lines.get(0));
    }

    @Test public void copyTextHasNoPath() {
        ModuleHost.MediaDetails d = details("MKV", video("hevc", 2, 1920, 1080),
                audio("eac3", "eng", 6, 48000, 640000));
        String sum = MediaFacts.summary(d);
        String t = MediaFacts.copyText("Movie.mkv", sum, "\u2713 Hardware decoding on this phone",
                MediaFacts.sections(d));
        assertTrue(t.startsWith("Movie.mkv\n" + sum + "\n"));
        assertTrue(t.contains("\nVIDEO\n"));
        assertTrue(t.contains("Hardware decoding"));
        assertFalse(t.contains("smb://"));
        assertFalse(t.contains("/v/"));
    }

    @Test public void isMediaByExtension() {
        assertTrue(MediaFacts.isMedia("a.MKV"));
        assertTrue(MediaFacts.isMedia("b.flac"));
        assertFalse(MediaFacts.isMedia("c.pdf"));
        assertFalse(MediaFacts.isMedia("noext"));
        assertFalse(MediaFacts.isMedia(null));
    }
}
