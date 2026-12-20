package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.videolan.libvlc.interfaces.IMedia;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import neel.nex.player.modules.host.ModuleHost;

/** 5.2 file details: which URIs a module may ask about, and how libVLC
 *  tracks map onto the plain contract types. */
public class MediaDetailsReaderTest {

    private static final Set<String> SAVED = Collections.singleton("nas");

    private static IMedia.VideoTrack video(int w, int h, int num, int den, String codec, int profile) {
        return new IMedia.VideoTrack(codec, codec, 0, 0, profile, 0, 0, "eng", "Main",
                h, w, 1, 1, num, den, 0, 0);
    }

    private static IMedia.AudioTrack audio(int ch, int rate, String lang, int bitrate) {
        return new IMedia.AudioTrack("eac3", "eac3", 0, 0, 0, 0, bitrate, lang, null, ch, rate);
    }

    @Test public void acceptsLocalAndSavedSmb() {
        assertTrue(MediaDetailsReader.acceptable("/storage/emulated/0/Movies/a.mkv", SAVED));
        assertTrue(MediaDetailsReader.acceptable("smb://nas/share/a.mkv", SAVED));
        assertTrue(MediaDetailsReader.acceptable("smb://NAS./share/a.mkv", SAVED));
    }

    @Test public void refusesUnsavedAndForeignUris() {
        assertFalse(MediaDetailsReader.acceptable("smb://other/share/a.mkv", SAVED));
        assertFalse(MediaDetailsReader.acceptable("smb://u:p@nas/share/a.mkv", SAVED));
        assertFalse(MediaDetailsReader.acceptable("smb://nas/share/a.mkv?x=1", SAVED));
        assertFalse(MediaDetailsReader.acceptable("content://x/1", SAVED));
        assertFalse(MediaDetailsReader.acceptable("http://h/a.mkv", SAVED));
        assertFalse(MediaDetailsReader.acceptable("/storage/../data/x", SAVED));
        assertFalse(MediaDetailsReader.acceptable("relative/a.mkv", SAVED));
        assertFalse(MediaDetailsReader.acceptable("", SAVED));
        assertFalse(MediaDetailsReader.acceptable(null, SAVED));
    }

    @Test public void videoTrackMapped() {
        ModuleHost.Track t = MediaDetailsReader.track(video(3840, 2160, 24000, 1001, "hevc", 2));
        assertEquals("video", t.kind);
        assertEquals("hevc", t.codec);
        assertEquals(3840, t.width);
        assertEquals(2160, t.height);
        assertEquals(24000, t.frameRateNum);
        assertEquals(1001, t.frameRateDen);
        assertEquals(2, t.profile);
    }

    @Test public void audioTrackMapped() {
        ModuleHost.Track t = MediaDetailsReader.track(audio(6, 48000, "eng", 0));
        assertEquals("audio", t.kind);
        assertEquals(6, t.channels);
        assertEquals(48000, t.sampleRate);
        assertEquals("eng", t.language);
    }

    @Test public void subtitleTrackMapped() {
        ModuleHost.Track t = MediaDetailsReader.track(
                new IMedia.SubtitleTrack("subrip", null, 0, 0, 0, 0, 0, "fre", null, "UTF-8"));
        assertEquals("subtitle", t.kind);
        assertEquals("fre", t.language);
        assertEquals("", t.description);
    }

    @Test public void nullStringsBecomeEmpty() {
        ModuleHost.Track t = MediaDetailsReader.track(audio(2, 44100, null, 0));
        assertEquals("", t.language);
        assertEquals("", t.description);
        assertNull(MediaDetailsReader.track(null));
    }

    @Test public void bitrateFallsBackToSize() {
        ModuleHost.MediaDetails d = MediaDetailsReader.details(
                new IMedia.Track[]{audio(2, 44100, "eng", 0)}, 8000, 1_000_000, "MKV");
        assertEquals(1_000_000, d.bitrate);
        assertEquals("MKV", d.container);
        assertEquals(1, d.tracks.size());
    }

    @Test public void bitrateSumsTracksWhenKnown() {
        ModuleHost.MediaDetails d = MediaDetailsReader.details(
                new IMedia.Track[]{audio(2, 44100, "eng", 640_000), audio(2, 44100, "jpn", 360_000)},
                8000, 5_000_000, null);
        assertEquals(1_000_000, d.bitrate);
        assertEquals("", d.container);
    }

    @Test public void knownHostsNormalized() {
        Set<String> cached = new HashSet<>(Collections.singleton("Media-PC.|Media PC"));
        Set<String> got = MediaDetailsReader.knownHosts(Collections.singleton("NAS:445"), cached);
        assertTrue(got.contains("nas"));
        assertTrue(got.contains("media-pc"));
    }

    @Test public void containerFromName() {
        assertEquals("MKV", MediaDetailsReader.containerOf("smb://nas/s/Show.S01E01.mkv"));
        assertEquals("", MediaDetailsReader.containerOf("/storage/a/noext"));
        assertEquals("", MediaDetailsReader.containerOf("/storage/a.dir/noext"));
    }

    @Test public void olderReadIsStaleOnceANewerOneIsAsked() {
        int first = MediaDetailsReader.newGeneration("staletest");
        assertFalse(MediaDetailsReader.stale("staletest", first));
        int second = MediaDetailsReader.newGeneration("staletest");
        assertTrue(MediaDetailsReader.stale("staletest", first));
        assertFalse(MediaDetailsReader.stale("staletest", second));
        assertFalse(MediaDetailsReader.stale("othermodule", 0));
    }
}
