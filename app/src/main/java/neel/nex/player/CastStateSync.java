package neel.nex.player;

import java.util.ArrayList;
import java.util.List;

import neel.nex.player.modules.host.ModuleHost;

/** Host state broadcasts -> module wording (2.3.2, hard
 *  plan §5/§7/§11/§13). Connected from connect (VLC);
 *  Connecting while loading; Buffering/Playing once the
 *  receiver session is real; error wording is the host
 *  taxonomy text in state.error with its stage. The host
 *  500 ms position/volume tick only refreshes the UI —
 *  diagnostics log real transitions only, engine label
 *  is the literal vlc-renderer. Loads are host-routed
 *  (normal play casts when a TV is selected); this class
 *  only mirrors wording/diagnostics; the media
 *  notification is CastPlaybackService (5.4.17). */
final class CastStateSync {
    private CastStateSync() {}

    // 5.4.16 recursion guard: onState must never nest.
    private static boolean inOnState;
    private static ModuleHost.CastState queued;

    static void onDevices(CastHostState mod,
            List<ModuleHost.CastDevice> found) {
        List<ModuleHost.CastDevice> next = found == null
                ? new ArrayList<>() : new ArrayList<>(found);
        if (!sameDevices(mod.devices, next)) {
            StringBuilder names = new StringBuilder();
            for (ModuleHost.CastDevice d : next) {
                if (names.length() > 0) names.append(", ");
                names.append(d.name);
                if (!CastUtil.nz(d.type).isEmpty())
                    names.append(" (").append(d.type).append(')');
            }
            mod.log.add("devices=" + next.size()
                    + (next.isEmpty() ? "" : " " + names));
        }
        mod.devices = next;
        if (mod.devices.isEmpty() && !mod.hasSession() && mod.search == null)
            mod.status = CastUtil.NO_DEVICE_GUIDE;
        mod.refreshUi();
    }

    static void onState(CastHostState mod,
            ModuleHost.CastState state) {
        if (inOnState) { queued = state; return; }
        inOnState = true;
        try { onStateInner(mod, state); }
        finally {
            inOnState = false;
            ModuleHost.CastState q = queued;
            queued = null;
            if (q != null && q != state)
                mod.runOnMain(() -> onState(mod, q));
        }
    }

    private static void onStateInner(CastHostState mod,
            ModuleHost.CastState state) {
        ModuleHost.CastState prev = mod.castState;
        mod.castState = state;
        if (state == null) { mod.refreshUi(); return; }
        // Effective word: stage carries selected/discovering/
        // device-lost; playerState alone collapses them.
        String s = CastUtil.effectiveState(state.playerState,
                state.stage);
        String prevState = prev == null ? ""
                : CastUtil.effectiveState(prev.playerState,
                        prev.stage);
        boolean changed = prev == null
                || !s.equals(prevState)
                || !CastUtil.nz(state.stage)
                        .equals(CastUtil.nz(prev.stage))
                || state.errorCode != prev.errorCode
                || !CastUtil.nz(state.error)
                        .equals(CastUtil.nz(prev.error))
                || !state.deviceId.equals(prev.deviceId);
        // Error-text change alone counts (2.3.5): the host
        // reports a previous session's crash stage in the
        // error text with errorCode 0, and Diagnostics must
        // log it even when nothing else transitioned.
        // The host ticks position/volume every 500 ms;
        // only real transitions enter the diagnostics ring.
        if (changed) {
            mod.log.add("state=" + s
                    + " stage=" + CastUtil.nz(state.stage)
                    + " connected=" + state.connected
                    + " engine=vlc-renderer"
                    + " err=" + state.errorCode
                    + (state.error.isEmpty() ? ""
                            : " error=" + state.error)
);
        }
        // Volume is user-sent only (receiver unreadable):
        // log the first sent value of a session as sent=,
        // never known= — nothing was read from the TV.
        if ((prev == null || prev.volume < 0)
                && state.volume >= 0)
            mod.log.add("volume sent="
                    + Math.round(state.volume * 100));
        if (CastUtil.isSelectedPlus(s)) mod.selecting = false;

        switch (s) {
            case "selected":
                if (changed)
                    mod.status = "Connected to renderer '"
                            + mod.deviceName()
                            + "' — play a file normally"
                            + " and it will cast to the TV";
                break;
            case "loading":
                if (changed) {
                    mod.status = "Connecting to " + mod.deviceName() + "…";
                }
                break;
            case "buffering":
                if (changed) {
                    mod.status = "Buffering on " + mod.deviceName() + "…";
                }
                break;
            case "playing":
                if (changed) {
                    mod.status = "Playing on " + mod.deviceName();
                }
                break;
            case "paused":
                if (changed)
                    mod.status = "Paused on " + mod.deviceName();
                break;
            case "ended":
                if (changed) {
                    mod.status = "Finished on " + mod.deviceName() + ".";
                }
                break;
            case "error": {
                // Taxonomy wording comes from the host in
                // state.error; no codes or media types here.
                // Line one is the user wording; any vlc-log
                // tail after it stays in diagnostics (the
                // changed-state log above carries it whole).
                String msg = state.error.isEmpty()
                        ? "TV couldn't start that file."
                        : firstLine(state.error);
                if (changed) {
                    mod.status = msg;
                    mod.detailLine = mod.stage().isEmpty() ? msg
                            : msg + " (stage: " + mod.stage() + ")";
                    mod.stopService();
                    CastNotify.stop(mod.app());
                    mod.toast(mod.lastActivity.get(), msg);
                }
                break;
            }
            case "device-lost": {
                String msg = state.error.isEmpty()
                        ? "TV disconnected."
                        : firstLine(state.error);
                mod.selecting = false;
                if (changed) {
                    mod.status = msg;
                    mod.detailLine = mod.stage().isEmpty() ? msg
                            : msg + " (stage: " + mod.stage() + ")";
                    mod.stopService();
                    CastNotify.stop(mod.app());
                    mod.toast(mod.lastActivity.get(), msg);
                }
                break;
            }
            case "discovering":
                if (changed && mod.devices.isEmpty() && !mod.hasSession())
                    mod.status = "Searching for TVs on this Wi-Fi…";
                break;
            case "idle":
            default:
                mod.selecting = false;
                if (!mod.userStopping && prev != null
                        && CastUtil.isSelectedPlus(prevState)) {
                    // Plain disconnect: honest line, local
                    // playback behaviour is back.
                    mod.stopService();
                    CastNotify.stop(mod.app());
                    mod.castingTitle = "";
                    mod.status = "Disconnected from "
                            + mod.deviceName() + ".";
                    mod.selected = null;
                }
                break;
        }
        mod.refreshUi();
        if (changed) CastHeader.refreshAll();
    }

    /** First line of a host error (the rest, if any, is
     *  the vlc-log tail for diagnostics only). */
    private static String firstLine(String error) {
        int nl = error.indexOf('\n');
        return nl < 0 ? error : error.substring(0, nl);
    }

    private static boolean sameDevices(
            List<ModuleHost.CastDevice> a,
            List<ModuleHost.CastDevice> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++)
            if (!a.get(i).id.equals(b.get(i).id)) return false;
        return true;
    }
}
