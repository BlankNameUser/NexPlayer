package neel.nex.player.modules.smbserver;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** SMB2 wire constants + little-endian buffer helpers (pure Java,
 *  no Android imports — unit-tested on the JVM and shipped only
 *  inside smb-server.nx). MS-SMB2 subset: dialects 2.0.2/2.1. */
final class Smb2 {
    private Smb2() {}

    static final int HEADER = 64;
    static final int DIALECT_202 = 0x0202;
    static final int DIALECT_210 = 0x0210;
    static final int DIALECT_WILDCARD = 0x02FF;

    // Commands
    static final int CMD_NEGOTIATE = 0, CMD_SESSION_SETUP = 1, CMD_LOGOFF = 2,
            CMD_TREE_CONNECT = 3, CMD_TREE_DISCONNECT = 4, CMD_CREATE = 5,
            CMD_CLOSE = 6, CMD_FLUSH = 7, CMD_READ = 8, CMD_WRITE = 9,
            CMD_LOCK = 10, CMD_IOCTL = 11, CMD_CANCEL = 12, CMD_ECHO = 13,
            CMD_QUERY_DIRECTORY = 14, CMD_CHANGE_NOTIFY = 15,
            CMD_QUERY_INFO = 16, CMD_SET_INFO = 17, CMD_OPLOCK_BREAK = 18;

    // Header flags
    static final int FLAG_SERVER_TO_REDIR = 0x00000001;
    static final int FLAG_RELATED = 0x00000004;
    static final int FLAG_SIGNED = 0x00000008;

    // NTSTATUS
    static final int ST_SUCCESS = 0x00000000;
    static final int ST_BUFFER_OVERFLOW = 0x80000005;
    static final int ST_NO_MORE_FILES = 0x80000006;
    static final int ST_PIPE_EMPTY = 0xC00000D9;
    static final int ST_INFO_LENGTH_MISMATCH = 0xC0000004;
    static final int ST_INVALID_INFO_CLASS = 0xC0000003;
    static final int ST_INVALID_HANDLE = 0xC0000008;
    static final int ST_INVALID_PARAMETER = 0xC000000D;
    static final int ST_NO_SUCH_FILE = 0xC000000F;
    static final int ST_END_OF_FILE = 0xC0000011;
    static final int ST_MORE_PROCESSING = 0xC0000016;
    static final int ST_ACCESS_DENIED = 0xC0000022;
    static final int ST_BUFFER_TOO_SMALL = 0xC0000023;
    static final int ST_OBJECT_NAME_INVALID = 0xC0000033;
    static final int ST_OBJECT_NAME_NOT_FOUND = 0xC0000034;
    static final int ST_OBJECT_NAME_COLLISION = 0xC0000035;
    static final int ST_OBJECT_PATH_NOT_FOUND = 0xC000003A;
    static final int ST_SHARING_VIOLATION = 0xC0000043;
    static final int ST_FILE_LOCK_CONFLICT = 0xC0000054;
    static final int ST_LOCK_NOT_GRANTED = 0xC0000055;
    static final int ST_DELETE_PENDING = 0xC0000056;
    static final int ST_RANGE_NOT_LOCKED = 0xC000007E;
    static final int ST_DISK_FULL = 0xC000007F;
    static final int ST_BAD_NETWORK_NAME = 0xC00000CC;
    static final int ST_NOT_SUPPORTED = 0xC00000BB;
    static final int ST_FILE_IS_A_DIRECTORY = 0xC00000BA;
    static final int ST_NOT_A_DIRECTORY = 0xC0000103;
    static final int ST_DIRECTORY_NOT_EMPTY = 0xC0000101;
    static final int ST_CANNOT_DELETE = 0xC0000121;
    static final int ST_LOGON_FAILURE = 0xC000006D;
    static final int ST_USER_SESSION_DELETED = 0xC0000203;
    static final int ST_NETWORK_NAME_DELETED = 0xC00000C9;
    static final int ST_NOT_IMPLEMENTED = 0xC0000002;

    // File attributes
    static final int ATTR_READONLY = 0x01, ATTR_HIDDEN = 0x02,
            ATTR_SYSTEM = 0x04, ATTR_DIRECTORY = 0x10,
            ATTR_ARCHIVE = 0x20, ATTR_NORMAL = 0x80;

    // Access masks
    static final int ACC_READ_DATA = 0x00000001, ACC_WRITE_DATA = 0x00000002,
            ACC_APPEND_DATA = 0x00000004, ACC_READ_EA = 0x00000008,
            ACC_WRITE_EA = 0x00000010, ACC_EXECUTE = 0x00000020,
            ACC_DELETE_CHILD = 0x00000040, ACC_READ_ATTRS = 0x00000080,
            ACC_WRITE_ATTRS = 0x00000100, ACC_DELETE = 0x00010000,
            ACC_READ_CONTROL = 0x00020000, ACC_WRITE_DAC = 0x00040000,
            ACC_WRITE_OWNER = 0x00080000, ACC_SYNCHRONIZE = 0x00100000,
            ACC_GENERIC_ALL = 0x10000000, ACC_GENERIC_EXECUTE = 0x20000000,
            ACC_GENERIC_WRITE = 0x40000000, ACC_GENERIC_READ = 0x80000000,
            ACC_MAXIMUM_ALLOWED = 0x02000000;
    static final int ACC_WRITE_ANY = ACC_WRITE_DATA | ACC_APPEND_DATA
            | ACC_WRITE_EA | ACC_WRITE_ATTRS | ACC_DELETE | ACC_DELETE_CHILD
            | ACC_WRITE_DAC | ACC_WRITE_OWNER;
    static final int ACC_GENERIC_READ_MAP = ACC_READ_DATA | ACC_READ_EA
            | ACC_READ_ATTRS | ACC_READ_CONTROL | ACC_SYNCHRONIZE;
    static final int ACC_GENERIC_WRITE_MAP = ACC_WRITE_DATA | ACC_APPEND_DATA
            | ACC_WRITE_EA | ACC_WRITE_ATTRS | ACC_READ_CONTROL
            | ACC_SYNCHRONIZE;
    static final int ACC_GENERIC_EXECUTE_MAP = ACC_EXECUTE | ACC_READ_ATTRS
            | ACC_READ_CONTROL | ACC_SYNCHRONIZE;
    static final int ACC_ALL = 0x001F01FF;
    static final int ACC_READONLY_MAX = ACC_GENERIC_READ_MAP | ACC_EXECUTE;

    /** Expand generic access bits to specific rights. */
    static int expandAccess(int desired, boolean readOnlyShare) {
        int out = desired & ~(ACC_GENERIC_ALL | ACC_GENERIC_EXECUTE
                | ACC_GENERIC_WRITE | ACC_GENERIC_READ | ACC_MAXIMUM_ALLOWED);
        if ((desired & ACC_GENERIC_READ) != 0) out |= ACC_GENERIC_READ_MAP;
        if ((desired & ACC_GENERIC_WRITE) != 0) out |= ACC_GENERIC_WRITE_MAP;
        if ((desired & ACC_GENERIC_EXECUTE) != 0) out |= ACC_GENERIC_EXECUTE_MAP;
        if ((desired & ACC_GENERIC_ALL) != 0) out |= ACC_ALL;
        if ((desired & ACC_MAXIMUM_ALLOWED) != 0)
            out |= readOnlyShare ? ACC_READONLY_MAX : ACC_ALL;
        return out;
    }

    static long fileTime(long epochMillis) {
        return (epochMillis + 11644473600000L) * 10000L;
    }
    static long epochMillis(long fileTime) {
        return fileTime / 10000L - 11644473600000L;
    }

    // ------------------------------------------------ LE reads
    static int u8(byte[] b, int o) { return o < b.length ? b[o] & 0xFF : 0; }
    static int u16(byte[] b, int o) {
        return u8(b, o) | (u8(b, o + 1) << 8);
    }
    static int u32(byte[] b, int o) {
        return u8(b, o) | (u8(b, o + 1) << 8) | (u8(b, o + 2) << 16)
                | (u8(b, o + 3) << 24);
    }
    static long u64(byte[] b, int o) {
        return (u32(b, o) & 0xFFFFFFFFL) | ((long) u32(b, o + 4) << 32);
    }
    static String utf16(byte[] b, int o, int len) {
        if (o < 0 || len <= 0 || o >= b.length) return "";
        int n = Math.min(len, b.length - o);
        return new String(b, o, n, StandardCharsets.UTF_16LE);
    }
    static byte[] slice(byte[] b, int o, int len) {
        if (o < 0 || len <= 0 || o >= b.length) return new byte[0];
        int n = Math.min(len, b.length - o);
        return Arrays.copyOfRange(b, o, o + n);
    }

    /** Growable little-endian writer. */
    static final class W {
        byte[] buf = new byte[256];
        int len;
        W() {}
        W(int cap) { buf = new byte[Math.max(16, cap)]; }
        private void need(int n) {
            if (len + n > buf.length)
                buf = Arrays.copyOf(buf, Math.max(buf.length * 2, len + n));
        }
        W u8(int v) { need(1); buf[len++] = (byte) v; return this; }
        W u16(int v) { return u8(v).u8(v >> 8); }
        W u32(int v) { return u16(v).u16(v >> 16); }
        W u64(long v) { return u32((int) v).u32((int) (v >> 32)); }
        W bytes(byte[] b) {
            if (b == null) return this;
            need(b.length);
            System.arraycopy(b, 0, buf, len, b.length);
            len += b.length;
            return this;
        }
        W bytes(byte[] b, int off, int n) {
            need(n);
            System.arraycopy(b, off, buf, len, n);
            len += n;
            return this;
        }
        W zeros(int n) { need(n); Arrays.fill(buf, len, len + n, (byte) 0); len += n; return this; }
        W utf16(String s) { return bytes(s.getBytes(StandardCharsets.UTF_16LE)); }
        W align8() { while ((len & 7) != 0) u8(0); return this; }
        void put16(int o, int v) { buf[o] = (byte) v; buf[o + 1] = (byte) (v >> 8); }
        void put32(int o, int v) {
            put16(o, v); put16(o + 2, v >> 16);
        }
        void put64(int o, long v) { put32(o, (int) v); put32(o + 4, (int) (v >> 32)); }
        byte[] done() { return Arrays.copyOf(buf, len); }
    }

    static void put16(byte[] b, int o, int v) {
        b[o] = (byte) v; b[o + 1] = (byte) (v >> 8);
    }
    static void put32(byte[] b, int o, int v) {
        put16(b, o, v); put16(b, o + 2, v >> 16);
    }
    static void put64(byte[] b, int o, long v) {
        put32(b, o, (int) v); put32(b, o + 4, (int) (v >> 32));
    }
}
