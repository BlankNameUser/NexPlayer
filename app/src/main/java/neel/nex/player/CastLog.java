package neel.nex.player;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/** Diagnostics ring (host 5.4.13, hard plan §12): last 20 events
 *  with timestamps, shown on the Cast page and copyable by
 *  long-press. Every line is redacted on the way in (SMB
 *  userinfo / secret query values never survive), so the
 *  copied text is safe to paste. The engine label is the
 *  literal vlc-renderer — there is no other engine.
 *  Pure logic, unit-tested with a fake clock. */
final class CastLog {
    interface Clock { long nowMs(); }

    static final int MAX = 20;
    private final ArrayDeque<String> lines = new ArrayDeque<>();
    private final Clock clock;

    CastLog() { this(System::currentTimeMillis); }
    CastLog(Clock clock) { this.clock = clock; }

    synchronized void add(String event) {
        String t = new SimpleDateFormat("HH:mm:ss", Locale.US)
                .format(new Date(clock.nowMs()));
        lines.addLast(t + " " + CastUtil.redact(event));
        while (lines.size() > MAX) lines.removeFirst();
    }

    synchronized String text() {
        if (lines.isEmpty()) return "No cast events yet.";
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(line);
        }
        return sb.toString();
    }

    /** Clipboard form: engine named once, lines already safe. */
    synchronized String copyText() {
        return "Cast diagnostics engine=vlc-renderer\n" + text();
    }

    synchronized int size() { return lines.size(); }
}
