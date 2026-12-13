package neel.nex.player;

/**
 * SMB signing mode (Settings › Advanced): one three-way choice,
 * no separate toggle. Pure logic, no Android — unit-tested.
 *
 *  - OFF   ("Sign Off"): signing off everywhere — JCIFS
 *    browse/login, JCIFS copy workers and the SMBJ copy engine
 *    (unsigned SMB 2.1 fast path). Fastest; possibly vulnerable
 *    on the LAN only.
 *  - ON    ("Sign On"): signing on everywhere, including bulk
 *    copy in both directions (SMBJ signed, SMB 3.1.1/3.0.2/3.0/
 *    2.1; unsigned fallback only if negotiation itself fails).
 *    More security, less speed.
 *  - SMART ("Smart Signing", the default): browse/login always
 *    signed (JCIFS), bulk copy unsigned on the fast SMB 2.1
 *    path in both directions.
 *
 * libVLC browse/playback has no signing option to set (its SMB
 * options are user/password/domain/force-v1), so playback
 * signing stays whatever the server requires; the modes above
 * govern every connection this app configures itself (JCIFS +
 * SMBJ). A mode change applies to the next connection/copy:
 * SMBJ and JCIFS copy workers read it fresh, a new SmbClient
 * reads it at construction.
 */
public final class SmbSigning {
    public static final String OFF = "off";
    public static final String ON = "on";
    public static final String SMART = "smart";
    public static final String DEFAULT = SMART;

    private SmbSigning() {}

    /** Any unknown/missing value is Smart — never silently Off. */
    public static String normalize(String mode) {
        if (OFF.equals(mode) || ON.equals(mode)) return mode;
        return SMART;
    }

    /** JCIFS browse/login (base context) signing for a mode. */
    public static boolean jcifsSigned(String mode) {
        return !OFF.equals(normalize(mode));
    }

    /** Bulk-copy signing (SMBJ + JCIFS copy workers) for a mode. */
    public static boolean copySigned(String mode) {
        return ON.equals(normalize(mode));
    }

    /** Short label for log/diagnostic lines. */
    public static String label(String mode) {
        String m = normalize(mode);
        if (OFF.equals(m)) return "Sign Off";
        if (ON.equals(m)) return "Sign On";
        return "Smart Sign";
    }
}
