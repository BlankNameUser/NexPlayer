package neel.nex.player;

import java.util.Locale;

/** Pure helpers for Cast (2.3.2): the §7 control-gating
 *  matrix and diagnostics redaction. Source resolution and
 *  load routing live in the host (normal play casts when a
 *  renderer is selected, VLC-style); the module only selects
 *  the renderer and mirrors state. No credential ever
 *  appears here; nothing logs. */
final class CastUtil {
    private CastUtil() {}

    /** Shown wherever no Chromecast is found. */
    static final String NO_DEVICE_GUIDE =
            "No Chromecast found. The TV needs Chromecast built-in "
            + "(or a Chromecast plugged in), turned on, on the same "
            + "Wi-Fi as this phone. Then search again.";

    static String nz(String s) { return s == null ? "" : s; }

    /** The module's state word. Host playerState is coarse;
     *  the fine word is CastState.stage. Prefer stage, fall
     *  back to playerState, map stopping to idle. */
    static String effectiveState(String playerState, String stage) {
        String s = nz(stage).isEmpty() ? nz(playerState) : stage;
        return s.isEmpty() || "stopping".equals(s) ? "idle" : s;
    }

    // ---- §7 state gating (host state machine mirror) ----

    /** Selected or beyond: a TV is chosen, Stop applies. */
    static boolean isSelectedPlus(String state) {
        return "selected".equals(state) || "loading".equals(state)
                || "buffering".equals(state) || "playing".equals(state)
                || "paused".equals(state) || "ended".equals(state)
                || "error".equals(state) || "device-lost".equals(state);
    }

    /** A load may start now (host routing: fresh, replay,
     *  retry, or replace). Loading/buffering drops it. */
    static boolean canLoad(String state) {
        return "selected".equals(state) || "ended".equals(state)
                || "error".equals(state) || "playing".equals(state)
                || "paused".equals(state);
    }

    static boolean canPlay(String state) {
        return "paused".equals(state);
    }

    static boolean canPause(String state) {
        return "playing".equals(state) || "buffering".equals(state);
    }

    static boolean canSeek(String state, long durationMs) {
        return durationMs > 0 && ("playing".equals(state)
                || "paused".equals(state)
                || "buffering".equals(state));
    }

    /** Volume from selected through paused; not ended/error. */
    static boolean canVolume(String state) {
        return "selected".equals(state) || "loading".equals(state)
                || "buffering".equals(state) || "playing".equals(state)
                || "paused".equals(state);
    }

    /** Primary-button label for the module screen. */
    static String playPauseLabel(String state) {
        if (canPause(state)) return "Pause";
        return "Play";
    }

    static boolean playPauseEnabled(String state) {
        return canPause(state) || canPlay(state);
    }

    // ---- diagnostics redaction (§12) ----

    /** Strips URI userinfo and secret-looking values so
     *  diagnostics can be copied/pasted safely. */
    static String redact(String text) {
        if (text == null) return "";
        String out = text.replaceAll("://\\S+@(?=[^/\\s]*(?:/|\\s|$))",
                "://***@");
        out = out.replaceAll(
                "(?i)(password|passwd|pass|token|secret|key)=[^&\\s]*",
                "$1=***");
        return out;
    }

    static String time(long ms) {
        if (ms < 0) ms = 0;
        long s = ms / 1000;
        long h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        return h > 0
                ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec)
                : String.format(Locale.ROOT, "%d:%02d", m, sec);
    }
}
