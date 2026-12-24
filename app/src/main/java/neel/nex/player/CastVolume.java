package neel.nex.player;

/** Cast volume model (5.4.9, docs/CAST_HARD_PLAN.md §22).
 *
 *  Truth: the receiver volume is UNREADABLE in libvlc
 *  3.6.5. MediaPlayer.getVolume() is the LOCAL software
 *  volume of this player instance; with a renderer the
 *  sout chain pushes that internal volume to the receiver,
 *  but nothing ever reports the receiver's own level back
 *  (a TV-remote change is invisible here). The 5.4.8 poll
 *  model therefore bluffed: the player's default
 *  internal 50 was read back as "known=50", and re-applying
 *  a polled value could push a stale level onto the TV.
 *
 *  Rules now:
 *  - reported = the value the USER set this session, else
 *    -1 unknown. No poll, no remote-mute inference, no
 *    re-applying a read value (there is no read).
 *  - Before a load, the player's internal volume is
 *    pinned to 100 (unity), exactly as VLC Android does,
 *    unless the user set a value this session — then that
 *    user value is applied instead. Pinning 100 also stops
 *    the player's default 50 from being pushed to
 *    the receiver by sout at load.
 *  - Session end forgets the user value: the next session
 *    starts unknown and pins 100 again.
 *
 *  Scale: slider 0..1 <-> libVLC 0..100 for a receiver
 *  (libVLC 0..200 is local boost; >100 clamps, never sent
 *  to a TV). Pure, tested. */
final class CastVolume {
    /** Internal volume pinned before load when the user has
     *  not set one this session (VLC Android parity). */
    static final int PIN_BEFORE_LOAD = 100;

    private double userValue = -1;  // user-set this session

    /** Slider 0..1 -> libVLC renderer volume 0..100. */
    static int toLibVlc(double volume) {
        if (Double.isNaN(volume)) return 0;
        double v = Math.max(0, Math.min(1, volume));
        return (int) Math.round(v * 100);
    }

    /** Snapshot value: user-set only, else -1 unknown. */
    double reported() { return userValue; }

    /** Muted only when the user set 0 — never inferred. */
    boolean muted() { return userValue == 0; }

    boolean userSetThisSession() { return userValue >= 0; }

    /** The user dragged the slider: this is the one value
     *  the snapshot may claim, and it is what later loads
     *  in this session apply. */
    void userSet(double volume) {
        userValue = Double.isNaN(volume) ? 0
                : Math.max(0, Math.min(1, volume));
    }

    /** libVLC value to set on the player before load:
     *  the user's session value, else the 100 pin. Always
     *  a real value — never "leave the default 50". */
    int libVlcToApply() {
        return userValue >= 0 ? toLibVlc(userValue)
                : PIN_BEFORE_LOAD;
    }

    /** Stop / device lost / new selection: no session, the
     *  user value is forgotten, reported is unknown again
     *  and the next load pins 100. */
    void sessionEnded() {
        userValue = -1;
    }
}
