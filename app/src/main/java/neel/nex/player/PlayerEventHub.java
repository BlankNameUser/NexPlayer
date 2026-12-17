package neel.nex.player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import neel.nex.player.modules.host.ModuleHost;

/** 5.1: player events for modules (scrobbling, skip-intro, stats).
 *  - Only modules whose manifest declares "player-events" can listen;
 *    that permission shows on the install warning.
 *  - URIs are sanitized: the SMB play URI carries the user's login as
 *    userinfo, and Vault/HTTP URLs can carry tokens in the query, so
 *    userinfo, query and fragment are always removed.
 *  - One Session per playback: start once, positions at most once a
 *    second, stop once and only after start.
 *  - A listener that throws is logged and skipped. */
final class PlayerEventHub {
    static final String PERMISSION = "player-events";
    static final long POSITION_INTERVAL_MS = 1000;

    /** The app-wide hub; tests make their own instances. */
    static final PlayerEventHub DEFAULT = new PlayerEventHub();

    private final Map<String, ModuleHost.PlayerEvents> listeners = new LinkedHashMap<>();

    /** False (and nothing registered) without the permission; null
     *  events unregisters. */
    synchronized boolean register(String moduleId, List<String> permissions,
                                  ModuleHost.PlayerEvents events) {
        if (events == null) { listeners.remove(moduleId); return true; }
        if (permissions == null || !permissions.contains(PERMISSION)) return false;
        listeners.put(moduleId, events);
        return true;
    }

    private synchronized List<Map.Entry<String, ModuleHost.PlayerEvents>> snapshot() {
        return new ArrayList<>(listeners.entrySet());
    }

    /** Removes userinfo ("user:pass@"), query and fragment. */
    static String sanitize(String uri) {
        if (uri == null) return "";
        String u = uri;
        int cut = indexOfAny(u, '?', '#');
        if (cut >= 0) u = u.substring(0, cut);
        int scheme = u.indexOf("://");
        if (scheme < 0) return u;
        int authStart = scheme + 3;
        int authEnd = u.indexOf('/', authStart);
        if (authEnd < 0) authEnd = u.length();
        int at = u.lastIndexOf('@', authEnd - 1);
        if (at >= authStart) u = u.substring(0, authStart) + u.substring(at + 1);
        return u;
    }

    private static int indexOfAny(String s, char a, char b) {
        int i = s.indexOf(a), j = s.indexOf(b);
        if (i < 0) return j;
        if (j < 0) return i;
        return Math.min(i, j);
    }

    /** The player activity for PlayerScreenEvents, or null while the
     *  user has Modules switched off (no module effects then). */
    static android.app.Activity screenFor(android.app.Activity player, boolean modulesOn) {
        return modulesOn ? player : null;
    }

    Session newSession() { return new Session(); }

    /** One playback of one file. */
    final class Session {
        private boolean started, stopped;
        private long lastPositionAt = Long.MIN_VALUE;

        void start(String uri, String title, long durationMs) {
            start(null, uri, title, durationMs);
        }

        /** {@code player} null: no PlayerScreenEvents calls. */
        void start(android.app.Activity player, String uri, String title, long durationMs) {
            if (started) return;
            started = true;
            String clean = sanitize(uri);
            String t = title == null ? "" : title;
            for (Map.Entry<String, ModuleHost.PlayerEvents> e : snapshot()) {
                try { e.getValue().onStart(clean, t, durationMs); }
                catch (Throwable x) { warn(e.getKey(), x); }
            }
            if (player == null) return;
            for (Map.Entry<String, ModuleHost.PlayerEvents> e : snapshot()) {
                if (!(e.getValue() instanceof ModuleHost.PlayerScreenEvents)) continue;
                try {
                    ((ModuleHost.PlayerScreenEvents) e.getValue())
                            .onPlayerScreenStart(player, clean, t);
                } catch (Throwable x) { warn(e.getKey(), x); }
            }
        }

        void position(long posMs, long nowMs) {
            if (!started || stopped) return;
            if (lastPositionAt != Long.MIN_VALUE && nowMs - lastPositionAt < POSITION_INTERVAL_MS) return;
            lastPositionAt = nowMs;
            for (Map.Entry<String, ModuleHost.PlayerEvents> e : snapshot()) {
                try { e.getValue().onPosition(posMs); }
                catch (Throwable x) { warn(e.getKey(), x); }
            }
        }

        void stop(long posMs, boolean completed) {
            if (!started || stopped) return;
            stopped = true;
            for (Map.Entry<String, ModuleHost.PlayerEvents> e : snapshot()) {
                try { e.getValue().onStop(posMs, completed); }
                catch (Throwable x) { warn(e.getKey(), x); }
            }
        }
    }

    private static void warn(String moduleId, Throwable t) {
        try { android.util.Log.w("NexModules", "player event failed in " + moduleId, t); }
        catch (Throwable ignored) { /* JVM unit tests: android.util.Log is a stub */ }
    }
}
