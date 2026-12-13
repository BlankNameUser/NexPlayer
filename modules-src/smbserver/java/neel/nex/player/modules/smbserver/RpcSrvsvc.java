package neel.nex.player.modules.smbserver;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

/** DCE/RPC over the IPC$ \srvsvc named pipe (MS-RPCE + MS-SRVS),
 *  enough for share enumeration: bind / alter-context for the
 *  srvsvc interface (4b324fc8-1670-01d3-1278-5a47bf6ee188 v3.0,
 *  NDR32 transfer syntax only — NDR64 contexts are rejected),
 *  then NetrShareEnum (opnum 15) at level 0 and level 1.
 *  This is what libVLC/libsmb2, JCIFS, Samba and Explorer call
 *  after tree-connecting IPC$ to list shares; without it a
 *  client that discovers the server sees an empty share list.
 *
 *  Bytes arrive via FSCTL_PIPE_TRANSCEIVE or pipe WRITE and
 *  response PDUs are queued on the handle for the transceive
 *  output buffer / pipe READ (see SmbInfoOps.ioctl and
 *  SmbFileOps.read/write). No RPC-level auth: the SMB session
 *  is already authenticated and signed; an auth verifier in a
 *  bind is tolerated and auth3 is ignored. Pure Java, no
 *  Android imports — unit-tested on the JVM. */
final class RpcSrvsvc {
    private RpcSrvsvc() {}

    static final int FSCTL_PIPE_TRANSCEIVE = 0x0011C017;
    static final int FSCTL_PIPE_WAIT = 0x00110018;

    // PDU types (MS-RPCE 2.2.2.3)
    private static final int PTYPE_REQUEST = 0, PTYPE_RESPONSE = 2,
            PTYPE_FAULT = 3, PTYPE_BIND = 11, PTYPE_BIND_ACK = 12,
            PTYPE_BIND_NAK = 13, PTYPE_ALTER = 14, PTYPE_ALTER_RESP = 15,
            PTYPE_AUTH3 = 16;
    private static final int PFC_FIRST = 0x01, PFC_LAST = 0x02,
            PFC_OBJECT_UUID = 0x80;

    // UUIDs in DCE wire order (first three fields little-endian).
    private static final byte[] SRVSVC_UUID = {
            (byte) 0xC8, 0x4F, 0x32, 0x4B, 0x70, 0x16, (byte) 0xD3, 0x01,
            0x12, 0x78, 0x5A, 0x47, (byte) 0xBF, 0x6E, (byte) 0xE1, (byte) 0x88};
    private static final byte[] NDR32_UUID = {
            0x04, 0x5D, (byte) 0x88, (byte) 0x8A, (byte) 0xEB, 0x1C,
            (byte) 0xC9, 0x11, (byte) 0x9F, (byte) 0xE8, 0x08, 0x00,
            0x2B, 0x10, 0x48, 0x60};

    private static final int OP_NET_SHARE_ENUM = 15;
    private static final int ERR_SUCCESS = 0, ERR_INVALID_LEVEL = 124,
            ERR_MORE_DATA = 234;
    private static final int STYPE_DISKTREE = 0, STYPE_IPC = 3;

    // ------------------------------------------------ pipe queue
    /** Feed client bytes (one transceive input or pipe write,
     *  possibly a partial or several PDUs); response PDUs are
     *  appended to the handle queue for take(). */
    static void exchange(SmbState state, SmbState.Handle h,
                         byte[] input, String remoteIp) {
        if (input == null || input.length == 0) return;
        synchronized (h) {
            h.rpcIn = concat(h.rpcIn, input, 0, input.length);
            while (h.rpcIn != null && h.rpcIn.length >= 16) {
                int fragLen = Smb2.u16(h.rpcIn, 8);
                if (fragLen < 16 || fragLen > 1024 * 1024) {
                    SmbState.noteEvent("srvsvc: malformed RPC PDU from "
                            + remoteIp + " (frag_length " + fragLen + ")");
                    h.rpcIn = null;
                    break;
                }
                if (h.rpcIn.length < fragLen) break; // wait for rest
                byte[] pdu = Arrays.copyOf(h.rpcIn, fragLen);
                h.rpcIn = h.rpcIn.length > fragLen
                        ? Arrays.copyOfRange(h.rpcIn, fragLen, h.rpcIn.length)
                        : null;
                byte[] resp = processPdu(state, h, pdu, remoteIp);
                if (resp != null && resp.length > 0)
                    h.pipeOut = concat(h.pipeOut, resp, 0, resp.length);
            }
        }
    }

    /** Drain up to max queued response bytes (transceive output
     *  or pipe READ); the remainder stays queued. */
    static byte[] take(SmbState.Handle h, int max) {
        synchronized (h) {
            int queued = queuedLocked(h);
            int n = Math.max(0, Math.min(max, queued));
            if (n == 0) return new byte[0];
            byte[] out = Arrays.copyOfRange(h.pipeOut, h.pipeOutPos,
                    h.pipeOutPos + n);
            h.pipeOutPos += n;
            if (h.pipeOutPos >= h.pipeOut.length) {
                h.pipeOut = null;
                h.pipeOutPos = 0;
            }
            return out;
        }
    }

    static int queued(SmbState.Handle h) {
        synchronized (h) { return queuedLocked(h); }
    }

    private static int queuedLocked(SmbState.Handle h) {
        return h.pipeOut == null ? 0 : h.pipeOut.length - h.pipeOutPos;
    }

    private static byte[] concat(byte[] a, byte[] b, int off, int len) {
        if (a == null || a.length == 0) return Arrays.copyOfRange(b, off, off + len);
        byte[] out = Arrays.copyOf(a, a.length + len);
        System.arraycopy(b, off, out, a.length, len);
        return out;
    }

    // ------------------------------------------------ PDU dispatch
    private static byte[] processPdu(SmbState state, SmbState.Handle h,
                                     byte[] pdu, String remoteIp) {
        int type = Smb2.u8(pdu, 2);
        int flags = Smb2.u8(pdu, 3);
        int authLen = Smb2.u16(pdu, 10);
        int callId = Smb2.u32(pdu, 12);
        if (Smb2.u8(pdu, 0) != 5 || (Smb2.u8(pdu, 4) & 0xF0) != 0x10) {
            SmbState.noteEvent("srvsvc: unsupported RPC version/encoding from "
                    + remoteIp);
            return fault(callId, 0, 0x1C01000B); // nca_s_proto_error
        }
        // Body end excludes the auth verifier (8-byte header +
        // auth_value) and the stub padding it declares.
        int bodyEnd = pdu.length;
        if (authLen > 0 && pdu.length >= 16 + 8 + authLen) {
            int pad = Smb2.u8(pdu, pdu.length - 8 - authLen + 2);
            bodyEnd = pdu.length - 8 - authLen - pad;
            if (bodyEnd < 16) bodyEnd = 16;
        }
        switch (type) {
            case PTYPE_BIND:
                return bind(state, h, pdu, bodyEnd, callId, false, remoteIp);
            case PTYPE_ALTER:
                return bind(state, h, pdu, bodyEnd, callId, true, remoteIp);
            case PTYPE_REQUEST:
                return request(state, h, pdu, bodyEnd, flags, callId, remoteIp);
            case PTYPE_AUTH3:
                return null; // no RPC auth negotiated; nothing owed
            default:
                SmbState.noteEvent("srvsvc: unexpected RPC PDU type " + type
                        + " from " + remoteIp);
                return null;
        }
    }

    private static Smb2.W header(int type, int flags, int callId) {
        Smb2.W w = new Smb2.W(64);
        w.u8(5).u8(0).u8(type).u8(flags);
        w.u8(0x10).u8(0).u8(0).u8(0); // packed_drep: LE, ASCII, IEEE
        w.u16(0);                     // frag_length, patched in finish()
        w.u16(0);                     // auth_length
        w.u32(callId);
        return w;
    }

    private static byte[] finish(Smb2.W w) {
        w.put16(8, w.len);
        return w.done();
    }

    private static byte[] fault(int callId, int contextId, int status) {
        Smb2.W w = header(PTYPE_FAULT, PFC_FIRST | PFC_LAST, callId);
        w.u32(0).u16(contextId).u8(0).u8(0).u32(status).u32(0);
        return finish(w);
    }

    // ------------------------------------------------ bind
    private static byte[] bind(SmbState state, SmbState.Handle h, byte[] pdu,
                               int bodyEnd, int callId, boolean alter,
                               String remoteIp) {
        if (bodyEnd < 28) return bindNak(callId);
        int clientMaxRecv = Smb2.u16(pdu, 18);
        int assoc = Smb2.u32(pdu, 20);
        int nCtx = Smb2.u8(pdu, 24);
        boolean srvsvcPipe = h.relPath == null || h.relPath.isEmpty()
                || h.relPath.equalsIgnoreCase("srvsvc");
        List<int[]> results = new ArrayList<>(); // {result, reason}
        int pos = 28;
        for (int i = 0; i < nCtx; i++) {
            if (pos + 24 > bodyEnd) break;
            int contId = Smb2.u16(pdu, pos);
            int nTrans = Smb2.u8(pdu, pos + 2);
            boolean abstractOk = srvsvcPipe
                    && uuidEquals(pdu, pos + 4, SRVSVC_UUID)
                    && Smb2.u16(pdu, pos + 20) == 3; // major version 3
            boolean ndrOk = false;
            for (int t = 0; t < nTrans; t++) {
                int tp = pos + 24 + t * 20;
                if (tp + 20 > bodyEnd) break;
                if (uuidEquals(pdu, tp, NDR32_UUID)
                        && Smb2.u16(pdu, tp + 16) == 2) ndrOk = true;
            }
            if (abstractOk && ndrOk) {
                if (h.rpcContexts == null) h.rpcContexts = new HashSet<>();
                h.rpcContexts.add(contId);
                results.add(new int[]{0, 0}); // acceptance
            } else if (!abstractOk) {
                results.add(new int[]{2, 1}); // provider rejection:
            } else {                          // abstract syntax not supported
                results.add(new int[]{2, 2}); // transfer syntaxes not supported
            }
            pos += 24 + nTrans * 20;
        }
        if (results.isEmpty()) return bindNak(callId);
        if (clientMaxRecv >= 512) h.rpcMaxFrag = Math.min(clientMaxRecv, 16384);
        if (assoc == 0) assoc = 0x1000 + (int) h.id;
        boolean anyAccepted = false;
        for (int[] r : results) if (r[0] == 0) anyAccepted = true;
        SmbState.noteEvent((alter ? "srvsvc alter-context" : "srvsvc bind")
                + " from " + remoteIp + (anyAccepted
                        ? ": accepted" : ": REJECTED (not srvsvc/NDR32)"));

        Smb2.W w = header(alter ? PTYPE_ALTER_RESP : PTYPE_BIND_ACK,
                PFC_FIRST | PFC_LAST, callId);
        w.u16(Math.min(8192, h.rpcMaxFrag)); // max_xmit_frag
        w.u16(8192);                         // max_recv_frag
        w.u32(assoc);
        byte[] secAddr = "\\PIPE\\srvsvc\0".getBytes(StandardCharsets.US_ASCII);
        w.u16(secAddr.length).bytes(secAddr);
        while (((w.len - 24) & 3) != 0) w.u8(0); // pad sec_addr to 4
        w.u8(results.size()).u8(0).u16(0);
        for (int[] r : results) {
            w.u16(r[0]).u16(r[1]);
            if (r[0] == 0) w.bytes(NDR32_UUID).u16(2).u16(0);
            else w.zeros(20);
        }
        return finish(w);
    }

    private static byte[] bindNak(int callId) {
        Smb2.W w = header(PTYPE_BIND_NAK, PFC_FIRST | PFC_LAST, callId);
        w.u16(0);          // reject reason: not specified
        w.u8(1).u8(5).u8(0); // one supported version: RPC 5.0
        return finish(w);
    }

    private static boolean uuidEquals(byte[] b, int off, byte[] uuid) {
        if (off + 16 > b.length) return false;
        for (int i = 0; i < 16; i++) if (b[off + i] != uuid[i]) return false;
        return true;
    }

    // ------------------------------------------------ request
    private static byte[] request(SmbState state, SmbState.Handle h,
                                  byte[] pdu, int bodyEnd, int flags,
                                  int callId, String remoteIp) {
        if (bodyEnd < 24) return fault(callId, 0, 0x1C01000B);
        int contId = Smb2.u16(pdu, 20);
        int opnum = Smb2.u16(pdu, 22);
        int stubOff = 24 + ((flags & PFC_OBJECT_UUID) != 0 ? 16 : 0);
        if (stubOff > bodyEnd) return fault(callId, contId, 0x1C01000B);
        byte[] stub = Arrays.copyOfRange(pdu, stubOff, bodyEnd);
        if ((flags & PFC_FIRST) == 0 || h.rpcStubActive) {
            // Continuation fragment of a fragmented request.
            if (!h.rpcStubActive) return fault(callId, contId, 0x1C01000B);
            h.rpcStub = concat(h.rpcStub, stub, 0, stub.length);
            stub = h.rpcStub;
            contId = h.rpcStubContextId;
            opnum = h.rpcStubOpnum;
            callId = h.rpcStubCallId;
        }
        if ((flags & PFC_LAST) == 0) {
            h.rpcStub = stub;
            h.rpcStubActive = true;
            h.rpcStubCallId = callId;
            h.rpcStubContextId = contId;
            h.rpcStubOpnum = opnum;
            return null; // response owed only on the last fragment
        }
        h.rpcStub = null;
        h.rpcStubActive = false;
        if (h.rpcContexts == null || !h.rpcContexts.contains(contId)) {
            SmbState.noteEvent("srvsvc request on unbound context " + contId
                    + " from " + remoteIp);
            return fault(callId, contId, 0x1C000003); // nca_s_unk_if
        }
        if (opnum != OP_NET_SHARE_ENUM) {
            SmbState.noteEvent("srvsvc opnum " + opnum
                    + " not implemented (from " + remoteIp + ")");
            return fault(callId, contId, 0x1C010002); // nca_s_op_rng_error
        }
        byte[] respStub = netShareEnum(state, stub, remoteIp);
        return responsePdu(callId, contId, respStub, h.rpcMaxFrag);
    }

    /** Response PDU(s), fragmented to the client's max_recv_frag. */
    private static byte[] responsePdu(int callId, int contId, byte[] stub,
                                      int maxFrag) {
        int capacity = Math.max(64, maxFrag - 24);
        Smb2.W all = new Smb2.W(stub.length + 32);
        int off = 0;
        do {
            int n = Math.min(capacity, stub.length - off);
            int flags = (off == 0 ? PFC_FIRST : 0)
                    | (off + n >= stub.length ? PFC_LAST : 0);
            Smb2.W w = header(PTYPE_RESPONSE, flags, callId);
            w.u32(stub.length - off); // alloc_hint: stub bytes remaining
            w.u16(contId).u8(0).u8(0);
            w.bytes(stub, off, n);
            all.bytes(finish(w));
            off += n;
        } while (off < stub.length);
        return all.done();
    }

    // ------------------------------------------------ NetShareEnum
    /** MS-SRVS NetrShareEnum stub in, stub out. Shares returned:
     *  the configured share (STYPE_DISKTREE) then IPC$ (STYPE_IPC). */
    private static byte[] netShareEnum(SmbState state, byte[] stub,
                                       String remoteIp) {
        int level = 1, prefered = -1, resumeRef = 0, resumeVal = 0;
        try {
            Cursor c = new Cursor(stub);
            if (c.u32() != 0) c.skipString();       // ServerName [in]
            level = c.u32();
            if (c.u32() != 0) {                     // ShareInfo container
                int entries = c.u32();
                if (c.u32() != 0) skipContainer(c, level, entries);
            }
            prefered = c.u32();                     // PreferedMaximumLength
            resumeRef = c.remaining() >= 4 ? c.u32() : 0;
            if (resumeRef != 0 && c.remaining() >= 4) resumeVal = c.u32();
        } catch (Exception e) {
            SmbState.noteEvent("Share enumeration: malformed request from "
                    + remoteIp);
            return enumStub(state, level, 0, 0, resumeRef != 0,
                    ERR_INVALID_LEVEL);
        }
        if (level != 0 && level != 1) {
            SmbState.noteEvent("Share enumeration level " + level
                    + " from " + remoteIp + ": invalid level");
            return enumStub(state, level, 0, 0, resumeRef != 0,
                    ERR_INVALID_LEVEL);
        }
        int total = 2;
        int start = resumeRef != 0 ? Math.max(0, Math.min(resumeVal, total)) : 0;
        int count = total - start;
        int status = ERR_SUCCESS;
        // Honour a finite PreferedMaximumLength: shrink the page
        // (resume handle = next index) instead of overrunning it.
        if (prefered > 0 && prefered != -1) {
            while (count > 0 && enumStub(state, level, start, count,
                    resumeRef != 0, ERR_MORE_DATA).length > prefered) count--;
            if (start + count < total) status = ERR_MORE_DATA;
        }
        int next = status == ERR_MORE_DATA ? start + count : 0;
        StringBuilder names = new StringBuilder();
        for (int i = start; i < start + count; i++) {
            if (names.length() > 0) names.append(", ");
            names.append(shareName(state, i));
        }
        SmbState.noteEvent("Share enumeration (level " + level + ") from "
                + remoteIp + ": returned " + (count == 0 ? "none" : names)
                + (status == ERR_MORE_DATA ? " (more data)" : ""));
        return enumStub(state, level, start, count, resumeRef != 0, status, next);
    }

    private static String shareName(SmbState state, int index) {
        return index == 0 ? state.config.shareName : "IPC$";
    }

    private static byte[] enumStub(SmbState state, int level, int start,
                                   int count, boolean resumePresent,
                                   int status) {
        return enumStub(state, level, start, count, resumePresent, status, 0);
    }

    /** [out] InfoStruct, TotalEntries, ResumeHandle, return value.
     *  Invalid level: null ShareInfo pointer, total 0. */
    private static byte[] enumStub(SmbState state, int level, int start,
                                   int count, boolean resumePresent,
                                   int status, int resumeNext) {
        boolean valid = level == 0 || level == 1;
        int nextRef = 0x00020000;
        Smb2.W w = new Smb2.W(256);
        w.u32(level);
        if (!valid) {
            w.u32(0); // ShareInfo = NULL
        } else {
            w.u32(nextRef += 4);          // ShareInfo referent
            w.u32(count);                 // EntriesRead
            w.u32(nextRef += 4);          // Buffer referent
            w.u32(count);                 // conformant array max_count
            int[] nameRefs = new int[count];
            int[] remarkRefs = new int[count];
            for (int i = 0; i < count; i++) {
                nameRefs[i] = nextRef += 4;
                w.u32(nameRefs[i]);
                if (level == 1) {
                    w.u32(start + i == 0 ? STYPE_DISKTREE : STYPE_IPC);
                    remarkRefs[i] = nextRef += 4;
                    w.u32(remarkRefs[i]);
                }
            }
            // Deferred [string] pointers, in entry order.
            for (int i = 0; i < count; i++) {
                writeString(w, shareName(state, start + i));
                if (level == 1)
                    writeString(w, start + i == 0 ? "NexPlayer SMB" : "Remote IPC");
            }
        }
        w.u32(valid ? 2 : 0);             // TotalEntries
        if (resumePresent) {
            w.u32(nextRef += 4).u32(resumeNext);
        } else {
            w.u32(0);                     // ResumeHandle = NULL
        }
        w.u32(status);                    // NET_API_STATUS return value
        return w.done();
    }

    /** NDR conformant varying UTF-16 string incl. NUL, 4-aligned. */
    private static void writeString(Smb2.W w, String s) {
        int chars = s.length() + 1;
        w.u32(chars).u32(0).u32(chars);
        w.utf16(s).u16(0);
        while ((w.len & 3) != 0) w.u8(0);
    }

    private static void skipContainer(Cursor c, int level, int entries)
            throws Exception {
        if (entries < 0 || entries > 4096) throw new Exception("entries");
        c.u32(); // conformant array max_count
        int fixed = level == 0 ? 4 : level == 1 ? 12 : -1;
        if (fixed < 0) throw new Exception("level");
        List<Integer> refs = new ArrayList<>();
        for (int i = 0; i < entries; i++) {
            refs.add(c.u32());
            if (level == 1) { c.u32(); refs.add(c.u32()); }
        }
        for (int ref : refs) if (ref != 0) c.skipString();
    }

    /** Bounds-checked little-endian NDR cursor. */
    private static final class Cursor {
        private final byte[] b;
        private int pos;
        Cursor(byte[] b) { this.b = b; }
        int remaining() { return b.length - pos; }
        int u32() throws Exception {
            if (remaining() < 4) throw new Exception("eof");
            int v = Smb2.u32(b, pos);
            pos += 4;
            return v;
        }
        void skipString() throws Exception {
            u32(); // max_count
            u32(); // offset
            int actual = u32();
            if (actual < 0 || actual > 8192 || remaining() < actual * 2)
                throw new Exception("string");
            pos += actual * 2;
            while ((pos & 3) != 0) pos++;
        }
    }
}
