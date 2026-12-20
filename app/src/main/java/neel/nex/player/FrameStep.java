package neel.nex.player;

/** 5.2: frame step maths. libVLC 3.6.5 has no next-frame call, so the
 *  host pauses and seeks precisely by one frame duration. */
final class FrameStep {
    static final long FALLBACK_FRAME_MS = 40;

    private FrameStep() {}

    /** One frame in ms (rounded, at least 1); 1/25 s when the rate is unknown. */
    static long frameMs(int frameRateNum, int frameRateDen) {
        if (frameRateNum <= 0 || frameRateDen <= 0) return FALLBACK_FRAME_MS;
        return Math.max(1, Math.round(1000.0 * frameRateDen / frameRateNum));
    }

    /** Position one frame forward (+1) or back (-1), clamped to
     *  [0, lengthMs]; no upper clamp when the length is unknown. */
    static long target(long posMs, int direction, long frameMs, long lengthMs) {
        long t = posMs + (direction < 0 ? -frameMs : frameMs);
        if (t < 0) t = 0;
        if (lengthMs > 0 && t > lengthMs) t = lengthMs;
        return t;
    }

    /** What modules are told about playing: libVLC plays for ~200 ms
     *  during a paused-seek preview (refreshPausedFrame), which is
     *  still paused for the user — same rule as the player's seekBy. */
    static boolean playingForModules(boolean vlcPlaying, boolean seekPreview) {
        return vlcPlaying && !seekPreview;
    }
}
