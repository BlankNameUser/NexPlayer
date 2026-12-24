package neel.nex.player;

/** Reentrancy + dedupe gate for cast state broadcasts
 *  (5.4.16). Crash log: StackOverflowError, infinite
 *  onState recursion — a listener synchronously triggered
 *  another broadcast, which called the listener again.
 *  Rule: while a broadcast is in flight, further requests
 *  only mark pending (latest snapshot wins, delivered by
 *  the caller via Handler post, never nested); identical
 *  consecutive keys are dropped. Main-thread confined. */
final class CastBroadcastGate {
    private boolean broadcasting;
    private boolean pending;
    private String lastKey;

    /** True = caller may broadcast now (must call end()).
     *  False = deduped, or reentrant (pending marked). */
    boolean begin(String key) { return begin(key, false); }

    /** Force variant (6.0.2): bypasses dedupe, never the
     *  reentrancy guard. Dedupe alone starved a listener
     *  that registered after the last broadcast — while
     *  paused the position is frozen, so every tick key
     *  was identical and a reopened controller / restarted
     *  notification service never received the snapshot,
     *  leaving its icon static. Registration and stale-
     *  event corrections force one delivery. */
    boolean begin(String key, boolean force) {
        if (broadcasting) { pending = true; return false; }
        if (!force && key != null && key.equals(lastKey))
            return false;
        broadcasting = true;
        lastKey = key;
        return true;
    }

    /** End broadcast; true = a reentrant request arrived
     *  meanwhile, caller should post one more broadcast. */
    boolean end() {
        broadcasting = false;
        boolean p = pending;
        pending = false;
        return p;
    }

    boolean isBroadcasting() { return broadcasting; }
}
