package neel.nex.player.modules.smbserver;

import java.io.EOFException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** One client connection: NetBIOS-session framing, multi-protocol
 *  negotiate (SMB1 dialect probe answered with SMB2), dialect
 *  2.1/2.0.2 negotiate, SPNEGO/NTLMSSP session setup, compound
 *  requests (related + unrelated), credit granting, and
 *  HMAC-SHA256 signing (verify inbound, sign outbound) once a
 *  non-guest session exists. All commands run synchronously —
 *  no async responses, no oplocks/leases granted. */
final class SmbConnection implements Runnable {
    private final SmbState state;
    private final Socket socket;
    private final String remoteIp;
    private int dialect;
    private int creditBalance = 1;
    private volatile boolean open = true;

    SmbConnection(SmbState state, Socket socket) {
        this.state = state;
        this.socket = socket;
        this.remoteIp = socket.getInetAddress() == null ? ""
                : socket.getInetAddress().getHostAddress();
    }

    void close() {
        open = false;
        try { socket.close(); } catch (Exception ignored) {}
    }

    @Override public void run() {
        try {
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(5 * 60 * 1000);
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            while (open) {
                byte[] packet = readPacket(in);
                if (packet == null) break;
                byte[] response = process(packet);
                if (response != null) {
                    writePacket(out, response);
                }
            }
        } catch (Exception ignored) {
            // Client went away / idle timeout / malformed stream:
            // drop the connection, sessions die with it below.
        } finally {
            close();
        }
    }

    private byte[] readPacket(InputStream in) throws Exception {
        byte[] head = new byte[4];
        int got = 0;
        while (got < 4) {
            int n = in.read(head, got, 4 - got);
            if (n < 0) return null;
            got += n;
        }
        int type = head[0] & 0xFF;
        int len = ((head[1] & 0xFF) << 16) | ((head[2] & 0xFF) << 8)
                | (head[3] & 0xFF);
        if (type != 0 || len <= 0 || len > 4 * 1024 * 1024)
            throw new EOFException("bad NBSS frame");
        byte[] packet = new byte[len];
        got = 0;
        while (got < len) {
            int n = in.read(packet, got, len - got);
            if (n < 0) return null;
            got += n;
        }
        return packet;
    }

    private void writePacket(OutputStream out, byte[] packet) throws Exception {
        byte[] head = {0, (byte) (packet.length >> 16),
                (byte) (packet.length >> 8), (byte) packet.length};
        out.write(head);
        out.write(packet);
        out.flush();
    }

    // ------------------------------------------------ dispatch
    /** Process one transport packet (possibly compound). Returns
     *  the response packet or null when no response is owed
     *  (cancel / oplock-break ack only). */
    byte[] process(byte[] packet) {
        if (packet.length >= 4 && (packet[0] & 0xFF) == 0xFF
                && packet[1] == 'S' && packet[2] == 'M' && packet[3] == 'B') {
            return multiProtocolNegotiate(packet);
        }
        List<byte[]> segments = splitCompound(packet);
        if (segments.isEmpty()) return null;
        Smb2.W out = new Smb2.W();
        long relatedFileId = -1;
        boolean previousFailed = false;
        int responses = 0;
        for (byte[] segment : segments) {
            int command = Smb2.u16(segment, 12);
            if (command == Smb2.CMD_CANCEL || command == Smb2.CMD_OPLOCK_BREAK) {
                continue; // no response owed
            }
            boolean related = (Smb2.u32(segment, 16) & Smb2.FLAG_RELATED) != 0;
            SegmentResult r;
            if (related && previousFailed) {
                r = errorSegment(segment, Smb2.ST_INVALID_PARAMETER, null);
            } else {
                r = processSegment(segment, related, relatedFileId);
            }
            if (r.createdFileId > 0) relatedFileId = r.createdFileId;
            previousFailed = r.status != Smb2.ST_SUCCESS
                    && r.status != Smb2.ST_MORE_PROCESSING;
            if (responses > 0) {
                // Patch previous NextCommand to this segment start.
                patchNext(out, r.bytes.length);
            }
            int start = out.len;
            out.bytes(r.bytes);
            out.align8();
            lastSegmentStart = start;
            lastSegmentLen = r.bytes.length;
            responses++;
        }
        if (responses == 0) return null;
        // Trim trailing alignment padding after the last segment.
        return Arrays.copyOf(out.buf, lastSegmentStart + lastSegmentLen);
    }

    private int lastSegmentStart, lastSegmentLen;
    private void patchNext(Smb2.W out, int nextLen) {
        int nextOffset = (lastSegmentLen + 7) & ~7;
        out.put32(lastSegmentStart + 20, nextOffset);
    }

    private List<byte[]> splitCompound(byte[] packet) {
        List<byte[]> out = new ArrayList<>();
        int pos = 0;
        while (pos + Smb2.HEADER <= packet.length) {
            if (!isSmb2(packet, pos)) break;
            int next = Smb2.u32(packet, pos + 20);
            int end = next > 0 ? Math.min(packet.length, pos + next)
                    : packet.length;
            out.add(Arrays.copyOfRange(packet, pos, end));
            if (next <= 0) break;
            pos += next;
        }
        return out;
    }

    private boolean isSmb2(byte[] b, int o) {
        return o + 4 <= b.length && (b[o] & 0xFF) == 0xFE
                && b[o + 1] == 'S' && b[o + 2] == 'M' && b[o + 3] == 'B';
    }

    private static final class SegmentResult {
        byte[] bytes;
        int status;
        long createdFileId = -1;
        long sessionId;
        int treeId;
    }

    private SegmentResult processSegment(byte[] seg, boolean related,
                                         long relatedFileId) {
        int command = Smb2.u16(seg, 12);
        long messageId = Smb2.u64(seg, 24);
        long sessionId = Smb2.u64(seg, 40);
        int treeId = Smb2.u32(seg, 36);
        SmbState.Session session = sessionId != 0
                ? state.sessions.get(sessionId) : null;
        if (related && session == null && lastSession != null)
            session = lastSession;
        SmbState.Tree tree = treeId != 0 ? state.trees.get(treeId) : null;
        if (related && tree == null) tree = lastTree;
        if (tree != null && session != null && tree.sessionId != session.id)
            tree = null;

        // Signing verification: required once authenticated
        // (non-guest). Negotiate/session-setup/cancel are exempt.
        boolean signed = (Smb2.u32(seg, 16) & Smb2.FLAG_SIGNED) != 0;
        if (session != null && session.authenticated && !session.guest
                && session.signingKey != null
                && command != Smb2.CMD_SESSION_SETUP
                && command != Smb2.CMD_NEGOTIATE) {
            if (!signed || !verifySignature(seg, session.signingKey)) {
                SmbState.noteEvent("Unsigned/badly-signed request refused"
                        + " from " + remoteIp);
                return errorSegment(seg, Smb2.ST_ACCESS_DENIED, session);
            }
        }

        SmbOps.Req req = new SmbOps.Req();
        req.state = state;
        req.session = session;
        req.tree = tree;
        req.command = command;
        req.packet = seg;
        req.body = seg.length > Smb2.HEADER
                ? Arrays.copyOfRange(seg, Smb2.HEADER, seg.length)
                : new byte[0];
        req.related = related;
        req.relatedFileId = relatedFileId;
        req.remoteIp = remoteIp;

        SmbOps.Resp resp;
        long respSessionId = session != null ? session.id : sessionId;
        int respTreeId = tree != null ? tree.id : treeId;
        try {
            switch (command) {
                case Smb2.CMD_NEGOTIATE:
                    resp = negotiate(req, false);
                    break;
                case Smb2.CMD_SESSION_SETUP: {
                    SessionResult sr = sessionSetup(req);
                    resp = sr.resp;
                    respSessionId = sr.sessionId;
                    session = state.sessions.get(respSessionId);
                    break;
                }
                case Smb2.CMD_ECHO: {
                    Smb2.W w = new Smb2.W(4); w.u16(4).u16(0);
                    resp = SmbOps.ok(w.done());
                    break;
                }
                case Smb2.CMD_LOGOFF: {
                    if (session == null) {
                        resp = SmbOps.error(Smb2.ST_USER_SESSION_DELETED);
                    } else {
                        Smb2.W w = new Smb2.W(4); w.u16(4).u16(0);
                        resp = SmbOps.ok(w.done());
                    }
                    break;
                }
                default:
                    resp = dispatchAuthed(req, command);
                    if (command == Smb2.CMD_TREE_CONNECT
                            && resp.status == Smb2.ST_SUCCESS) {
                        respTreeId = (int) resp.createdFileId;
                        tree = state.trees.get(respTreeId);
                    }
                    break;
            }
        } catch (Exception e) {
            resp = SmbOps.error(Smb2.ST_INVALID_PARAMETER);
        }

        if (command == Smb2.CMD_LOGOFF && resp.status == Smb2.ST_SUCCESS
                && session != null) {
            // Sign the logoff response before dropping the session.
            SegmentResult r = buildSegment(seg, resp, respSessionId, respTreeId,
                    session);
            state.dropSession(session.id);
            if (lastSession == session) lastSession = null;
            lastTree = null;
            return r;
        }
        if (session != null) lastSession = session;
        if (tree != null) lastTree = tree;
        if (command == Smb2.CMD_TREE_DISCONNECT) lastTree = null;
        return buildSegment(seg, resp, respSessionId, respTreeId, session);
    }

    private SmbState.Session lastSession;
    private SmbState.Tree lastTree;

    private SmbOps.Resp dispatchAuthed(SmbOps.Req req, int command) {
        if (req.session == null || !req.session.authenticated)
            return SmbOps.error(Smb2.ST_USER_SESSION_DELETED);
        boolean needsTree = command != Smb2.CMD_TREE_CONNECT;
        if (needsTree && req.tree == null)
            return SmbOps.error(Smb2.ST_NETWORK_NAME_DELETED);
        switch (command) {
            case Smb2.CMD_TREE_CONNECT: return SmbFileOps.treeConnect(req);
            case Smb2.CMD_TREE_DISCONNECT: return SmbFileOps.treeDisconnect(req);
            case Smb2.CMD_CREATE: return SmbFileOps.create(req);
            case Smb2.CMD_CLOSE: return SmbFileOps.close(req);
            case Smb2.CMD_FLUSH: return SmbFileOps.flush(req);
            case Smb2.CMD_READ: return SmbFileOps.read(req);
            case Smb2.CMD_WRITE: return SmbFileOps.write(req);
            case Smb2.CMD_LOCK: return SmbFileOps.lock(req);
            case Smb2.CMD_IOCTL: return SmbInfoOps.ioctl(req);
            case Smb2.CMD_QUERY_DIRECTORY: return SmbInfoOps.queryDirectory(req);
            case Smb2.CMD_QUERY_INFO: return SmbInfoOps.queryInfo(req);
            case Smb2.CMD_SET_INFO: return SmbInfoOps.setInfo(req);
            case Smb2.CMD_CHANGE_NOTIFY:
                return SmbOps.error(Smb2.ST_NOT_SUPPORTED);
            default:
                return SmbOps.error(Smb2.ST_NOT_IMPLEMENTED);
        }
    }

    // ------------------------------------------------ negotiate
    /** SMB1 NEGOTIATE probe: if the client offers SMB2 dialects,
     *  answer with an SMB2 negotiate response (wildcard dialect
     *  for "SMB 2.???", else 2.0.2) so it re-negotiates in SMB2.
     *  Pure SMB1 clients get a clean refusal (no SMB1 server). */
    private byte[] multiProtocolNegotiate(byte[] packet) {
        String dialects = new String(packet, java.nio.charset.StandardCharsets.US_ASCII);
        boolean wildcard = dialects.contains("SMB 2.???");
        boolean smb202 = dialects.contains("SMB 2.002");
        if (!wildcard && !smb202) return null; // SMB1 only: hang up cleanly
        dialect = wildcard ? Smb2.DIALECT_WILDCARD : Smb2.DIALECT_202;
        SmbOps.Req req = new SmbOps.Req();
        req.state = state;
        req.packet = packet;
        req.body = new byte[0];
        SmbOps.Resp resp = negotiateResponse(dialect);
        // Header: message id 0, no session/tree.
        byte[] seg = new byte[Smb2.HEADER + resp.body.length];
        writeHeader(seg, 0, resp.status, Smb2.CMD_NEGOTIATE, 0, 0, 1);
        System.arraycopy(resp.body, 0, seg, Smb2.HEADER, resp.body.length);
        return seg;
    }

    private SmbOps.Resp negotiate(SmbOps.Req req, boolean multi) {
        byte[] b = req.body;
        if (b.length < 36) return SmbOps.error(Smb2.ST_INVALID_PARAMETER);
        int dialectCount = Smb2.u16(b, 2);
        boolean offer210 = false, offer202 = false;
        for (int i = 0; i < dialectCount && 36 + i * 2 + 2 <= b.length; i++) {
            int d = Smb2.u16(b, 36 + i * 2);
            if (d == Smb2.DIALECT_210) offer210 = true;
            if (d == Smb2.DIALECT_202) offer202 = true;
        }
        if (offer210) dialect = Smb2.DIALECT_210;
        else if (offer202) dialect = Smb2.DIALECT_202;
        else {
            SmbState.noteEvent("Negotiate refused (no SMB 2.0.2/2.1)"
                    + " from " + remoteIp);
            return SmbOps.error(Smb2.ST_NOT_SUPPORTED);
        }
        SmbState.noteEvent("Client " + remoteIp + " negotiated SMB "
                + (dialect == Smb2.DIALECT_210 ? "2.1" : "2.0.2")
                + " on port " + state.config.port);
        return negotiateResponse(dialect);
    }

    private SmbOps.Resp negotiateResponse(int dialectRevision) {
        SmbConfig cfg = state.config;
        byte[] security = Spnego.negTokenInit();
        boolean largeMtu = dialectRevision == Smb2.DIALECT_210;
        int maxSize = largeMtu ? 1024 * 1024 : 65536;
        Smb2.W w = new Smb2.W(64 + security.length);
        w.u16(65);
        int securityMode = 0x0001 | (cfg.authRequired() ? 0x0002 : 0);
        w.u16(securityMode);                    // signing enabled (+required)
        w.u16(dialectRevision);
        w.u16(0);                               // reserved / context count
        w.bytes(cfg.serverGuid);
        w.u32(largeMtu ? 0x00000004 : 0);       // LARGE_MTU only; no leasing/DFS
        w.u32(maxSize);                         // MaxTransactSize
        w.u32(maxSize);                         // MaxReadSize
        w.u32(maxSize);                         // MaxWriteSize
        w.u64(Smb2.fileTime(System.currentTimeMillis()));
        w.u64(Smb2.fileTime(state.startMillis));
        w.u16(Smb2.HEADER + 64);
        w.u16(security.length);
        w.u32(0); // NegotiateContextOffset (3.1.1 only; fixed part is 64)
        w.bytes(security);
        return SmbOps.ok(w.done());
    }

    // ------------------------------------------------ session setup
    private static final class SessionResult {
        SmbOps.Resp resp;
        long sessionId;
    }

    private SessionResult sessionSetup(SmbOps.Req req) {
        SessionResult out = new SessionResult();
        byte[] b = req.body;
        if (b.length < 24) {
            out.resp = SmbOps.error(Smb2.ST_INVALID_PARAMETER);
            return out;
        }
        int flags = Smb2.u8(b, 2);
        if ((flags & 0x01) != 0) { // session binding: no multichannel
            out.resp = SmbOps.error(Smb2.ST_NOT_SUPPORTED);
            return out;
        }
        int secOff = Smb2.u16(b, 12), secLen = Smb2.u16(b, 14);
        byte[] security = Smb2.slice(req.packet, secOff, secLen);
        byte[] token = Spnego.extractToken(security);
        SmbConfig cfg = state.config;

        // Guest/anonymous: empty token or empty user in type 3.
        // When auth is required this fails cleanly, every time.
        if (token == null || token.length == 0) {
            if (!cfg.authRequired()) return guestSession(out);
            return logonFailure(out, req);
        }
        int type = Ntlm.messageType(token);
        if (type == 1) {
            SmbState.Session session = state.newSession();
            session.type1 = token;
            session.challenge = Ntlm.randomBytes(8);
            session.type2 = Ntlm.buildChallenge(cfg.serverName,
                    session.challenge, Ntlm.type1Flags(token),
                    System.currentTimeMillis());
            out.sessionId = session.id;
            out.resp = sessionResponse(Smb2.ST_MORE_PROCESSING, 0,
                    Spnego.negTokenResp(1, session.type2));
            return out;
        }
        if (type == 3) {
            SmbState.Session session = req.session;
            if (session == null || session.challenge == null) {
                return logonFailure(out, req);
            }
            out.sessionId = session.id;
            Ntlm.Auth auth = Ntlm.parseAuth(token);
            boolean guestAttempt = auth.user.isEmpty()
                    || auth.user.equalsIgnoreCase("guest")
                    || auth.user.equalsIgnoreCase("anonymous");
            if (guestAttempt && auth.ntResponse.length == 0) {
                state.dropSession(session.id);
                if (!cfg.authRequired()) return guestSession(out);
                return logonFailure(out, req);
            }
            if (state.limiter.isLockedOut(remoteIp, System.currentTimeMillis())) {
                state.dropSession(session.id);
                return logonFailure(out, req);
            }
            byte[] key = cfg.authRequired()
                    ? Ntlm.verify(cfg.ntHash, cfg.username, cfg.serverName,
                            session.challenge, auth,
                            session.type1, session.type2, token)
                    : null;
            if (key == null) {
                state.limiter.recordFailure(remoteIp, System.currentTimeMillis());
                state.dropSession(session.id);
                delayAuthFailure();
                return logonFailure(out, req);
            }
            state.limiter.recordSuccess(remoteIp);
            SmbState.noteEvent("Auth OK: user '" + auth.user
                    + "' from " + remoteIp);
            session.user = auth.user;
            session.guest = false;
            session.authenticated = true;
            session.signingKey = key;
            session.challenge = null;
            out.resp = sessionResponse(Smb2.ST_SUCCESS, 0,
                    Spnego.negTokenResp(0, null));
            return out;
        }
        return logonFailure(out, req);
    }

    private SessionResult guestSession(SessionResult out) {
        SmbState.noteEvent("Auth OK: guest from " + remoteIp);
        SmbState.Session session = state.newSession();
        session.guest = true;
        session.authenticated = true;
        session.user = "guest";
        out.sessionId = session.id;
        out.resp = sessionResponse(Smb2.ST_SUCCESS, 0x0001,
                Spnego.negTokenResp(0, null));
        return out;
    }

    private SessionResult logonFailure(SessionResult out, SmbOps.Req req) {
        // Covers wrong saved password and guest/anonymous when
        // auth is required — visible in the UI via lastEvent.
        SmbState.noteEvent("Auth failed from " + remoteIp
                + " (wrong or saved credentials, or guest refused)");
        out.sessionId = req.session != null ? req.session.id : 0;
        out.resp = SmbOps.error(Smb2.ST_LOGON_FAILURE);
        return out;
    }

    private void delayAuthFailure() {
        long ms = state.config.authFailureDelayMs;
        if (ms <= 0) return;
        try { Thread.sleep(ms); } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private SmbOps.Resp sessionResponse(int status, int sessionFlags,
                                        byte[] security) {
        Smb2.W w = new Smb2.W(8 + security.length);
        w.u16(9).u16(sessionFlags);
        w.u16(Smb2.HEADER + 8).u16(security.length);
        w.bytes(security);
        return new SmbOps.Resp(status, w.done());
    }

    // ------------------------------------------------ header/signing
    private SegmentResult errorSegment(byte[] seg, int status,
                                       SmbState.Session session) {
        if (session == null) session = state.sessions.get(Smb2.u64(seg, 40));
        if (session == null) session = lastSession;
        return buildSegment(seg, SmbOps.error(status),
                Smb2.u64(seg, 40), Smb2.u32(seg, 36), session);
    }

    private SegmentResult buildSegment(byte[] requestSeg, SmbOps.Resp resp,
                                       long sessionId, int treeId,
                                       SmbState.Session session) {
        int command = Smb2.u16(requestSeg, 12);
        long messageId = Smb2.u64(requestSeg, 24);
        int charge = Smb2.u16(requestSeg, 6);
        if (charge == 0) charge = 1;
        creditBalance -= charge;
        int grant = Math.max(0, 128 - creditBalance);
        creditBalance += grant;

        byte[] seg = new byte[Smb2.HEADER + resp.body.length];
        boolean sign = session != null && session.authenticated
                && !session.guest && session.signingKey != null
                && command != Smb2.CMD_NEGOTIATE;
        // The MORE_PROCESSING session response is not signed (no
        // key yet); the final success response is.
        if (command == Smb2.CMD_SESSION_SETUP
                && resp.status == Smb2.ST_MORE_PROCESSING) sign = false;
        writeHeader(seg, messageId, resp.status, command, sessionId, treeId,
                grant);
        if ((Smb2.u32(requestSeg, 16) & Smb2.FLAG_RELATED) != 0)
            Smb2.put32(seg, 16, Smb2.u32(seg, 16) | Smb2.FLAG_RELATED);
        System.arraycopy(resp.body, 0, seg, Smb2.HEADER, resp.body.length);
        if (sign) {
            Smb2.put32(seg, 16, Smb2.u32(seg, 16) | Smb2.FLAG_SIGNED);
            byte[] mac = Ntlm.hmacSha256(session.signingKey, seg, 0, seg.length);
            System.arraycopy(mac, 0, seg, 48, 16);
        }
        SegmentResult r = new SegmentResult();
        r.bytes = seg;
        r.status = resp.status;
        r.createdFileId = resp.createdFileId;
        r.sessionId = sessionId;
        r.treeId = treeId;
        return r;
    }

    private void writeHeader(byte[] seg, long messageId, int status,
                             int command, long sessionId, int treeId,
                             int creditGrant) {
        seg[0] = (byte) 0xFE; seg[1] = 'S'; seg[2] = 'M'; seg[3] = 'B';
        Smb2.put16(seg, 4, Smb2.HEADER);
        Smb2.put16(seg, 6, 0); // CreditCharge
        Smb2.put32(seg, 8, status);
        Smb2.put16(seg, 12, command);
        Smb2.put16(seg, 14, creditGrant);
        Smb2.put32(seg, 16, Smb2.FLAG_SERVER_TO_REDIR);
        Smb2.put32(seg, 20, 0); // NextCommand
        Smb2.put64(seg, 24, messageId);
        Smb2.put32(seg, 32, 0); // Reserved
        Smb2.put32(seg, 36, treeId);
        Smb2.put64(seg, 40, sessionId);
        // Signature 48..63 zero unless signed by caller.
    }

    private boolean verifySignature(byte[] seg, byte[] key) {
        byte[] copy = seg.clone();
        byte[] given = Arrays.copyOfRange(copy, 48, 64);
        Arrays.fill(copy, 48, 64, (byte) 0);
        byte[] mac = Ntlm.hmacSha256(key, copy, 0, copy.length);
        return MessageDigest.isEqual(Arrays.copyOf(mac, 16), given);
    }
}
