package neel.nex.player.modules.smbserver;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.hierynomus.msdtyp.AccessMask;
import com.hierynomus.msfscc.FileAttributes;
import com.hierynomus.msfscc.fileinformation.FileIdBothDirectoryInformation;
import com.hierynomus.mssmb2.SMB2CreateDisposition;
import com.hierynomus.mssmb2.SMB2CreateOptions;
import com.hierynomus.mssmb2.SMB2Dialect;
import com.hierynomus.mssmb2.SMB2ImpersonationLevel;
import com.hierynomus.mssmb2.SMB2ShareAccess;
import com.hierynomus.smbj.SMBClient;
import com.hierynomus.smbj.SmbConfig;
import com.hierynomus.smbj.auth.AuthenticationContext;
import com.hierynomus.smbj.connection.Connection;
import com.hierynomus.smbj.session.Session;
import com.hierynomus.smbj.share.DiskShare;
import com.hierynomus.smbj.share.File;
import com.hierynomus.smbj.share.NamedPipe;
import com.hierynomus.smbj.share.PipeShare;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Protocol proof: a real SMB2 client (SMBJ, signing enabled,
 *  SMB 2.1) against our pure-Java server on loopback — negotiate,
 *  SPNEGO/NTLMv2 auth, tree connect, query directory, create /
 *  read / write / flush / close, read-only refusal, wrong
 *  password and guest refusal. Plus MD4/NTLM unit vectors. */
public class SmbProtocolTest {
    private java.io.File root;
    private SmbServer server;
    private int port;

    @Before public void setUp() throws Exception {
        root = Files.createTempDirectory("smb-root").toFile();
        write(new java.io.File(root, "movie.mkv"), "hello smb world");
        java.io.File sub = new java.io.File(root, "Series");
        assertTrue(sub.mkdir());
        write(new java.io.File(sub, "ep1.mkv"), "episode one");
        startServer(true);
    }

    @After public void tearDown() {
        if (server != null) server.stop();
    }

    private void startServer(boolean readOnly) {
        if (server != null) server.stop();
        neel.nex.player.modules.smbserver.SmbConfig cfg =
                new neel.nex.player.modules.smbserver.SmbConfig(root, "Share", "neel",
                Ntlm.ntHash("secret123"), readOnly, "127.0.0.1", 8, 0,
                "NEXPLAYER", new byte[16], 8, 0);
        server = new SmbServer(cfg);
        assertTrue("server start: " + server.lastError(), server.start());
        port = server.boundPort();
        assertTrue(port > 0);
    }

    private static void write(java.io.File f, String text) throws Exception {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    private DiskShare connect(String user, String pass) throws Exception {
        SmbConfig config = SmbConfig.builder()
                .withDialects(SMB2Dialect.SMB_2_1)
                .withSigningEnabled(true)
                .build();
        SMBClient client = new SMBClient(config);
        Connection connection = client.connect("127.0.0.1", port);
        assertEquals(SMB2Dialect.SMB_2_1,
                connection.getNegotiatedProtocol().getDialect());
        Session session = connection.authenticate(
                new AuthenticationContext(user, pass.toCharArray(), ""));
        return (DiskShare) session.connectShare("Share");
    }

    @Test public void md4AndNtHashVectors() {
        assertEquals("31d6cfe0d16ae931b73c59d7e0c089c0",
                hex(Md4.digest(new byte[0])));
        assertEquals("a448017aaf21d8525fc10ae87aa6729d",
                hex(Md4.digest("abc".getBytes(StandardCharsets.UTF_8))));
        // Well-known NT hash of "password".
        assertEquals("8846f7eaee8fb117ad06bdd830b7586c",
                hex(Ntlm.ntHash("password")));
    }

    @Test public void signedAuthListAndRead() throws Exception {
        try (DiskShare share = connect("neel", "secret123")) {
            List<FileIdBothDirectoryInformation> entries = share.list("");
            Set<String> names = new HashSet<>();
            for (FileIdBothDirectoryInformation e : entries)
                names.add(e.getFileName());
            assertTrue(names.toString(), names.contains("movie.mkv"));
            assertTrue(names.toString(), names.contains("Series"));

            List<FileIdBothDirectoryInformation> sub = share.list("Series");
            assertEquals(1, sub.size());
            assertEquals("ep1.mkv", sub.get(0).getFileName());

            try (File f = share.openFile("movie.mkv",
                    EnumSet.of(AccessMask.GENERIC_READ),
                    EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                    EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
                    SMB2CreateDisposition.FILE_OPEN,
                    EnumSet.noneOf(SMB2CreateOptions.class))) {
                byte[] buf = new byte[64];
                int n = f.read(buf, 0, 0, buf.length);
                assertEquals("hello smb world",
                        new String(buf, 0, n, StandardCharsets.UTF_8));
            }
            // Case-insensitive open, like Windows.
            assertTrue(share.fileExists("MOVIE.MKV"));
        }
    }

    @Test public void readOnlyRefusesWriteCreateDelete() throws Exception {
        try (DiskShare share = connect("neel", "secret123")) {
            try {
                share.openFile("new.txt",
                        EnumSet.of(AccessMask.GENERIC_WRITE),
                        EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                        EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
                        SMB2CreateDisposition.FILE_CREATE,
                        EnumSet.noneOf(SMB2CreateOptions.class));
                fail("read-only create must be refused");
            } catch (Exception expected) {
                // ACCESS_DENIED surfaces as an SMB API exception.
            }
            assertFalse(new java.io.File(root, "new.txt").exists());
            try {
                share.rm("movie.mkv");
                fail("read-only delete must be refused");
            } catch (Exception expected) {
            }
            assertTrue(new java.io.File(root, "movie.mkv").exists());
        }
    }

    @Test public void writableWriteReadRenameDelete() throws Exception {
        startServer(false);
        try (DiskShare share = connect("neel", "secret123")) {
            byte[] data = "written over smb".getBytes(StandardCharsets.UTF_8);
            try (File f = share.openFile("notes.txt",
                    EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.GENERIC_READ),
                    EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                    EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ,
                            SMB2ShareAccess.FILE_SHARE_WRITE,
                            SMB2ShareAccess.FILE_SHARE_DELETE),
                    SMB2CreateDisposition.FILE_OVERWRITE_IF,
                    EnumSet.noneOf(SMB2CreateOptions.class))) {
                f.write(data, 0, 0, data.length);
                f.flush();
            }
            assertEquals("written over smb", new String(Files.readAllBytes(
                    new java.io.File(root, "notes.txt").toPath()),
                    StandardCharsets.UTF_8));
            share.mkdir("New Folder");
            assertTrue(new java.io.File(root, "New Folder").isDirectory());
            share.rm("notes.txt");
            assertFalse(new java.io.File(root, "notes.txt").exists());
        }
    }

    @Test public void wrongPasswordAndGuestRefused() throws Exception {
        try {
            connect("neel", "wrong-password");
            fail("wrong password must be refused");
        } catch (Exception expected) {
        }
        try {
            connect("guest", "");
            fail("guest must be refused when auth is required");
        } catch (Exception expected) {
        }
        try {
            connect("", "");
            fail("anonymous must be refused when auth is required");
        } catch (Exception expected) {
        }
    }

    @Test public void traversalAndAdsRefused() {
        assertEquals(null, SmbPaths.normalizeRel("..\\secret.txt"));
        assertEquals(null, SmbPaths.normalizeRel("a\\..\\..\\secret"));
        assertEquals(null, SmbPaths.normalizeRel("movie.mkv:hidden"));
        assertEquals(null, SmbPaths.normalizeRel("CON.txt"));
        assertEquals("Series/ep1.mkv",
                SmbPaths.normalizeRel("\\Series\\ep1.mkv"));
        assertEquals("", SmbPaths.normalizeRel("\\"));
        // Symlink escape resolves outside the root -> refused.
        try {
            java.io.File outside = Files.createTempDirectory("smb-out").toFile();
            write(new java.io.File(outside, "secret.txt"), "x");
            Files.createSymbolicLink(new java.io.File(root, "escape").toPath(),
                    outside.toPath());
            assertEquals(null, SmbPaths.resolve(root, "escape/secret.txt"));
        } catch (Exception e) {
            fail("symlink test setup: " + e);
        }
    }

    @Test public void authLimiterLocksOut() {
        AuthLimiter limiter = new AuthLimiter();
        long now = 1_000_000L;
        for (int i = 0; i < AuthLimiter.MAX_FAILURES; i++) {
            assertFalse(limiter.isLockedOut("192.168.1.50", now));
            limiter.recordFailure("192.168.1.50", now + i);
        }
        assertTrue(limiter.isLockedOut("192.168.1.50", now + 100));
        assertFalse(limiter.isLockedOut("192.168.1.51", now + 100));
        assertFalse(limiter.isLockedOut("192.168.1.50",
                now + AuthLimiter.LOCKOUT_MS + 1000));
    }

    @Test public void lanGate() {
        neel.nex.player.modules.smbserver.SmbConfig cfg =
                new neel.nex.player.modules.smbserver.SmbConfig(root, "Share", "neel",
                Ntlm.ntHash("x"), true, "192.168.10.20", 24, 1445,
                "NEXPLAYER", new byte[16], 8, 0);
        assertTrue(cfg.remoteAllowed("192.168.10.55"));
        assertFalse(cfg.remoteAllowed("192.168.11.55")); // other subnet
        assertFalse(cfg.remoteAllowed("8.8.8.8"));       // public
        assertFalse(cfg.remoteAllowed("127.0.0.1"));     // loopback on LAN bind
    }


    @Test public void dialect202Fallback() throws Exception {
        SmbConfig config = SmbConfig.builder()
                .withDialects(SMB2Dialect.SMB_2_0_2)
                .withSigningEnabled(true)
                .build();
        SMBClient client = new SMBClient(config);
        try (Connection connection = client.connect("127.0.0.1", port)) {
            assertEquals(SMB2Dialect.SMB_2_0_2,
                    connection.getNegotiatedProtocol().getDialect());
            Session session = connection.authenticate(new AuthenticationContext(
                    "neel", "secret123".toCharArray(), ""));
            try (DiskShare share = (DiskShare) session.connectShare("Share")) {
                assertFalse(share.list("").isEmpty());
            }
        }
    }

    @Test public void largeFileQueryInfoAndRename() throws Exception {
        startServer(false);
        byte[] big = new byte[2 * 1024 * 1024 + 12345];
        new java.util.Random(42).nextBytes(big);
        try (DiskShare share = connect("neel", "secret123")) {
            try (File f = share.openFile("big.bin",
                    EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.GENERIC_READ),
                    EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                    EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ,
                            SMB2ShareAccess.FILE_SHARE_WRITE,
                            SMB2ShareAccess.FILE_SHARE_DELETE),
                    SMB2CreateDisposition.FILE_OVERWRITE_IF,
                    EnumSet.noneOf(SMB2CreateOptions.class))) {
                long done = 0;
                while (done < big.length) {
                    int chunk = (int) Math.min(512 * 1024, big.length - done);
                    done += f.write(big, done, (int) done, chunk);
                }
                f.flush();
                assertEquals(big.length, f.getFileInformation()
                        .getStandardInformation().getEndOfFile());
                byte[] back = new byte[big.length];
                long got = 0;
                while (got < back.length) {
                    int n = f.read(back, got, (int) got,
                            (int) Math.min(512 * 1024, back.length - got));
                    if (n < 0) break;
                    got += n;
                }
                assertEquals(big.length, got);
                assertArrayEquals(big, back);
            }
            try (File f = share.openFile("big.bin",
                    EnumSet.of(AccessMask.DELETE),
                    EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                    EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ,
                            SMB2ShareAccess.FILE_SHARE_WRITE,
                            SMB2ShareAccess.FILE_SHARE_DELETE),
                    SMB2CreateDisposition.FILE_OPEN,
                    EnumSet.noneOf(SMB2CreateOptions.class))) {
                f.rename("big-renamed.bin", false);
            }
            assertTrue(new java.io.File(root, "big-renamed.bin").isFile());
            assertFalse(new java.io.File(root, "big.bin").exists());
            // Filesystem query-info through SMBJ share information.
            assertTrue(share.getShareInformation().getTotalSpace() > 0);
        }
    }

    @Test public void multiProtocolNegotiateProbe() throws Exception {
        // SMB1 NEGOTIATE offering "SMB 2.???" must be answered with
        // an SMB2 negotiate response (wildcard dialect 0x02FF).
        try (java.net.Socket socket = new java.net.Socket("127.0.0.1", port)) {
            socket.setSoTimeout(5000);
            java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
            body.write(new byte[]{(byte) 0xFF, 'S', 'M', 'B', 0x72});
            body.write(new byte[27]); // rest of SMB1 header
            byte[] dialects = "\u0002SMB 2.???\u0000\u0002NT LM 0.12\u0000"
                    .getBytes(StandardCharsets.US_ASCII);
            // fix the 0x02 markers (written as \u0002 above)
            for (int i = 0; i < dialects.length; i++)
                if (dialects[i] == '\\') dialects[i] = 2;
            body.write(0); body.write(dialects.length);
            body.write(dialects);
            byte[] packet = body.toByteArray();
            java.io.OutputStream out = socket.getOutputStream();
            out.write(new byte[]{0, 0, (byte) (packet.length >> 8),
                    (byte) packet.length});
            out.write(packet);
            out.flush();
            java.io.InputStream in = socket.getInputStream();
            byte[] head = new byte[4];
            assertEquals(4, in.read(head));
            int len = ((head[2] & 0xFF) << 8) | (head[3] & 0xFF);
            byte[] resp = new byte[len];
            int got = 0;
            while (got < len) {
                int n = in.read(resp, got, len - got);
                if (n < 0) break;
                got += n;
            }
            assertEquals(len, got);
            assertEquals(0xFE, resp[0] & 0xFF);
            assertEquals('S', resp[1]);
            assertEquals(0, Smb2.u16(resp, 12)); // NEGOTIATE command
            assertEquals(Smb2.DIALECT_WILDCARD, Smb2.u16(resp, 64 + 4));
        }
    }

    // ------------------------------------------ srvsvc enumeration
    // Simulated libVLC/libsmb2 flow: IPC$ tree, srvsvc pipe,
    // DCE/RPC bind, NetShareEnum level 1 via FSCTL_PIPE_TRANSCEIVE.
    @Test public void srvsvcEnumerationViaPipeTransceive() throws Exception {
        SmbConfig config = SmbConfig.builder()
                .withDialects(SMB2Dialect.SMB_2_1)
                .withSigningEnabled(true)
                .build();
        SMBClient client = new SMBClient(config);
        try (Connection connection = client.connect("127.0.0.1", port)) {
            Session session = connection.authenticate(new AuthenticationContext(
                    "neel", "secret123".toCharArray(), ""));
            PipeShare ipc = (PipeShare) session.connectShare("IPC$");
            try (NamedPipe pipe = ipc.open("srvsvc",
                    SMB2ImpersonationLevel.Impersonation,
                    EnumSet.of(AccessMask.GENERIC_READ,
                            AccessMask.GENERIC_WRITE),
                    EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                    EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ,
                            SMB2ShareAccess.FILE_SHARE_WRITE),
                    SMB2CreateDisposition.FILE_OPEN,
                    EnumSet.noneOf(SMB2CreateOptions.class))) {
                byte[] ack = pipe.transact(bindPdu(1, false));
                assertEquals(12, ack[2] & 0xFF); // bind_ack
                assertEquals("0,2,2", bindResults(ack));
                byte[] resp = pipe.transact(enumPdu(2, 1, -1, 0));
                String[] parsed = parseEnum(resp, 1);
                assertEquals("Share:0:NexPlayer SMB|IPC$:3:Remote IPC",
                        parsed[0]);
                assertEquals("2", parsed[1]); // TotalEntries
                assertEquals("0", parsed[3]); // ERROR_SUCCESS
            }
            assertTrue(SmbState.lastEvent,
                    SmbState.lastEvent.contains("Share enumeration"));
            assertTrue(SmbState.lastEvent, SmbState.lastEvent.contains("Share"));
            // Share name is case-insensitive on tree connect.
            try (DiskShare share = (DiskShare) session.connectShare("share")) {
                assertFalse(share.list("").isEmpty());
            }
            // Wrong share name is refused and named in lastEvent.
            try {
                session.connectShare("Nope");
                fail("unknown share must be refused");
            } catch (Exception expected) {
            }
            assertTrue(SmbState.lastEvent, SmbState.lastEvent.contains("Nope"));
            assertTrue(SmbState.lastEvent,
                    SmbState.lastEvent.contains("configured share is 'Share'"));
        }
    }

    @Test public void srvsvcEnumerationViaPipeWriteRead() throws Exception {
        SmbConfig config = SmbConfig.builder()
                .withDialects(SMB2Dialect.SMB_2_1)
                .withSigningEnabled(true)
                .build();
        SMBClient client = new SMBClient(config);
        try (Connection connection = client.connect("127.0.0.1", port)) {
            Session session = connection.authenticate(new AuthenticationContext(
                    "neel", "secret123".toCharArray(), ""));
            PipeShare ipc = (PipeShare) session.connectShare("IPC$");
            try (NamedPipe pipe = ipc.open("srvsvc",
                    SMB2ImpersonationLevel.Impersonation,
                    EnumSet.of(AccessMask.GENERIC_READ,
                            AccessMask.GENERIC_WRITE),
                    EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                    EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ,
                            SMB2ShareAccess.FILE_SHARE_WRITE),
                    SMB2CreateDisposition.FILE_OPEN,
                    EnumSet.noneOf(SMB2CreateOptions.class))) {
                byte[] bind = bindPdu(1, false);
                pipe.write(bind);
                byte[] buf = new byte[4096];
                int n = pipe.read(buf);
                assertEquals(12, buf[2] & 0xFF);
                assertTrue(n > 16);
                byte[] req = enumPdu(2, 1, -1, 0);
                pipe.write(req);
                n = pipe.read(buf);
                byte[] resp = java.util.Arrays.copyOf(buf, n);
                assertEquals("Share:0:NexPlayer SMB|IPC$:3:Remote IPC",
                        parseEnum(resp, 1)[0]);
            }
        }
    }

    @Test public void srvsvcLevel0AlterContextAndFaults() {
        neel.nex.player.modules.smbserver.SmbConfig cfg =
                new neel.nex.player.modules.smbserver.SmbConfig(root, "Share",
                "neel", Ntlm.ntHash("x"), true, "127.0.0.1", 8, 1445,
                "NEXPLAYER", new byte[16], 8, 0);
        SmbState state = new SmbState(cfg);
        SmbState.Handle h = state.newHandle(1, 1);
        h.pipe = true;
        h.relPath = "srvsvc";
        RpcSrvsvc.exchange(state, h, bindPdu(1, false), "127.0.0.1");
        assertEquals(12, RpcSrvsvc.take(h, 4096)[2] & 0xFF);
        RpcSrvsvc.exchange(state, h, bindPdu(2, true), "127.0.0.1");
        assertEquals(15, RpcSrvsvc.take(h, 4096)[2] & 0xFF); // alter resp
        RpcSrvsvc.exchange(state, h, enumPdu(3, 0, -1, 0), "127.0.0.1");
        assertEquals("Share|IPC$",
                parseEnum(RpcSrvsvc.take(h, 4096), 0)[0]);
        // Invalid level: ERROR_INVALID_LEVEL, no shares.
        RpcSrvsvc.exchange(state, h, enumPdu(4, 2, -1, 0), "127.0.0.1");
        String[] bad = parseEnum(RpcSrvsvc.take(h, 4096), 2);
        assertEquals("", bad[0]);
        assertEquals("124", bad[3]);
        // Finite PreferedMaximumLength pages with a resume handle.
        RpcSrvsvc.exchange(state, h, enumPdu(5, 1, 112, 0), "127.0.0.1");
        String[] page1 = parseEnum(RpcSrvsvc.take(h, 4096), 1);
        assertEquals("Share:0:NexPlayer SMB", page1[0]);
        assertEquals("1", page1[2]);   // resume = next index
        assertEquals("234", page1[3]); // ERROR_MORE_DATA
        RpcSrvsvc.exchange(state, h, enumPdu(6, 1, -1, 1), "127.0.0.1");
        String[] page2 = parseEnum(RpcSrvsvc.take(h, 4096), 1);
        assertEquals("IPC$:3:Remote IPC", page2[0]);
        assertEquals("0", page2[3]);
        // Unknown opnum faults instead of guessing.
        Smb2.W w = rpcHeader(0, 7);
        w.u32(0).u16(0).u16(99);
        RpcSrvsvc.exchange(state, h, finishPdu(w), "127.0.0.1");
        assertEquals(3, RpcSrvsvc.take(h, 4096)[2] & 0xFF); // fault
    }

    private static final byte[] SRVSVC_UUID = {
            (byte) 0xC8, 0x4F, 0x32, 0x4B, 0x70, 0x16, (byte) 0xD3, 0x01,
            0x12, 0x78, 0x5A, 0x47, (byte) 0xBF, 0x6E, (byte) 0xE1, (byte) 0x88};
    private static final byte[] NDR32_UUID = {
            0x04, 0x5D, (byte) 0x88, (byte) 0x8A, (byte) 0xEB, 0x1C,
            (byte) 0xC9, 0x11, (byte) 0x9F, (byte) 0xE8, 0x08, 0x00,
            0x2B, 0x10, 0x48, 0x60};
    private static final byte[] NDR64_UUID = {
            0x33, 0x05, 0x71, 0x71, (byte) 0xBA, (byte) 0xBE, 0x37, 0x49,
            (byte) 0x83, 0x19, (byte) 0xB5, (byte) 0xDB,
            (byte) 0xEF, (byte) 0x9C, (byte) 0xCC, 0x36};

    private static Smb2.W rpcHeader(int type, int callId) {
        Smb2.W w = new Smb2.W(128);
        w.u8(5).u8(0).u8(type).u8(0x03);
        w.u8(0x10).u8(0).u8(0).u8(0);
        w.u16(0).u16(0).u32(callId);
        return w;
    }

    private static byte[] finishPdu(Smb2.W w) {
        w.put16(8, w.len);
        return w.done();
    }

    /** Bind with 3 contexts: srvsvc+NDR64/NDR32 (accept),
     *  srvsvc+NDR64 only (reject), other interface (reject). */
    private static byte[] bindPdu(int callId, boolean alter) {
        Smb2.W w = rpcHeader(alter ? 14 : 11, callId);
        w.u16(4280).u16(4280).u32(0);
        w.u8(3).u8(0).u16(0);
        w.u16(0).u8(2).u8(0).bytes(SRVSVC_UUID).u16(3).u16(0);
        w.bytes(NDR64_UUID).u16(1).u16(0);
        w.bytes(NDR32_UUID).u16(2).u16(0);
        w.u16(1).u8(1).u8(0).bytes(SRVSVC_UUID).u16(3).u16(0);
        w.bytes(NDR64_UUID).u16(1).u16(0);
        w.u16(2).u8(1).u8(0).zeros(16).u16(1).u16(0);
        w.bytes(NDR32_UUID).u16(2).u16(0);
        return finishPdu(w);
    }

    private static String bindResults(byte[] ack) {
        int pos = 24;
        int secLen = Smb2.u16(ack, pos);
        pos += 2 + secLen;
        while (((pos - 24) & 3) != 0) pos++;
        int n = ack[pos] & 0xFF;
        pos += 4;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(',');
            sb.append(Smb2.u16(ack, pos));
            pos += 24;
        }
        return sb.toString();
    }

    private static byte[] enumPdu(int callId, int level, int prefered,
                                  int resume) {
        Smb2.W stub = new Smb2.W(128);
        stub.u32(0x00020000); // ServerName referent
        writeNdrString(stub, "\\\\127.0.0.1");
        stub.u32(level);
        stub.u32(0x00020004); // ShareInfo referent
        stub.u32(0);          // EntriesRead
        stub.u32(0);          // Buffer = NULL
        stub.u32(prefered);
        stub.u32(0x00020008).u32(resume); // ResumeHandle
        Smb2.W w = rpcHeader(0, callId);
        w.u32(stub.len).u16(0).u16(15); // alloc_hint, context, opnum 15
        w.bytes(stub.done());
        return finishPdu(w);
    }

    private static void writeNdrString(Smb2.W w, String s) {
        w.u32(s.length() + 1).u32(0).u32(s.length() + 1);
        w.utf16(s).u16(0);
        while ((w.len & 3) != 0) w.u8(0);
    }

    /** Parse a NetShareEnum response PDU.
     *  Returns {shares, totalEntries, resume, status}. */
    private static String[] parseEnum(byte[] pdu, int level) {
        assertEquals(2, pdu[2] & 0xFF); // response PDU
        int[] pos = {24};
        assertEquals(level, next32(pdu, pos));
        StringBuilder shares = new StringBuilder();
        if (next32(pdu, pos) != 0) { // ShareInfo referent
            int entries = next32(pdu, pos);
            assertTrue(next32(pdu, pos) != 0); // Buffer referent
            assertEquals(entries, next32(pdu, pos)); // max_count
            int[] types = new int[entries];
            for (int i = 0; i < entries; i++) {
                assertTrue(next32(pdu, pos) != 0); // name referent
                if (level == 1) {
                    types[i] = next32(pdu, pos);
                    assertTrue(next32(pdu, pos) != 0); // remark referent
                }
            }
            for (int i = 0; i < entries; i++) {
                if (i > 0) shares.append('|');
                shares.append(readNdrString(pdu, pos));
                if (level == 1)
                    shares.append(':').append(types[i]).append(':')
                            .append(readNdrString(pdu, pos));
            }
        }
        int total = next32(pdu, pos);
        int resume = 0;
        if (next32(pdu, pos) != 0) resume = next32(pdu, pos);
        int status = next32(pdu, pos);
        return new String[]{shares.toString(), String.valueOf(total),
                String.valueOf(resume), String.valueOf(status)};
    }

    private static int next32(byte[] b, int[] pos) {
        int v = Smb2.u32(b, pos[0]);
        pos[0] += 4;
        return v;
    }

    private static String readNdrString(byte[] b, int[] pos) {
        next32(b, pos); // max_count
        next32(b, pos); // offset
        int actual = next32(b, pos);
        String s = Smb2.utf16(b, pos[0], (actual - 1) * 2);
        pos[0] += actual * 2;
        while ((pos[0] & 3) != 0) pos[0]++;
        return s;
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte v : b) sb.append(String.format("%02x", v));
        return sb.toString();
    }
}
