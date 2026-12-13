package neel.nex.player.modules.smbserver;

/** MD4 (RFC 1320) — needed for the NT password hash; neither the
 *  JVM nor Android ships MD4 in the standard providers. Pure
 *  Java, verified against the RFC test vectors in unit tests. */
final class Md4 {
    private Md4() {}

    static byte[] digest(byte[] input) {
        long bitLen = (long) input.length * 8L;
        int padded = input.length + 1;
        while ((padded % 64) != 56) padded++;
        byte[] msg = new byte[padded + 8];
        System.arraycopy(input, 0, msg, 0, input.length);
        msg[input.length] = (byte) 0x80;
        for (int i = 0; i < 8; i++)
            msg[padded + i] = (byte) (bitLen >>> (8 * i));

        int a = 0x67452301, b = 0xefcdab89, c = 0x98badcfe, d = 0x10325476;
        int[] x = new int[16];
        for (int off = 0; off < msg.length; off += 64) {
            for (int i = 0; i < 16; i++)
                x[i] = Smb2.u32(msg, off + i * 4);
            int aa = a, bb = b, cc = c, dd = d;
            // Round 1
            int[] s1 = {3, 7, 11, 19};
            for (int i = 0; i < 16; i++) {
                int f = (b & c) | (~b & d);
                a = rot(a + f + x[i], s1[i % 4]);
                int t = d; d = c; c = b; b = a; a = t;
            }
            // Round 2
            int[] s2 = {3, 5, 9, 13};
            int[] k2 = {0, 4, 8, 12, 1, 5, 9, 13, 2, 6, 10, 14, 3, 7, 11, 15};
            for (int i = 0; i < 16; i++) {
                int g = (b & c) | (b & d) | (c & d);
                a = rot(a + g + x[k2[i]] + 0x5a827999, s2[i % 4]);
                int t = d; d = c; c = b; b = a; a = t;
            }
            // Round 3
            int[] s3 = {3, 9, 11, 15};
            int[] k3 = {0, 8, 4, 12, 2, 10, 6, 14, 1, 9, 5, 13, 3, 11, 7, 15};
            for (int i = 0; i < 16; i++) {
                int h = b ^ c ^ d;
                a = rot(a + h + x[k3[i]] + 0x6ed9eba1, s3[i % 4]);
                int t = d; d = c; c = b; b = a; a = t;
            }
            a += aa; b += bb; c += cc; d += dd;
        }
        byte[] out = new byte[16];
        Smb2.put32(out, 0, a); Smb2.put32(out, 4, b);
        Smb2.put32(out, 8, c); Smb2.put32(out, 12, d);
        return out;
    }

    private static int rot(int v, int s) {
        return (v << s) | (v >>> (32 - s));
    }
}
