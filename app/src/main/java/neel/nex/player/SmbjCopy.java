package neel.nex.player;

import com.hierynomus.msdtyp.AccessMask;
import com.hierynomus.msfscc.FileAttributes;
import com.hierynomus.mssmb2.SMB2CreateDisposition;
import com.hierynomus.mssmb2.SMB2CreateOptions;
import com.hierynomus.mssmb2.SMB2Dialect;
import com.hierynomus.mssmb2.SMB2ShareAccess;
import com.hierynomus.smbj.SMBClient;
import com.hierynomus.smbj.SmbConfig;
import com.hierynomus.smbj.auth.AuthenticationContext;
import com.hierynomus.smbj.connection.Connection;
import com.hierynomus.smbj.session.Session;
import com.hierynomus.smbj.share.DiskShare;
import com.hierynomus.smbj.share.File;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.EnumSet;

/**
 * SMBJ copy engine — phone 3.5 (phone-final only).
 *
 * WHY: jcifs-ng cannot send more than 64 KB in one SMB request
 * (its transport ceiling is hardcoded), so an upload tops out at
 * the router's ~460 small write requests/sec — 29 MB/s, measured
 * 10 Dec 2026 (4 workers -> 18.5, 8 -> 28, 16 -> 29). CX File
 * Explorer reaches 39 MB/s up on the same router because it sends
 * bigger requests. SMBJ (hierynomus, 0.14.0) negotiates multi-
 * credit SMB2/3 and sends up to the server's max write size in
 * one request — 8 MB against the local Samba test server, 1 MB
 * being Samba's usual default — so one 512 KB chunk is one
 * request instead of eight 64 KB ones.
 *
 * SCOPE: the copy data path ONLY (FileCopier parallel + sequential
 * transfers). Discovery, share listing, delete, APK install and
 * browse/playback stay on jcifs / libVLC exactly as before — this
 * class never touches them, so a failure here can only cost
 * speed, never a feature.
 *
 * MODEL: one SmbjCopy = one TCP connection + session + tree
 * connect to one share, mirroring the per-worker JCIFS context
 * model (v2.5.7) that fixed the credit-pool sharing. Each copy
 * worker gets its own SmbjCopy per SMB side. If ANY connection
 * fails, FileCopier falls back to the jcifs engine for the whole
 * transfer — SMBJ is a speed-up, never a single point of failure.
 *
 * AUTH: NTLM with the saved login (empty domain first; some
 * servers want the workgroup, so a failed first attempt retries
 * once with "WORKGROUP"). SMBJ speaks SMB2.1/3.0/3.0.2/3.1.1
 * only — no SMB1. A genuine SMB1-only server (or "Prefer SMB 1"
 * on) simply fails the connect and falls back to jcifs, which
 * still handles SMB1.
 *
 * VERIFIED 10 Dec 2026 against a local Samba 4.19 share (VM):
 * negotiated SMB 3.1.1, maxReadSize/maxWriteSize 8 MB, 200 MB
 * written and read back with matching CRC32. (The first test runs
 * failed with "Connection reset" — a VM-local quirk: the JVM
 * defaulted to IPv6-mapped sockets and this sandbox resets IPv6;
 * -Djava.net.preferIPv4Stack=true fixed it. The router is IPv4
 * and Android does not have this quirk, so it does not affect
 * the phone. The real proof is Neel's Redmi test on the router.)
 */
public class SmbjCopy implements Closeable {
    private static final String TAG = "NexPlayer";

    /** Shared configs: the 8 MB buffer lets the negotiated max
     *  be the only cap on request size (Samba negotiates 8 MB;
     *  the Share splits a write at min(config, negotiated)).
     *  Which one a copy uses is the SMB signing mode's copy
     *  decision (SmbSigning.copySigned): Sign On copies signed
     *  (SMB 3.1.1/3.0.2/3.0/2.1, signing enabled); Sign Off and
     *  Smart Signing copy unsigned on the SMB 2.1 fast path.
     *  Workers (16) and chunk size (512 KB) are the same in
     *  every mode. In Sign On, an unsigned retry happens ONLY
     *  when negotiation itself fails, and is logged loudly, so
     *  a signed-mode copy is never silently unsigned. */
    private static final SmbConfig CONFIG_SIGNED = SmbConfig.builder()
            .withBufferSize(8 * 1024 * 1024)
            .withDialects(SMB2Dialect.SMB_3_1_1, SMB2Dialect.SMB_3_0_2,
                    SMB2Dialect.SMB_3_0, SMB2Dialect.SMB_2_1)
            .withSigningEnabled(true)
            .build();

    /** Unsigned SMB 2.1 fast path (Sign Off / Smart copy, and
     *  the logged negotiation-failure fallback in Sign On). */
    private static final SmbConfig CONFIG_UNSIGNED = SmbConfig.builder()
            .withBufferSize(8 * 1024 * 1024)
            .withDialects(SMB2Dialect.SMB_2_1)
            .withSigningEnabled(false)
            .build();

    private final SMBClient client;
    private final Connection connection;
    private final Session session;
    private final DiskShare share;
    /** True when this connection negotiated with signing on. */
    private final boolean signed;
    /** True only for the Sign On negotiation-failure retry. */
    private final boolean fallback;
    /** The signing mode this copy was started under. */
    private final String mode;

    private SmbjCopy(SMBClient client, Connection connection,
                     Session session, DiskShare share, boolean signed,
                     boolean fallback, String mode) {
        this.client = client;
        this.connection = connection;
        this.session = session;
        this.share = share;
        this.signed = signed;
        this.fallback = fallback;
        this.mode = mode;
    }

    /** "signed", "unsigned" or "UNSIGNED-fallback" — for copy
     *  log lines, so a speed measurement always says which
     *  path actually produced it. */
    public String signingLabel() {
        if (signed) return "signed";
        return fallback ? "UNSIGNED-fallback" : "unsigned";
    }

    /** The signing mode in effect for this connection. */
    public String modeLabel() { return mode; }

    /** Negotiation (client.connect) itself failed — the ONLY
     *  failure Sign On may retry unsigned. An auth or share
     *  failure after a successful negotiate is a real failure
     *  and must surface, never downgrade silently. */
    private static final class NegotiationFailed extends IOException {
        NegotiationFailed(Throwable cause) { super(String.valueOf(cause), cause); }
    }

    /** Connects to one share under a signing mode (SmbSigning).
     *  Sign On: signed config, unsigned SMB 2.1 retry ONLY on
     *  negotiation failure (logged). Sign Off / Smart: unsigned
     *  SMB 2.1 fast path directly. Throws IOException on failure
     *  — the caller then falls back to jcifs. Never returns a
     *  half-open connection. Every outcome logs mode + dialect
     *  + signing actually used. */
    public static SmbjCopy connect(String host, String shareName,
                                   String user, String pass,
                                   String signingMode) throws IOException {
        String mode = SmbSigning.normalize(signingMode);
        if (!SmbSigning.copySigned(mode)) {
            SmbjCopy c = connectWith(CONFIG_UNSIGNED, false, false, mode,
                    host, shareName, user, pass);
            NexLog.note("smbj connect mode=" + mode + " dialect=" + c.dialect()
                    + " signing=" + c.signingLabel()
                    + " host=" + host + " share=" + shareName);
            return c;
        }
        try {
            SmbjCopy c = connectWith(CONFIG_SIGNED, true, false, mode,
                    host, shareName, user, pass);
            NexLog.note("smbj connect mode=" + mode + " dialect=" + c.dialect()
                    + " signing=" + c.signingLabel()
                    + " host=" + host + " share=" + shareName);
            return c;
        } catch (NegotiationFailed negotiationFail) {
            NexLog.survived("smbj SIGNED negotiation failed (mode=" + mode
                    + "), retrying UNSIGNED SMB2.1 fallback host=" + host
                    + " share=" + shareName, negotiationFail);
            SmbjCopy c = connectWith(CONFIG_UNSIGNED, false, true, mode,
                    host, shareName, user, pass);
            NexLog.note("smbj connect mode=" + mode + " dialect=" + c.dialect()
                    + " signing=" + c.signingLabel()
                    + " host=" + host + " share=" + shareName);
            return c;
        }
    }

    private static SmbjCopy connectWith(SmbConfig config, boolean signed,
                                        boolean fallback, String mode,
                                        String host, String shareName,
                                        String user, String pass)
            throws IOException {
        SMBClient client = new SMBClient(config);
        Connection connection = null;
        boolean negotiating = true;
        try {
            connection = client.connect(host);
            negotiating = false;
            Session session;
            try {
                session = connection.authenticate(
                        new AuthenticationContext(user, pass.toCharArray(), ""));
            } catch (Exception first) {
                // Some servers want the workgroup as the domain.
                session = connection.authenticate(
                        new AuthenticationContext(user, pass.toCharArray(), "WORKGROUP"));
            }
            DiskShare share = (DiskShare) session.connectShare(shareName);
            return new SmbjCopy(client, connection, session, share,
                    signed, fallback, mode);
        } catch (Exception e) {
            try { if (connection != null) connection.close(); } catch (Exception ignored) {}
            try { client.close(); } catch (Exception ignored) {}
            if (negotiating) throw new NegotiationFailed(e);
            throw new IOException("smbj connect " + host + "/" + shareName
                    + " failed: " + e, e);
        }
    }

    /** Splits a credential-free, decoded smb:// URI into
     *  [host, share, share-relative path]. The path is the plain
     *  decoded form SMBJ wants (no %XX) — callers pass the URI
     *  through SmbClient.decodeSmbPath + stripCredentials first. */
    public static String[] split(String smbUri) {
        String rest = smbUri.startsWith("smb://")
                ? smbUri.substring("smb://".length()) : smbUri;
        int slash = rest.indexOf('/');
        String host = slash < 0 ? rest : rest.substring(0, slash);
        String rem = slash < 0 ? "" : rest.substring(slash + 1);
        int slash2 = rem.indexOf('/');
        String share = slash2 < 0 ? rem : rem.substring(0, slash2);
        String path = slash2 < 0 ? "" : rem.substring(slash2 + 1);
        return new String[]{host, share, path};
    }

    /** Negotiated dialect, e.g. SMB_3_1_1 — for the log line. */
    public String dialect() {
        try { return String.valueOf(connection.getNegotiatedProtocol().getDialect()); }
        catch (Exception e) { return "?"; }
    }

    /** Negotiated max write size in bytes — for the log line. */
    public int maxWriteSize() {
        try { return connection.getNegotiatedProtocol().getMaxWriteSize(); }
        catch (Exception e) { return -1; }
    }

    /** Opens an existing file for random-access reading. The file
     *  must exist (FILE_OPEN) — the caller checks that first.
     *  v3.5.4 hotfix: share mode is READ+WRITE+DELETE. The 3.5
     *  code opened with FILE_SHARE_READ only, so while ANY copy
     *  handle to a file was open Samba refused to DELETE it
     *  (NT_STATUS_SHARING_VIOLATION, "File is in use") — the
     *  delete failed even though no app had the file open for
     *  playing. SMBJ's own DiskShare opens with all three, and
     *  jcifs/Windows Explorer do too; a file manager must let
     *  the user delete a file even while a copy handle is open. */
    public SmbjFile openRead(String sharePath) throws IOException {
        try {
            File f = share.openFile(sharePath,
                    EnumSet.of(AccessMask.GENERIC_READ),
                    EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                    EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ,
                               SMB2ShareAccess.FILE_SHARE_WRITE,
                               SMB2ShareAccess.FILE_SHARE_DELETE),
                    SMB2CreateDisposition.FILE_OPEN,
                    EnumSet.noneOf(SMB2CreateOptions.class));
            return new SmbjFile(f);
        } catch (Exception e) {
            throw new IOException("smbj open read " + sharePath + ": " + e, e);
        }
    }

    /** Opens a file for random-access writing. truncate=true
     *  creates-or-truncates (sequential engine, one handle);
     *  truncate=false opens the existing file WITHOUT truncating
     *  (parallel engine: the destination was already truncated
     *  once up front, and 16 handles must NEVER re-truncate each
     *  other — a late OPEN with OVERWRITE_IF would wipe chunks
     *  another worker already wrote). v3.5.4 hotfix: share mode
     *  is READ+WRITE+DELETE (was WRITE only) — same reason as
     *  openRead: a copy handle must never block the user from
     *  deleting the file. */
    public SmbjFile openWrite(String sharePath, boolean truncate) throws IOException {
        try {
            File f = share.openFile(sharePath,
                    EnumSet.of(AccessMask.GENERIC_WRITE),
                    EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                    EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ,
                               SMB2ShareAccess.FILE_SHARE_WRITE,
                               SMB2ShareAccess.FILE_SHARE_DELETE),
                    truncate ? SMB2CreateDisposition.FILE_OVERWRITE_IF
                             : SMB2CreateDisposition.FILE_OPEN,
                    EnumSet.noneOf(SMB2CreateOptions.class));
            return new SmbjFile(f);
        } catch (Exception e) {
            throw new IOException("smbj open write " + sharePath + ": " + e, e);
        }
    }

    /** Sequential read stream (small files / fallback path). */
    public InputStream openInputStream(String sharePath) throws IOException {
        final SmbjFile f = openRead(sharePath);
        return new InputStream() {
            private long pos = 0;
            @Override public int read(byte[] b, int off, int len) throws IOException {
                int r = f.read(b, off, len, pos);
                if (r > 0) pos += r;
                return r;
            }
            @Override public int read() throws IOException {
                byte[] one = new byte[1];
                int r = read(one, 0, 1);
                return r < 0 ? -1 : (one[0] & 0xff);
            }
            @Override public void close() throws IOException { f.close(); }
        };
    }

    /** Sequential write stream (small files / fallback path).
     *  Creates-or-truncates, like FileOutputStream. */
    public OutputStream openOutputStream(String sharePath) throws IOException {
        final SmbjFile f = openWrite(sharePath, true);
        return new OutputStream() {
            private long pos = 0;
            @Override public void write(byte[] b, int off, int len) throws IOException {
                f.write(b, off, len, pos);
                pos += len;
            }
            @Override public void write(int b) throws IOException {
                write(new byte[]{(byte) b}, 0, 1);
            }
            @Override public void close() throws IOException { f.close(); }
        };
    }

    @Override public void close() {
        try { share.close(); } catch (Exception ignored) {}
        try { session.close(); } catch (Exception ignored) {}
        try { connection.close(); } catch (Exception ignored) {}
        try { client.close(); } catch (Exception ignored) {}
    }

    /** One random-access file handle. Positions are explicit per
     *  call (SMBJ read/write take the file offset), so several
     *  handles on the same file never share a cursor. */
    public static final class SmbjFile implements Closeable {
        private final File file;
        private SmbjFile(File file) { this.file = file; }

        /** Reads up to len bytes at fileOffset; -1 at end of file
         *  (SMBJ returns -1 on STATUS_END_OF_FILE). */
        public int read(byte[] buf, int off, int len, long fileOffset) throws IOException {
            try {
                return file.read(buf, fileOffset, off, len);
            } catch (Exception e) {
                throw new IOException("smbj read failed: " + e, e);
            }
        }

        /** Writes exactly len bytes at fileOffset. SMBJ's writer
         *  loops internally until the whole buffer is sent, but
         *  a short write is guarded here anyway — a partial
         *  chunk must never silently pass as complete. */
        public void write(byte[] buf, int off, int len, long fileOffset) throws IOException {
            try {
                long done = 0;
                while (done < len) {
                    long w = file.write(buf, fileOffset + done,
                            off + (int) done, (int) (len - done));
                    if (w <= 0) throw new IOException("smbj write returned " + w);
                    done += w;
                }
            } catch (IOException e) {
                throw e;
            } catch (Exception e) {
                throw new IOException("smbj write failed: " + e, e);
            }
        }

        @Override public void close() throws IOException {
            try { file.close(); } catch (Exception e) { throw new IOException(e); }
        }
    }
}
