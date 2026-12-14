package neel.nex.player.modules.smbserver;

import java.io.File;
import java.util.Arrays;

/** Immutable SMB server configuration. The password itself is
 *  never in here — only its NT hash, decrypted from the sealed
 *  settings store at start time. authRequired is false only
 *  when no username is configured (guest share); the module UI
 *  requires credentials, so in practice auth is always on and
 *  guest/anonymous logons fail cleanly with LOGON_FAILURE. */
final class SmbConfig {
    final File root;
    final String shareName;
    final String username;
    final byte[] ntHash; // 16 bytes or null for guest-only
    final boolean readOnly;
    final String bindIp;
    final int prefixLength;
    final int port;
    final String serverName;
    final byte[] serverGuid; // 16 bytes
    final int maxConnections;
    final long authFailureDelayMs;

    SmbConfig(File root, String shareName, String username, byte[] ntHash,
              boolean readOnly, String bindIp, int prefixLength, int port,
              String serverName, byte[] serverGuid, int maxConnections,
              long authFailureDelayMs) {
        this.root = root;
        this.shareName = shareName;
        this.username = username == null ? "" : username;
        this.ntHash = ntHash == null ? null : Arrays.copyOf(ntHash, ntHash.length);
        this.readOnly = readOnly;
        this.bindIp = bindIp;
        this.prefixLength = prefixLength;
        this.port = port;
        this.serverName = serverName;
        this.serverGuid = serverGuid != null && serverGuid.length == 16
                ? Arrays.copyOf(serverGuid, 16) : Ntlm.randomBytes(16);
        this.maxConnections = maxConnections > 0 ? maxConnections : 16;
        this.authFailureDelayMs = authFailureDelayMs;
    }

    boolean authRequired() {
        return !username.isEmpty() && ntHash != null && ntHash.length == 16;
    }

    /** Same-LAN check: remote must be a private IPv4 address in
     *  the same subnet as the bound Wi-Fi address (when the
     *  prefix is known). Loopback is allowed only when bound to
     *  loopback (unit tests). */
    boolean remoteAllowed(String remoteIp) {
        if (remoteIp == null) return false;
        if ("127.0.0.1".equals(bindIp)) return "127.0.0.1".equals(remoteIp);
        long remote = ipv4(remoteIp), local = ipv4(bindIp);
        if (remote < 0 || local < 0) return false;
        if (!isPrivate(remote)) return false;
        int prefix = prefixLength >= 8 && prefixLength <= 32 ? prefixLength : 24;
        long mask = prefix == 0 ? 0 : (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
        return (remote & mask) == (local & mask);
    }

    static long ipv4(String ip) {
        if (ip == null) return -1;
        String[] p = ip.split("\\.");
        if (p.length != 4) return -1;
        long v = 0;
        for (String part : p) {
            try {
                int n = Integer.parseInt(part);
                if (n < 0 || n > 255) return -1;
                v = (v << 8) | n;
            } catch (NumberFormatException e) { return -1; }
        }
        return v;
    }

    static boolean isPrivate(long ip) {
        long a = (ip >> 24) & 0xFF, b = (ip >> 16) & 0xFF;
        return a == 10 || (a == 172 && b >= 16 && b <= 31)
                || (a == 192 && b == 168) || (a == 169 && b == 254);
    }
}
