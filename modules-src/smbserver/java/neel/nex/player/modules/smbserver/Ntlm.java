package neel.nex.player.modules.smbserver;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** NTLMSSP / NTLMv2 server authentication (MS-NLMP subset, pure
 *  Java). Only NTLMv2 is accepted — LM and NTLMv1 responses are
 *  refused. The server never sees the plaintext password: it
 *  holds the NT hash (MD4 of UTF-16LE password), sealed at rest
 *  by the module settings store. */
final class Ntlm {
    private Ntlm() {}

    static final int FLAG_UNICODE = 0x00000001;
    static final int FLAG_REQUEST_TARGET = 0x00000004;
    static final int FLAG_SIGN = 0x00000010;
    static final int FLAG_SEAL = 0x00000020;
    static final int FLAG_NTLM = 0x00000200;
    static final int FLAG_ALWAYS_SIGN = 0x00008000;
    static final int FLAG_TARGET_TYPE_SERVER = 0x00020000;
    static final int FLAG_EXTENDED = 0x00080000;
    static final int FLAG_TARGET_INFO = 0x00800000;
    static final int FLAG_VERSION = 0x02000000;
    static final int FLAG_128 = 0x20000000;
    static final int FLAG_KEY_EXCH = 0x40000000;
    static final int FLAG_56 = 0x80000000;

    private static final SecureRandom RANDOM = new SecureRandom();

    static byte[] ntHash(String password) {
        return Md4.digest(password.getBytes(StandardCharsets.UTF_16LE));
    }

    static byte[] hmacMd5(byte[] key, byte[]... parts) {
        try {
            Mac mac = Mac.getInstance("HmacMD5");
            mac.init(new SecretKeySpec(key, "HmacMD5"));
            for (byte[] p : parts) mac.update(p);
            return mac.doFinal();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] hmacSha256(byte[] key, byte[] data, int off, int len) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            mac.update(data, off, len);
            return mac.doFinal();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** RC4 — only for decrypting the NTLM exported session key. */
    static byte[] rc4(byte[] key, byte[] data) {
        int[] s = new int[256];
        for (int i = 0; i < 256; i++) s[i] = i;
        int j = 0;
        for (int i = 0; i < 256; i++) {
            j = (j + s[i] + (key[i % key.length] & 0xFF)) & 0xFF;
            int t = s[i]; s[i] = s[j]; s[j] = t;
        }
        byte[] out = new byte[data.length];
        int a = 0, b = 0;
        for (int n = 0; n < data.length; n++) {
            a = (a + 1) & 0xFF;
            b = (b + s[a]) & 0xFF;
            int t = s[a]; s[a] = s[b]; s[b] = t;
            out[n] = (byte) (data[n] ^ s[(s[a] + s[b]) & 0xFF]);
        }
        return out;
    }

    static boolean isNtlmssp(byte[] b) {
        return b != null && b.length >= 12
                && b[0] == 'N' && b[1] == 'T' && b[2] == 'L' && b[3] == 'M'
                && b[4] == 'S' && b[5] == 'S' && b[6] == 'P' && b[7] == 0;
    }
    static int messageType(byte[] b) { return isNtlmssp(b) ? Smb2.u32(b, 8) : 0; }

    /** Type-1 NEGOTIATE flags (offset 12). */
    static int type1Flags(byte[] type1) {
        return type1.length >= 16 ? Smb2.u32(type1, 12) : 0;
    }

    /** Build the Type-2 CHALLENGE. Target name = server name;
     *  target info carries computer/domain names + timestamp so
     *  clients build a proper NTLMv2 blob. */
    static byte[] buildChallenge(String serverName, byte[] challenge,
                                 int clientFlags, long nowMillis) {
        int flags = FLAG_UNICODE | FLAG_REQUEST_TARGET | FLAG_NTLM
                | FLAG_ALWAYS_SIGN | FLAG_TARGET_TYPE_SERVER | FLAG_EXTENDED
                | FLAG_TARGET_INFO | FLAG_VERSION | FLAG_128 | FLAG_56;
        if ((clientFlags & FLAG_KEY_EXCH) != 0) flags |= FLAG_KEY_EXCH;
        if ((clientFlags & FLAG_SIGN) != 0) flags |= FLAG_SIGN;
        if ((clientFlags & FLAG_SEAL) != 0) flags |= FLAG_SEAL;

        byte[] target = serverName.getBytes(StandardCharsets.UTF_16LE);
        Smb2.W info = new Smb2.W();
        avPair(info, 2, serverName);            // NbDomainName
        avPair(info, 1, serverName);            // NbComputerName
        avPair(info, 4, "");                    // DnsDomainName
        avPair(info, 3, serverName.toLowerCase(Locale.US) + ".local");
        // MsvAvTimestamp (7): 8-byte FILETIME
        info.u16(7).u16(8).u64(Smb2.fileTime(nowMillis));
        info.u16(0).u16(0);                     // EOL
        byte[] infoBytes = info.done();

        int header = 56; // through Version field
        Smb2.W w = new Smb2.W(header + target.length + infoBytes.length);
        w.bytes("NTLMSSP\0".getBytes(StandardCharsets.US_ASCII));
        w.u32(2);
        w.u16(target.length).u16(target.length).u32(header);
        w.u32(flags);
        w.bytes(challenge);                     // 8-byte server challenge
        w.zeros(8);                             // reserved
        w.u16(infoBytes.length).u16(infoBytes.length)
                .u32(header + target.length);
        w.u8(10).u8(0).u16(0).u8(0).u8(0).u8(0).u8(15); // version 10.0 build 0, rev 15
        w.bytes(target);
        w.bytes(infoBytes);
        return w.done();
    }

    private static void avPair(Smb2.W w, int id, String value) {
        byte[] v = value.getBytes(StandardCharsets.UTF_16LE);
        w.u16(id).u16(v.length).bytes(v);
    }

    /** Parsed Type-3 AUTHENTICATE. */
    static final class Auth {
        String user = "", domain = "", workstation = "";
        byte[] ntResponse = new byte[0];
        byte[] encryptedSessionKey = new byte[0];
        int flags;
        int micOffset = -1;
    }

    private static byte[] field(byte[] b, int headerOff) {
        int len = Smb2.u16(b, headerOff);
        int off = Smb2.u32(b, headerOff + 4);
        if (len == 0 || off < 0 || off + len > b.length) return new byte[0];
        return Smb2.slice(b, off, len);
    }
    private static String fieldText(byte[] b, int headerOff, boolean unicode) {
        byte[] raw = field(b, headerOff);
        return new String(raw, unicode ? StandardCharsets.UTF_16LE
                : StandardCharsets.US_ASCII);
    }

    static Auth parseAuth(byte[] type3) {
        Auth a = new Auth();
        if (!isNtlmssp(type3) || messageType(type3) != 3 || type3.length < 64)
            return a;
        a.flags = Smb2.u32(type3, 60);
        boolean unicode = (a.flags & FLAG_UNICODE) != 0;
        a.ntResponse = field(type3, 20);
        a.domain = fieldText(type3, 28, unicode);
        a.user = fieldText(type3, 36, unicode);
        a.workstation = fieldText(type3, 44, unicode);
        a.encryptedSessionKey = field(type3, 52);
        int mic = 64 + ((a.flags & FLAG_VERSION) != 0 ? 8 : 0);
        if (type3.length >= mic + 16) a.micOffset = mic;
        return a;
    }

    /** Verify an NTLMv2 response. Returns the exported session
     *  key (16 bytes, also the SMB2 signing key) or null.
     *  Domain candidates: the domain the client sent, empty,
     *  the server name and WORKGROUP — clients differ in what
     *  they put there for a standalone server, and every
     *  candidate still requires proof of the password. */
    static byte[] verify(byte[] ntHash, String expectedUser, String serverName,
                         byte[] challenge, Auth auth,
                         byte[] type1, byte[] type2, byte[] type3) {
        if (ntHash == null || ntHash.length != 16) return null;
        if (!expectedUser.equalsIgnoreCase(auth.user)) return null;
        byte[] resp = auth.ntResponse;
        // NTLMv2: 16-byte proof + blob (signature 01 01 00 00).
        if (resp.length <= 24) return null; // LM/NTLMv1 refused
        byte[] proof = Smb2.slice(resp, 0, 16);
        byte[] blob = Smb2.slice(resp, 16, resp.length - 16);
        if (blob.length < 32 || blob[0] != 1 || blob[1] != 1) return null;

        String[] domains = {auth.domain, "", serverName, "WORKGROUP"};
        byte[] sessionBaseKey = null;
        for (String domain : domains) {
            if (domain == null) continue;
            byte[] ntowfv2 = hmacMd5(ntHash, (auth.user.toUpperCase(Locale.US)
                    + domain).getBytes(StandardCharsets.UTF_16LE));
            byte[] expect = hmacMd5(ntowfv2, challenge, blob);
            if (MessageDigest.isEqual(expect, proof)) {
                sessionBaseKey = hmacMd5(ntowfv2, proof);
                break;
            }
        }
        if (sessionBaseKey == null) return null;

        byte[] exported;
        if ((auth.flags & FLAG_KEY_EXCH) != 0
                && auth.encryptedSessionKey.length == 16) {
            exported = rc4(sessionBaseKey, auth.encryptedSessionKey);
        } else {
            exported = sessionBaseKey;
        }

        // MIC, when present and non-zero, must verify over the
        // three raw NTLMSSP messages with the MIC field zeroed.
        if (auth.micOffset >= 0 && type1 != null && type2 != null) {
            byte[] mic = Smb2.slice(type3, auth.micOffset, 16);
            boolean nonZero = false;
            for (byte v : mic) if (v != 0) { nonZero = true; break; }
            if (nonZero) {
                byte[] zeroed = type3.clone();
                for (int i = 0; i < 16; i++) zeroed[auth.micOffset + i] = 0;
                byte[] expect = hmacMd5(exported, type1, type2, zeroed);
                if (!MessageDigest.isEqual(expect, mic)) return null;
            }
        }
        return exported;
    }

    static byte[] randomBytes(int n) {
        byte[] b = new byte[n];
        RANDOM.nextBytes(b);
        return b;
    }
}
