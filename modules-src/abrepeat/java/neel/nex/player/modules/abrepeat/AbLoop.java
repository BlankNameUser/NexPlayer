package neel.nex.player.modules.abrepeat;

/** A-B loop state and rules (pure, main thread). One button cycles:
 *  set A, set B (loop on), clear. */
final class AbLoop {
    /** B must be at least this long after A. */
    static final long MIN_LEN_MS = 500;
    /** Playback this far past B is treated as "jumped out" (a seek
     *  past B) and sent back to A. */
    static final long PAST_B_SLACK_MS = 300;

    enum Tap { SET_A, SET_B, B_TOO_EARLY, CLEARED }

    private long a = -1, b = -1;

    Tap tap(long posMs) {
        long pos = Math.max(0, posMs);
        if (looping()) { reset(); return Tap.CLEARED; }
        if (a < 0) { a = pos; return Tap.SET_A; }
        if (pos < a + MIN_LEN_MS) return Tap.B_TOO_EARLY;
        b = pos;
        return Tap.SET_B;
    }

    boolean looping() { return a >= 0 && b >= 0; }
    long a() { return a; }
    long b() { return b; }
    void reset() { a = -1; b = -1; }

    boolean pastB(long posMs) { return looping() && posMs > b + PAST_B_SLACK_MS; }

    /** m:ss.d, or h:mm:ss.d from one hour; tenths rounded down. */
    static String time(long ms) {
        long t = Math.max(0, ms);
        long tenths = (t / 100) % 10;
        long s = t / 1000, h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        return h > 0
                ? String.format(java.util.Locale.ROOT, "%d:%02d:%02d.%d", h, m, sec, tenths)
                : String.format(java.util.Locale.ROOT, "%d:%02d.%d", m, sec, tenths);
    }
}
