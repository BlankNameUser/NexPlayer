package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

/** 5.4.9 cast options: VLC libOptions parity minus the
 *  divergences that caused sout err9 (forced HW/aout,
 *  caching floors), plus always-on cast file logging. */
public class CastVlcOptionsTest {
    private CastVlcOptions.Params params() {
        CastVlcOptions.Params p = new CastVlcOptions.Params();
        p.keystoreFile = "/data/app/keystore/file";
        p.logFile = "/data/app/cache/cast-vlc.log";
        p.audiotrackSessionId = 4242;
        return p;
    }

    @Test public void noForcedHwAoutOrCachingFloors() {
        List<String> o = CastVlcOptions.libOptions(params());
        for (String bad : new String[]{"--avcodec-hw=any",
                "--avcodec-hw=none", "--aout=opensles",
                "--aout=audiotrack", "--file-caching=3000",
                "--network-caching=5000"}) {
            assertFalse(bad, o.contains(bad));
        }
        // Pref value passed as-is (VLC: only when pref > 0).
        assertTrue(o.contains("--network-caching=1500"));
        CastVlcOptions.Params zero = params();
        zero.networkCachingMs = 0;
        for (String opt : CastVlcOptions.libOptions(zero))
            assertFalse(opt.startsWith("--network-caching"));
    }

    @Test public void vlcParityOptions() {
        List<String> o = CastVlcOptions.libOptions(params());
        assertTrue(o.contains("--audio-time-stretch"));
        assertTrue(o.contains("--avcodec-skiploopfilter"));
        assertTrue(o.contains("--avcodec-skip-frame"));
        assertTrue(o.contains("--subsdec-encoding"));
        assertTrue(o.contains("--stats"));
        assertTrue(o.contains("--audio-resampler"));
        assertTrue(o.contains("soxr"));
        assertTrue(o.contains("--audiotrack-session-id=4242"));
        assertTrue(o.contains("--no-video-title-show"));
        assertTrue(o.contains("--freetype-rel-fontsize=16"));
        assertTrue(o.contains("--freetype-color=16777215"));
        assertTrue(o.contains("--freetype-background-opacity=0"));
        assertTrue(o.contains("--freetype-shadow-opacity=128"));
        assertTrue(o.contains("--freetype-outline-thickness=4"));
        assertTrue(o.contains("--preferred-resolution=-1"));
        // No session id generated -> option omitted, not 0.
        CastVlcOptions.Params noId = params();
        noId.audiotrackSessionId = 0;
        for (String opt : CastVlcOptions.libOptions(noId))
            assertFalse(opt.startsWith("--audiotrack-session-id"));
    }

    @Test public void chromecastKeystoreAndLoggingExact() {
        List<String> o = CastVlcOptions.libOptions(params());
        assertTrue(o.contains(
                "--no-sout-chromecast-audio-passthrough"));
        assertTrue(o.contains(
                "--sout-chromecast-conversion-quality=2"));
        assertTrue(o.contains("--sout-keep"));
        int ks = o.indexOf("--keystore");
        assertTrue(ks >= 0);
        assertEquals("file_crypt,none", o.get(ks + 1));
        assertEquals("--keystore-file", o.get(ks + 2));
        assertEquals("/data/app/keystore/file", o.get(ks + 3));
        // Always-on file logging to the cast-only file,
        // PlayerEngineChunk pattern at log-verbose 2.
        assertTrue(o.contains("--verbose=-1"));
        assertTrue(o.contains("--file-logging"));
        assertTrue(o.contains("--logmode=text"));
        assertTrue(o.contains("--log-verbose=2"));
        assertTrue(o.contains(
                "--logfile=/data/app/cache/cast-vlc.log"));
        assertFalse(o.contains("-v"));
        assertFalse(o.contains("-vv"));
    }

    @Test public void prefGatedOptions() {
        CastVlcOptions.Params p = params();
        assertFalse(CastVlcOptions.libOptions(p)
                .contains("--smb-force-v1"));
        p.preferSmb1 = true;
        p.networkCachingMs = 9000;
        p.subSize = "large";
        p.subBold = true;
        p.customOptions = "--custom-opt\nnot-an-option\n";
        List<String> o = CastVlcOptions.libOptions(p);
        assertTrue(o.contains("--smb-force-v1"));
        assertTrue(o.contains("--network-caching=9000"));
        assertTrue(o.contains("--freetype-rel-fontsize=13"));
        assertTrue(o.contains("--freetype-bold"));
        assertTrue(o.contains("--custom-opt"));
        assertFalse(o.contains("not-an-option"));
        // Custom options sit after sout-keep (VLC order).
        assertTrue(o.indexOf("--custom-opt")
                > o.indexOf("--sout-keep"));
    }

    @Test public void mediaOptionsExact() {
        List<String> o = CastVlcOptions.mediaOptions(65000, "");
        assertEquals(":sout-chromecast-audio-passthrough=true",
                o.get(0));
        assertEquals(":sout-chromecast-conversion-quality=2",
                o.get(1));
        // 5.4.15 VLC-exact: automatic = no :no-*-dr;
        // only decoding mode adds the pair.
        assertFalse(o.contains(":no-mediacodec-dr"));
        assertFalse(o.contains(":no-omxil-dr"));
        List<String> dec = CastVlcOptions.mediaOptions(
                0, "", "decoding");
        assertTrue(dec.contains(":no-mediacodec-dr"));
        assertTrue(dec.contains(":no-omxil-dr"));
        assertTrue(o.contains(":start-time=65"));
        // :start-time even at 0 (VLC adds it unconditionally).
        assertTrue(CastVlcOptions.mediaOptions(0, "")
                .contains(":start-time=0"));
    }

    @Test public void mediaTitleOption() {
        List<String> o = CastVlcOptions.mediaOptions(
                0, "Screen recording");
        assertTrue(o.contains(":meta-title=Screen recording"));
        assertEquals("", CastVlcOptions.metaTitleOption(""));
        assertEquals("", CastVlcOptions.metaTitleOption(null));
        assertEquals(":meta-title=a b",
                CastVlcOptions.metaTitleOption("a\nb"));
    }
}
