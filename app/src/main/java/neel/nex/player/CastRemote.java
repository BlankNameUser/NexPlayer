package neel.nex.player;

/** Remote controls + select watchdog (host 5.4.13, hard plan
 *  §7/§9). Loads are NOT issued here any more: normal file
 *  play routes to the selected renderer in the host
 *  (VLC-style), and the player overlay owns retry/replay.
 *  This class is the module page's play/pause/seek/volume,
 *  the never-infinite Selecting watchdog, and the
 *  State lives on CastHostState. Volume stays in the
 *  contract/engine but has no UI (5.4.17: receiver volume
 *  is unreadable, so no slider is shown anywhere). */
final class CastRemote {
    private CastRemote() {}

    static void play(CastHostState mod) {
        String s = mod.playerState();
        if (CastUtil.canPlay(s)) {
            mod.lastRequest = "PLAY";
            mod.log.add("PLAY");
            if (mod.host != null && mod.app() != null)
                mod.host.castPlay(mod.app());
        } else {
            mod.lastRequest = "PLAY(dropped-" + s + ")";
            mod.log.add("PLAY dropped state=" + s);
        }
        mod.refreshUi();
    }

    static void pause(CastHostState mod) {
        String s = mod.playerState();
        if (!CastUtil.canPause(s)) {
            mod.lastRequest = "PAUSE(dropped-" + s + ")";
            mod.log.add("PAUSE dropped state=" + s);
            return;
        }
        mod.log.add("PAUSE");
        mod.lastRequest = "PAUSE";
        if (mod.host != null && mod.app() != null)
            mod.host.castPause(mod.app());
    }

    static void seek(CastHostState mod, long positionMs) {
        if (!CastUtil.canSeek(mod.playerState(), mod.durationMs())) {
            mod.lastRequest = "SEEK(dropped-" + mod.playerState() + ")";
            mod.log.add("SEEK dropped state=" + mod.playerState());
            return;
        }
        mod.lastRequest = "SEEK";
        if (mod.host != null && mod.app() != null)
            mod.host.castSeek(mod.app(), positionMs);
    }

    static void volume(CastHostState mod, int percent) {
        if (!CastUtil.canVolume(mod.playerState())) {
            mod.lastRequest = "VOLUME(dropped-"
                    + mod.playerState() + ")";
            mod.refreshUi();
            return;
        }
        mod.lastRequest = "VOLUME";
        if (mod.host != null && mod.app() != null)
            mod.host.castSetVolume(mod.app(), percent / 100.0);
        mod.refreshUi();
    }

    /** Never infinite Selecting: if the host reports no
     *  selected state in 20 s, honest error + clear. */
    static void selectWatchdog(CastHostState mod,
            neel.nex.player.modules.host.ModuleHost.CastDevice device) {
        if (!mod.selecting) return;
        String deviceId = device.id;
        mod.runOnMainDelayed(() -> {
            if (mod.selecting && mod.selected != null
                    && deviceId.equals(mod.selected.id)
                    && !CastUtil.isSelectedPlus(mod.playerState())) {
                mod.selecting = false;
                mod.selected = null;
                mod.status = "Couldn't select " + device.name
                        + ". Check the TV is on and on this "
                        + "Wi-Fi, then search again.";
                mod.toast(mod.lastActivity.get(), mod.status);
                mod.refreshUi();
            }
        }, 20000);
    }

    // ---- foreground service ----

    /** 5.4.17: the cast notification is the mediaPlayback
     *  CastPlaybackService, started from the cast load path
     *  (CastNotify.start) — not the module dataSync proxy.
     *  Stop still clears that proxy too, so a service left
     *  by an older host never lingers. */
    static void stopService(CastHostState mod) {
        if (mod.host != null && mod.app() != null)
            mod.host.stopModuleService(mod.app());
        CastNotify.stop(mod.app());
    }
}
