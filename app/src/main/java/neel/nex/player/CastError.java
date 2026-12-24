package neel.nex.player;

import java.util.Locale;

/** Cast error taxonomy (docs/CAST_HARD_PLAN.md §11): every
 *  failure is named by code + stage with plain user wording.
 *  No generic numeric codes reach the UI; {@code errorCode} in
 *  the contract snapshot is the stable int of the code below,
 *  and {@code stage} names where it failed. Diagnostics detail
 *  is built only from redacted parts — credentials in an SMB
 *  URI's userinfo never enter an error string. Pure, tested. */
final class CastError extends Exception {
    enum Code {
        E_DISCOVERY(1, "discovery", "Couldn't search for TVs"),
        E_NO_DEVICE(2, "select", "That TV is no longer found"),
        E_DEVICE_LOST(3, "session", "TV disconnected"),
        E_NOT_SELECTED(4, "load", "Pick a TV first"),
        E_BUSY_DROPPED(5, "load", ""),
        E_URI_UNREADABLE(6, "resolve",
                "Phone couldn't open that file for casting"),
        E_URI_UNSUPPORTED(7, "resolve",
                "That kind of link can't be cast"),
        E_SMB_LOGIN(8, "load",
                "SMB login missing or expired — open the folder once"),
        E_LOAD(9, "load", "TV couldn't start that file"),
        E_LOAD_TIMEOUT(10, "load",
                "TV didn't start in 30s — try again"),
        E_PLAYBACK(11, "playback", "Playback stopped on TV"),
        E_PERMISSION(12, "api", "Cast permission not granted");

        final int number;
        final String stage;
        final String userText;

        Code(int number, String stage, String userText) {
            this.number = number;
            this.stage = stage;
            this.userText = userText;
        }
    }

    final Code code;
    /** Redacted diagnostics detail (scheme, device name, …). */
    final String detail;

    CastError(Code code, String detail) {
        super(code.name() + (detail == null || detail.isEmpty()
                ? "" : ": " + detail));
        this.code = code;
        this.detail = detail == null ? "" : detail;
    }

    String stage() { return code.stage; }
    int number() { return code.number; }

    /** User wording, with the detail appended when it helps.
     *  A multiline detail (5.4.9: detail + vlc-log tail,
     *  CastLogTail) keeps its first line in the parentheses
     *  and the tail after a newline, so the module can show
     *  line one as status/toast and log the whole text in
     *  diagnostics. */
    String userText() {
        if (detail.isEmpty()) return code.userText;
        int nl = detail.indexOf('\n');
        if (nl < 0) return code.userText + " (" + detail + ")";
        return code.userText + " (" + detail.substring(0, nl)
                + ")\n" + detail.substring(nl + 1);
    }

    /** Same error with a cast-vlc.log tail appended to the
     *  detail (EncounteredError diagnostics, 5.4.9). */
    CastError withLogTail(String tail) {
        if (tail == null || tail.isEmpty()) return this;
        return new CastError(code,
                CastLogTail.appendToDetail(detail, tail));
    }

    /** libVLC EncounteredError: before the first Playing event
     *  the load failed; after it, playback failed (§11). */
    static CastError encountered(boolean reachedPlaying,
                                 String scheme) {
        return new CastError(reachedPlaying
                ? Code.E_PLAYBACK : Code.E_LOAD,
                scheme == null || scheme.isEmpty()
                        ? "" : "scheme=" + scheme);
    }

    /** Lowercase scheme of a URI string, "" when there is none. */
    static String schemeOf(String uri) {
        if (uri == null) return "";
        int colon = uri.indexOf(':');
        if (colon <= 0) return "";
        String scheme = uri.substring(0, colon);
        return scheme.matches("[A-Za-z][A-Za-z0-9+.-]*")
                ? scheme.toLowerCase(Locale.ROOT) : "";
    }

    /** URI with any userinfo removed, safe for logs/errors:
     *  smb://user:pass@host/share -> smb://host/share. */
    static String redact(String uri) {
        if (uri == null) return "";
        int schemeEnd = uri.indexOf("://");
        if (schemeEnd < 0) return uri;
        int authStart = schemeEnd + 3;
        int slash = uri.indexOf('/', authStart);
        int authEnd = slash < 0 ? uri.length() : slash;
        int at = uri.lastIndexOf('@', authEnd - 1);
        if (at < authStart) return uri;
        return uri.substring(0, authStart) + uri.substring(at + 1);
    }
}
