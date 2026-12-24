package neel.nex.player;

/** Play/pause command-intent latch (6.0.2): stale libVLC
 *  events must not resurrect the state the user just
 *  commanded away from.
 *
 *  Device bug (6.0.1): pause from the notification (or
 *  controller) flipped the engine to PAUSED and broadcast
 *  it, then a queued sout Buffering/Playing event — or a
 *  TimeChanged promotion out of buffering — landed after
 *  it and flipped the machine back to BUFFERING/PLAYING.
 *  The player was really paused, so no correcting event
 *  ever followed: controller and notification icons
 *  stayed on "playing" forever. Resume had the mirror
 *  bug with a stale Paused event. The first tap after
 *  cast start hit the same race (buffering events still
 *  arriving), so its animation appeared skipped as the
 *  icon flipped straight back.
 *
 *  Rule: a play/pause command latches its intent for
 *  the whole window. Confirming events apply normally
 *  but do NOT clear the latch — the stale contradicting
 *  event can land after the confirming one (pause ->
 *  Paused -> queued Buffering was the stuck-icon
 *  sequence). Contradicting Playing/Buffering/Paused
 *  events inside the window are stale and ignored.
 *  Expiry bounds the
 *  latch so a genuine later external change (TV side)
 *  is never blocked forever. Load/stop/connect/end/
 *  error clear it at once. Main-thread confined, like
 *  the engine; time is injected for unit tests. */
final class CastIntentLatch {
    static final long WINDOW_MS = 5000L;

    private Boolean intentPlaying; // null = no latch
    private long commandedAtMs;

    /** Record a user play (true) / pause (false) command. */
    void command(boolean playing, long nowMs) {
        intentPlaying = playing;
        commandedAtMs = nowMs;
    }

    void clear() { intentPlaying = null; }

    boolean active(long nowMs) {
        if (intentPlaying == null) return false;
        if (nowMs - commandedAtMs > WINDOW_MS) {
            intentPlaying = null;
            return false;
        }
        return true;
    }

    /** True when a Playing/Buffering event is stale
     *  against a live pause intent. Against a play intent
     *  it confirms: event applies, latch stays for the
     *  rest of the window (see class doc). */
    boolean ignorePlayingEvent(long nowMs) {
        return active(nowMs) && !intentPlaying;
    }

    /** True when a Paused event is stale against a live
     *  play intent. Against a pause intent it confirms:
     *  event applies, latch stays for the window. */
    boolean ignorePausedEvent(long nowMs) {
        return active(nowMs) && intentPlaying;
    }

    /** TimeChanged may promote buffering->playing only
     *  when no pause intent is live (progress events keep
     *  arriving briefly after pause() under sout). */
    boolean allowProgressPromotion(long nowMs) {
        return !active(nowMs) || intentPlaying;
    }
}
