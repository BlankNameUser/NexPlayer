package neel.nex.player.modules.skipintro;

/** One playback's skip decisions. Feed it every position update; it
 *  answers with a seek target (ms) or -1. Skips only on natural play
 *  into a marker (never after a seek or on a resume inside it), and
 *  each kind at most once per playback. */
final class SkipRule {
    static final int KIND_INTRO = 1, KIND_CREDITS = 2;
    /** Largest step between two updates that still counts as playing. */
    static final long NATURAL_MS = 2500;
    static final long INTRO_TAIL_MS = 2000;
    static final long CREDITS_TAIL_MS = 2000;
    static final long CREDITS_TARGET_BEFORE_END_MS = 500;

    private long prev = -1;
    private boolean introDone, creditsDone;
    private int kind;

    void reset() {
        prev = -1;
        introDone = false;
        creditsDone = false;
        kind = 0;
    }

    int lastKind() {
        return kind;
    }

    long onPosition(long posMs, SkipMarks m, long durationMs, boolean introOn,
                    boolean creditsOn) {
        long last = prev;
        prev = posMs;
        if (m == null || !m.auto) return -1;
        if (last < 0) {
            // First update of a playback: only a start from the very
            // beginning counts as playing (an intro marked at 0:00);
            // anything later is a resume and never skips.
            if (posMs > NATURAL_MS) return -1;
            last = -1;
        }
        boolean natural = posMs >= last && posMs - Math.max(0, last) <= NATURAL_MS;
        if (!natural) return -1;
        if (introOn && !introDone && m.introReady()
                && last < m.startMs && posMs >= m.startMs
                && posMs < m.endMs - INTRO_TAIL_MS) {
            introDone = true;
            kind = KIND_INTRO;
            return m.endMs;
        }
        if (creditsOn && !creditsDone && m.creditsReady() && durationMs > 0
                && last < m.creditsMs && posMs >= m.creditsMs
                && posMs < durationMs - CREDITS_TAIL_MS) {
            creditsDone = true;
            kind = KIND_CREDITS;
            return durationMs - CREDITS_TARGET_BEFORE_END_MS;
        }
        return -1;
    }
}
