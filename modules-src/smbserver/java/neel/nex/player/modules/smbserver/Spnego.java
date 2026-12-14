package neel.nex.player.modules.smbserver;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

/** Minimal SPNEGO (RFC 4178) DER for one mechanism: NTLMSSP.
 *  Builds NegTokenInit (negotiate security buffer) and
 *  NegTokenResp (session-setup responses); extracts the
 *  mechToken/responseToken from client tokens. Raw NTLMSSP
 *  (no SPNEGO wrapper, some Linux/mac clients) is handled by
 *  the caller checking Ntlm.isNtlmssp first. Pure Java. */
final class Spnego {
    private Spnego() {}

    // OID 1.3.6.1.5.5.2 (SPNEGO), 1.3.6.1.4.1.311.2.2.10 (NTLMSSP)
    private static final byte[] OID_SPNEGO = {
            0x2B, 0x06, 0x01, 0x05, 0x05, 0x02};
    private static final byte[] OID_NTLMSSP = {
            0x2B, 0x06, 0x01, 0x04, 0x01, (byte) 0x82, 0x37, 0x02, 0x02, 0x0A};

    /** Negotiate response security buffer: NegTokenInit offering
     *  only NTLMSSP. */
    static byte[] negTokenInit() {
        // MechTypeList ::= SEQUENCE OF MechType (OID)
        byte[] mechList = seq(oid(OID_NTLMSSP));
        // NegTokenInit ::= SEQUENCE { mechTypes [0], ... },
        // wrapped in CHOICE [0] inside the GSS initial token:
        // [APPLICATION 0] { OID, [0] NegTokenInit }
        byte[] init = tag(0xA0, seq(tag(0xA0, mechList)));
        return tag(0x60, concat(oid(OID_SPNEGO), init));
    }

    /** Session-setup response: NegTokenResp with negState
     *  (0 accept-completed, 1 accept-incomplete), supportedMech
     *  NTLMSSP, and an optional responseToken (the NTLM
     *  challenge, or null on final success). */
    static byte[] negTokenResp(int negState, byte[] responseToken) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        // negState [0] ENUMERATED
        write(body, tag(0xA0, tlv(0x0A, new byte[]{(byte) negState})));
        // supportedMech [1] OID
        write(body, tag(0xA1, oid(OID_NTLMSSP)));
        // responseToken [2] OCTET STRING
        if (responseToken != null)
            write(body, tag(0xA2, tlv(0x04, responseToken)));
        // NegotiationToken CHOICE [1] wraps NegTokenResp.
        return tag(0xA1, seq(body.toByteArray()));
    }

    /** Extract the NTLMSSP token from a client security buffer:
     *  SPNEGO NegTokenInit mechToken [2] or NegTokenResp
     *  responseToken [2]. Returns null when not SPNEGO/empty. */
    static byte[] extractToken(byte[] buffer) {
        if (buffer == null || buffer.length == 0) return null;
        if (Ntlm.isNtlmssp(buffer)) return buffer;
        // Walk top-level TLVs looking for a nested NTLMSSP blob:
        // the token is an OCTET STRING whose content starts with
        // the NTLMSSP signature. A bounded recursive scan is
        // simpler and safer than a full DER parser here.
        return findNtlm(buffer, 0, buffer.length, 0);
    }

    private static byte[] findNtlm(byte[] b, int off, int end, int depth) {
        if (depth > 6) return null;
        int i = off;
        while (i + 2 <= end) {
            int tagByte = b[i] & 0xFF;
            int[] len = readLength(b, i + 1, end);
            if (len == null) return null;
            int contentOff = len[1];
            int contentLen = len[0];
            if (contentOff + contentLen > end) return null;
            if (tagByte == 0x04 && contentLen >= 12
                    && Ntlm.isNtlmssp(Arrays.copyOfRange(b, contentOff,
                            Math.min(b.length, contentOff + 12)))) {
                return Arrays.copyOfRange(b, contentOff, contentOff + contentLen);
            }
            // Constructed tags: recurse into content.
            if ((tagByte & 0x20) != 0) {
                byte[] found = findNtlm(b, contentOff, contentOff + contentLen,
                        depth + 1);
                if (found != null) return found;
            }
            i = contentOff + contentLen;
        }
        return null;
    }

    /** DER length at pos: returns {length, contentOffset}. */
    private static int[] readLength(byte[] b, int pos, int end) {
        if (pos >= end) return null;
        int first = b[pos] & 0xFF;
        if (first < 0x80) return new int[]{first, pos + 1};
        int n = first & 0x7F;
        if (n == 0 || n > 3 || pos + 1 + n > end) return null;
        int len = 0;
        for (int i = 0; i < n; i++) len = (len << 8) | (b[pos + 1 + i] & 0xFF);
        return new int[]{len, pos + 1 + n};
    }

    // ------------------------------------------------ DER build
    private static byte[] oid(byte[] encoded) { return tlv(0x06, encoded); }
    private static byte[] seq(byte[] content) { return tlv(0x30, content); }
    private static byte[] tag(int tagByte, byte[] content) {
        return tlv(tagByte, content);
    }
    private static byte[] tlv(int tagByte, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tagByte);
        int len = content.length;
        if (len < 0x80) {
            out.write(len);
        } else if (len <= 0xFF) {
            out.write(0x81); out.write(len);
        } else {
            out.write(0x82); out.write(len >> 8); out.write(len);
        }
        write(out, content);
        return out.toByteArray();
    }
    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
    private static void write(ByteArrayOutputStream out, byte[] b) {
        out.write(b, 0, b.length);
    }
}
