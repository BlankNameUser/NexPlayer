package neel.nex.player;

/** Pure helpers for the host cast crash diagnostics
 *  (5.4.12): the persisted stage log, the applied-renderer
 *  tracking rule, and the SMB userinfo check.
 *
 *  The stage log (cacheDir/cast-stage.log, written by
 *  CastVlcEngine) is one redacted line per stage —
 *  "stage=<token>" plus optionally " scheme=<scheme>" —
 *  appended and flushed as each stage is reached, with a
 *  clean-shutdown marker when a session ends through
 *  stop/disconnect. A native crash cannot write anything,
 *  so on the next engine start a log whose last stage is
 *  not the clean marker names where the previous session
 *  died. No URI, host, or credential ever enters a line:
 *  stage tokens are fixed words, the only detail allowed
 *  is the media scheme. */
final class CastStageLog {
    /** Append one marker from outside the engine (player
     *  click/route/teardown), flushed+synced. */
    static void append(android.content.Context ctx,
                       String stage) {
        try {
            java.io.File f = new java.io.File(
                    ctx.getCacheDir(), "cast-stage.log");
            try (java.io.FileOutputStream out =
                    new java.io.FileOutputStream(f, true)) {
                out.write(line(stage, "").getBytes(
                        java.nio.charset.StandardCharsets.UTF_8));
                out.flush();
                out.getFD().sync();
            }
        } catch (Exception ignored) {}
    }
    private CastStageLog() {}

    static final String CLEAN = "clean-shutdown";

    /** One log line. Stage/detail are reduced to safe
     *  tokens so nothing caller-controlled (a URI, a title,
     *  a credential) can ever reach the file. */
    static String line(String stage, String scheme) {
        StringBuilder sb = new StringBuilder("stage=")
                .append(token(stage));
        String s = token(scheme);
        if (!s.isEmpty()) sb.append(" scheme=").append(s);
        return sb.append('\n').toString();
    }

    private static String token(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '_')
                sb.append(c);
            else if (c >= 'A' && c <= 'Z')
                sb.append(Character.toLowerCase(c));
        }
        return sb.toString();
    }

    /** Stage the previous session ended at without a clean
     *  shutdown, or "" when the log is empty/unreadable or
     *  ends clean. A clean marker followed by new stages
     *  (a later session in the same file) reports the new
     *  session's last stage, not the clean one. */
    static String previousStage(String content) {
        if (content == null || content.isEmpty()) return "";
        String last = "";
        boolean clean = false;
        for (String raw : content.split("\n")) {
            String stage = stageOf(raw.trim());
            if (stage.isEmpty()) continue;
            last = stage;
            clean = CLEAN.equals(stage);
        }
        // 5.4.15: only an IN-FLIGHT stage is a death.
        // Selecting a TV (connect/renderer-apply-done) and
        // closing the app ended at renderer-apply in
        // 5.4.14 diagnostics and read as a crash there;
        // it is an idle end. Same for event-*/stop/error
        // ends: session over, not died mid-step.
        return clean || !inFlight(last) ? "" : last;
    }

    /** Stages whose NEXT marker must follow in the same
     *  process; ending here means the process died (or
     *  was killed) mid-step. */
    static boolean inFlight(String stage) {
        switch (stage == null ? "" : stage) {
            case "discovery-start": case "shared-libvlc":
            case "renderer-apply": case "route-cast":
            case "cast-start-teardown": case "load-submit":
            case "shared-libvlc-load": case "resolve-ok":
            case "media-create-end": case "set-media":
            case "parse-start": case "play":
            case "release":
                return true;
            default:
                return false;
        }
    }

    private static String stageOf(String line) {
        if (!line.startsWith("stage=")) return "";
        String rest = line.substring("stage=".length());
        int sp = rest.indexOf(' ');
        return token(sp < 0 ? rest : rest.substring(0, sp));
    }

    /** Diagnostics wording for a previous unclean end.
     *  Neutral on purpose: an error/end stage is also a
     *  possible last line, not only a crash. */
    static String previousMessage(String stage) {
        if (stage == null || stage.isEmpty()) return "";
        return "Previous cast session ended at stage "
                + token(stage)
                + " without a clean shutdown";
    }

    /** Applied-renderer rule (VLC PlayerController):
     *  setRenderer runs at player creation and when the
     *  selection actually changes — never per load, where
     *  it restarts the sout chain natively. appliedId is
     *  null when nothing was applied to this player yet;
     *  "" means a null renderer was applied. */
    static boolean rendererNeedsApply(String appliedId,
                                      String selectedId) {
        if (appliedId == null) return true;
        return !appliedId.equals(
                selectedId == null ? "" : selectedId);
    }

    /** True when the URI authority carries userinfo
     *  (smb://user:pass@host/...). SMB login media options
     *  must only be added when this is false — duplicating
     *  credentials against userinfo is a divergence from
     *  the local player, which passes one or the other. */
    static boolean hasUserinfo(String uri) {
        if (uri == null) return false;
        int schemeEnd = uri.indexOf("://");
        if (schemeEnd < 0) return false;
        String rest = uri.substring(schemeEnd + 3);
        int end = rest.length();
        for (char sep : new char[] {'/', '?', '#'}) {
            int i = rest.indexOf(sep);
            if (i >= 0 && i < end) end = i;
        }
        return rest.substring(0, end).indexOf('@') >= 0;
    }
}
