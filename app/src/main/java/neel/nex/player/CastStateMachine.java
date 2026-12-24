package neel.nex.player;

/** Pure Cast session state machine (docs/CAST_HARD_PLAN.md §7).
 *  Replaces the Google-era CastLoadGate: exactly one LOAD per
 *  cast action (a load while loading/buffering is dropped,
 *  never queued), controls gated by state, and a generation
 *  counter bumped on every accepted select/load/stop so async
 *  completions from a superseded action are dropped as stale.
 *  Main-thread confined by the engine; no synchronisation here
 *  on purpose. Unit-tested transition by transition. */
final class CastStateMachine {
    enum State {
        IDLE, DISCOVERING, SELECTED, LOADING, BUFFERING,
        PLAYING, PAUSED, ENDED, STOPPING, ERROR, DEVICE_LOST
    }

    enum Event {
        START_DISCOVERY, DEVICE_SELECTED, LOAD, BUFFERING,
        PLAYING, PAUSED, END_REACHED, ERROR, DEVICE_LOST,
        STOP, STOPPED
    }

    private State state = State.IDLE;
    private int generation;

    State state() { return state; }
    int generation() { return generation; }

    /** Contract/stage word: "device-lost", "selected", … */
    String stageName() {
        return state.name().toLowerCase(java.util.Locale.ROOT)
                .replace('_', '-');
    }

    /** Apply one event; false = dropped (illegal here). */
    boolean transition(Event event) {
        State next = next(state, event);
        if (next == null) return false;
        state = next;
        if (event == Event.DEVICE_SELECTED
                || event == Event.LOAD
                || event == Event.STOP) generation++;
        return true;
    }

    private static State next(State s, Event e) {
        switch (e) {
            case START_DISCOVERY:
                return s == State.IDLE ? State.DISCOVERING : null;
            case DEVICE_SELECTED:
                // (Re-)selecting is legal whenever no load is in
                // flight; mid-play it switches TV (live renderer switch).
                switch (s) {
                    case IDLE: case DISCOVERING: case SELECTED:
                    case PLAYING: case PAUSED: case ENDED:
                    case ERROR: case DEVICE_LOST:
                        return State.SELECTED;
                    default: return null;
                }
            case LOAD:
                // One load per action: loading/buffering drops.
                // Playing/paused may load a new file (same
                // player); error/ended reload = retry/replay.
                switch (s) {
                    case SELECTED: case PLAYING: case PAUSED:
                    case ENDED: case ERROR:
                        return State.LOADING;
                    default: return null;
                }
            case BUFFERING:
                // Resume can report buffering before playing.
                return s == State.LOADING || s == State.PLAYING
                        || s == State.PAUSED
                        ? State.BUFFERING : null;
            case PLAYING:
                switch (s) {
                    case LOADING: case BUFFERING: case PAUSED:
                        return State.PLAYING;
                    default: return null;
                }
            case PAUSED:
                // Playing->buffering->paused is the device
                // sequence (5.4.7); loading->paused covers a
                // pause landing before first play.
                return s == State.PLAYING || s == State.BUFFERING
                        || s == State.LOADING
                        ? State.PAUSED : null;
            case END_REACHED:
                switch (s) {
                    case LOADING: case BUFFERING:
                    case PLAYING: case PAUSED:
                        return State.ENDED;
                    default: return null;
                }
            case ERROR:
                switch (s) {
                    case LOADING: case BUFFERING:
                    case PLAYING: case PAUSED: case SELECTED:
                        return State.ERROR;
                    default: return null;
                }
            case DEVICE_LOST:
                switch (s) {
                    case SELECTED: case LOADING: case BUFFERING:
                    case PLAYING: case PAUSED: case ENDED:
                    case ERROR:
                        return State.DEVICE_LOST;
                    default: return null;
                }
            case STOP:
                return s == State.IDLE || s == State.DISCOVERING
                        || s == State.STOPPING
                        ? null : State.STOPPING;
            case STOPPED:
                return s == State.STOPPING ? State.IDLE : null;
            default:
                return null;
        }
    }

    boolean canLoad() {
        return next(state, Event.LOAD) != null;
    }

    boolean canPlay() { return state == State.PAUSED; }

    boolean canPause() {
        return state == State.PLAYING || state == State.BUFFERING;
    }

    boolean canSeek() {
        // Buffering included (5.4.18): VLC seeks whenever
        // seekable; rejecting notification seeks during
        // buffering left the system seek bar lying.
        return state == State.PLAYING || state == State.PAUSED
                || state == State.BUFFERING;
    }

    boolean canVolume() {
        switch (state) {
            case SELECTED: case LOADING: case BUFFERING:
            case PLAYING: case PAUSED:
                return true;
            default:
                return false;
        }
    }

    boolean canStop() {
        return next(state, Event.STOP) != null;
    }

    /** True only once the receiver session is real: the player
     *  reported buffering/playing, and it stays true while
     *  paused — the TV session is still connected, only the
     *  media is paused (5.4.7 reported paused connected=false,
     *  wrong). Selecting a TV is NOT connected (§5, gap G3);
     *  ended/error/device-lost are not connected either. */
    boolean connected() {
        return state == State.BUFFERING || state == State.PLAYING
                || state == State.PAUSED;
    }

    /** Position/volume tick runs only in these states (§9). */
    boolean ticking() {
        return state == State.BUFFERING || state == State.PLAYING
                || state == State.PAUSED;
    }
}
