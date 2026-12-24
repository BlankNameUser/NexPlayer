package neel.nex.player;

/** LibVLC instance-overlap gate (5.4.13 crash audit).
 *
 *  VLC Android has ONE process-singleton LibVLC; NexPlayer
 *  has several purpose-built instances (SMB browse static,
 *  DLNA/LanMedia static, local player, audio service, cast).
 *  The repeatable cast crash sequence was: browse an SMB
 *  folder (browseLib created, never released), select a TV
 *  (cast LibVLC created), play an episode (sout load) — two
 *  or three native instances alive at the sout start, where
 *  VLC has one. The local player's teardown before a cast
 *  load was sequenced in 5.4.12; the static browse/DLNA
 *  instances were not.
 *
 *  This gate releases those static instances, sequenced on
 *  the caller's background thread, before the cast instance
 *  is created (discovery) and again before every cast load
 *  (the user may have browsed since selecting the TV).
 *  During the load window (load-submit until playing /
 *  paused / error / end / stop) browse/DLNA instance
 *  creation is suppressed, so a thumbnail parse or folder
 *  browse behind the player cannot recreate an overlapping
 *  instance mid-sout-start; it fails gracefully and the
 *  next browse after the window recreates it (the SMB
 *  login persists in libVLC's keystore file, so releasing
 *  browseLib loses no credentials).
 *
 *  Not covered, stated plainly: the audio service's LibVLC
 *  if music is playing while a cast load starts (local
 *  video play has the same overlap today), and a DLNA
 *  discovery/list actively in flight (LanMedia refuses to
 *  release under its owners). */
final class CastLibVlcGate {
    private CastLibVlcGate() {}

    /** Before creating the cast LibVLC (discovery thread):
     *  drop the static browse/DLNA instances. No exclusivity
     *  — browsing may recreate them afterwards; discovery
     *  alone starts no sout chain. */
    static void releaseOthersForDiscovery() {
        VlcSmb.releaseBrowseLibForCast(false);
        LanMedia.releaseLibForCast(false);
    }

    /** Before a cast load (load thread): drop the static
     *  instances AND suppress their recreation until
     *  clearExclusive() at the end of the load window. */
    static void releaseOthersForLoad() {
        VlcSmb.releaseBrowseLibForCast(true);
        LanMedia.releaseLibForCast(true);
    }

    /** Load window over (playing/paused/buffering/error/
     *  end/stop/device-lost/timeout): browsing may create
     *  its instance again. */
    static void clearExclusive() {
        VlcSmb.clearCastExclusive();
        LanMedia.clearCastExclusive();
    }
}
