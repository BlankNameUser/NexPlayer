package neel.nex.player;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Verbose/debug log files (6.0.3): one place that knows
 * where they live and how Save/Share combines them.
 *
 * Local playback logs to cache/vlc.log (Player/Audio
 * engines, only while verbose is on). Cast/browse share
 * one LibVLC instance that always file-logs to
 * cache/cast-vlc.log, plus cache/cast-stage.log stage
 * markers — so enabling verbose and then casting used to
 * leave vlc.log missing and Save wrongly said "enable
 * verbose". Now: enabling verbose seeds vlc.log at once
 * (the file exists before any playback), and Save/Share
 * exports one redacted bundle — vlc.log always, the cast
 * logs only while verbose is on (they can hold SMB
 * logins, so the verbose switch stays their privacy
 * gate). Turning verbose off still deletes vlc.log and
 * the shared copy (Prefs.deleteVlcLog).
 */
final class DebugLog {
    private DebugLog() {}

    static final String LOCAL = "vlc.log";
    static final String CAST = "cast-vlc.log";
    static final String STAGE = "cast-stage.log";
    private static final int CAP_PER_FILE = 6 * 1024 * 1024;

    static File localFile(Context ctx) {
        return new File(ctx.getCacheDir(), LOCAL);
    }

    /** Create vlc.log with a header if missing/empty, so
     *  the log exists from the moment verbose is switched
     *  on — Save/Share never dead-ends, and the native
     *  file logger appends/truncates a real file. */
    static void ensureSeed(Context ctx) {
        try {
            File f = localFile(ctx);
            if (f.isFile() && f.length() > 0) return;
            File dir = f.getParentFile();
            if (dir != null && !dir.isDirectory()) dir.mkdirs();
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(seedText().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            NexLog.survived("seed vlc.log", e);
        }
    }

    static String seedText() {
        return "NexPlayer verbose log enabled "
                + new java.text.SimpleDateFormat(
                        "yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                        .format(new java.util.Date())
                + "\nPlay a video (local or cast), then use "
                + "About > Save debug log.\n";
    }

    /** True when Save/Share has something real to export:
     *  verbose on (seed + any cast logs), or a local log
     *  left from an earlier verbose session. */
    static boolean hasSaveable(Context ctx) {
        if (new Prefs(ctx).verboseLogs()) {
            ensureSeed(ctx);
            return true;
        }
        File f = localFile(ctx);
        return f.isFile() && f.length() > 0;
    }

    /** One redacted bundle for Save/Share. Cast sections
     *  are included only while verbose is on. */
    static String combinedText(Context ctx) {
        boolean verbose = new Prefs(ctx).verboseLogs();
        if (verbose) ensureSeed(ctx);
        StringBuilder sb = new StringBuilder();
        appendSection(sb, LOCAL, readCapped(localFile(ctx)));
        if (verbose) {
            appendSection(sb, CAST,
                    readCapped(new File(ctx.getCacheDir(), CAST)));
            appendSection(sb, STAGE,
                    readCapped(new File(ctx.getCacheDir(), STAGE)));
        }
        return SecUtil.redact(sb.toString());
    }

    /** Pure section join (tested): empty sections are
     *  omitted, never a bare header. */
    static void appendSection(StringBuilder sb, String name,
                              String text) {
        if (text == null || text.trim().isEmpty()) return;
        if (sb.length() > 0) sb.append('\n');
        sb.append("===== ").append(name).append(" =====\n");
        sb.append(text);
        if (!text.endsWith("\n")) sb.append('\n');
    }

    private static String readCapped(File f) {
        if (f == null || !f.isFile() || f.length() == 0) return "";
        try {
            byte[] raw = new byte[(int) Math.min(
                    f.length(), CAP_PER_FILE)];
            try (InputStream in = new FileInputStream(f)) {
                int off = 0, n;
                while (off < raw.length
                        && (n = in.read(raw, off,
                                raw.length - off)) > 0) {
                    off += n;
                }
                return new String(raw, 0, off,
                        StandardCharsets.UTF_8);
            }
        } catch (Exception e) {
            NexLog.survived("read debug log", e);
            return "";
        }
    }
}
