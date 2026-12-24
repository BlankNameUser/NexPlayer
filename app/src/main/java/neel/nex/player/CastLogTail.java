package neel.nex.player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Tail filter for the cast instance's file log
 *  (cache/cast-vlc.log, 5.4.9, docs/CAST_HARD_PLAN.md §22).
 *  libvlc 3.6.5 has no Java log API, so the cast LibVLC
 *  always file-logs (CastVlcOptions) and, on
 *  EncounteredError, the engine reads the file tail and
 *  this pure filter keeps only the lines that can explain
 *  a sout/chromecast failure, redacts credentials, and
 *  caps the result before it is appended to the error
 *  detail the module shows in diagnostics. Pure, tested. */
final class CastLogTail {
    private CastLogTail() {}

    static final int MAX_LINES = 12;
    static final int MAX_CHARS = 1500;
    static final int MAX_LINE_CHARS = 240;

    private static final String[] KEYWORDS = {
            "chromecast", "sout", "transcode", "error"};

    /** Filtered tail of a whole log text, "" when nothing
     *  relevant is in it. Last matching lines win. */
    static String summarize(String logText) {
        if (logText == null || logText.isEmpty()) return "";
        return summarize(logText.split("\\r?\\n", -1));
    }

    static String summarize(String[] lines) {
        if (lines == null) return "";
        List<String> kept = new ArrayList<>();
        for (String raw : lines) {
            if (raw == null) continue;
            String line = clean(raw);
            if (line.isEmpty() || !relevant(line)) continue;
            kept.add(line);
        }
        while (kept.size() > MAX_LINES) kept.remove(0);
        StringBuilder out = new StringBuilder();
        for (String line : kept) {
            if (out.length() > 0) out.append('\n');
            out.append(line);
        }
        String text = out.toString();
        if (text.length() > MAX_CHARS) {
            // Keep the END (closest to the failure), on a
            // line boundary when one is in reach.
            text = text.substring(text.length() - MAX_CHARS);
            int nl = text.indexOf('\n');
            if (nl >= 0 && nl < MAX_LINE_CHARS)
                text = text.substring(nl + 1);
        }
        return text;
    }

    /** Error detail with the log tail appended, for the
     *  diagnostics the module logs from state.error. The
     *  first line stays the plain detail; the tail follows
     *  under a vlc-log marker so the module can show the
     *  first line in status/toast and keep the rest in
     *  diagnostics only. */
    static String appendToDetail(String detail, String tail) {
        String d = detail == null ? "" : detail;
        if (tail == null || tail.isEmpty()) return d;
        return (d.isEmpty() ? "" : d + "\n") + "vlc-log:\n" + tail;
    }

    private static boolean relevant(String line) {
        String lower = line.toLowerCase(Locale.ROOT);
        for (String k : KEYWORDS)
            if (lower.contains(k)) return true;
        return false;
    }

    /** One log line made safe: control chars to spaces,
     *  URI userinfo (SMB login) and secret-looking values
     *  redacted, length capped. Userinfo redaction is
     *  greedy to the last '@' before the path, so an
     *  email-style username cannot leak its tail. */
    static String clean(String raw) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            sb.append(c >= 0x20 && c != 0x7f ? c : ' ');
        }
        String line = sb.toString().trim();
        line = line.replaceAll("://\\S+@(?=[^/\\s]*(?:/|\\s|$))",
                "://***@");
        line = line.replaceAll(
                "(?i)(--smb-pwd|--smb-user|password|passwd|pwd"
                        + "|token|secret)=\\S*",
                "$1=***");
        if (line.length() > MAX_LINE_CHARS)
            line = line.substring(0, MAX_LINE_CHARS).trim() + "…";
        return line;
    }
}
