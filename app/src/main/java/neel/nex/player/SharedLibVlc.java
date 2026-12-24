package neel.nex.player;

import android.content.Context;
import android.media.AudioManager;

import org.videolan.libvlc.LibVLC;

import java.io.File;

/** VLC-model shared LibVLC (5.4.14, docs §26): ONE
 *  process instance for SMB browse, DLNA and Cast
 *  discovery/player — the exact SMB-click cast path.
 *  VLC Android has one singleton (VLCInstance); NexPlayer
 *  had browse/DLNA/cast instances and released browse
 *  before cast load, i.e. native release under possibly
 *  live Media/discoverer objects at sout start.
 *  This instance is created once with the Cast/VLC
 *  option superset and never released in normal flow. */
final class SharedLibVlc {
    private SharedLibVlc() {}
    private static volatile LibVLC instance;
    private static int audiotrackSessionId;

    static LibVLC get(Context ctx) {
        LibVLC v = instance;
        if (v != null && !v.isReleased()) return v;
        synchronized (SharedLibVlc.class) {
            v = instance;
            if (v != null && !v.isReleased()) return v;
            Context app = ctx.getApplicationContext();
            Prefs prefs = new Prefs(app);
            CastVlcOptions.Params p = new CastVlcOptions.Params();
            p.networkCachingMs = prefs.networkCachingMs();
            p.deblocking = PlayerEngineChunk.deblockingValue();
            p.subSize = prefs.subSize();
            p.subBold = prefs.subBold();
            p.customOptions = prefs.customVlcOptions();
            p.preferSmb1 = prefs.preferSmb1();
            p.keystoreFile = new File(app.getDir("keystore",
                    Context.MODE_PRIVATE), "file")
                    .getAbsolutePath();
            p.logFile = new File(app.getCacheDir(),
                    "cast-vlc.log").getAbsolutePath();
            if (audiotrackSessionId == 0) {
                try {
                    AudioManager am = (AudioManager) app
                            .getSystemService(
                                    Context.AUDIO_SERVICE);
                    if (am != null) audiotrackSessionId =
                            am.generateAudioSessionId();
                } catch (Exception ignored) {}
            }
            p.audiotrackSessionId = audiotrackSessionId;
            instance = new LibVLC(app,
                    CastVlcOptions.libOptions(p));
            return instance;
        }
    }

    static boolean alive() {
        LibVLC v = instance;
        return v != null && !v.isReleased();
    }
}
