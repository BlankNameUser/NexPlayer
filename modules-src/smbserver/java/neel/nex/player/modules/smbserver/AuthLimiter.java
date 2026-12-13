package neel.nex.player.modules.smbserver;

import java.util.HashMap;
import java.util.Map;

/** Per-address authentication rate limiting: repeated logon
 *  failures lock that address out for a cooling-off period, so
 *  online password guessing against the LAN share is throttled
 *  hard. Success clears the record. Pure Java, clock injected
 *  for unit tests. */
final class AuthLimiter {
    static final int MAX_FAILURES = 8;
    static final long WINDOW_MS = 5 * 60 * 1000L;
    static final long LOCKOUT_MS = 5 * 60 * 1000L;

    private static final class Entry {
        int failures;
        long firstFailureMs;
        long lockedUntilMs;
    }

    private final Map<String, Entry> entries = new HashMap<>();

    synchronized boolean isLockedOut(String ip, long nowMs) {
        Entry e = entries.get(ip);
        return e != null && nowMs < e.lockedUntilMs;
    }

    synchronized void recordFailure(String ip, long nowMs) {
        Entry e = entries.get(ip);
        if (e == null) { e = new Entry(); entries.put(ip, e); }
        if (nowMs - e.firstFailureMs > WINDOW_MS) {
            e.failures = 0;
            e.firstFailureMs = nowMs;
        }
        if (e.failures == 0) e.firstFailureMs = nowMs;
        e.failures++;
        if (e.failures >= MAX_FAILURES) {
            e.lockedUntilMs = nowMs + LOCKOUT_MS;
            e.failures = 0;
            e.firstFailureMs = nowMs;
        }
        // Bound memory: forget stale unlocked entries.
        if (entries.size() > 256) {
            entries.values().removeIf(v -> nowMs >= v.lockedUntilMs
                    && nowMs - v.firstFailureMs > WINDOW_MS);
        }
    }

    synchronized void recordSuccess(String ip) {
        entries.remove(ip);
    }
}
