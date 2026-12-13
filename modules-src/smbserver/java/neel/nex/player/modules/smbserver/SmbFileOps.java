package neel.nex.player.modules.smbserver;

import java.io.File;
import java.io.RandomAccessFile;

/** Tree connect + file handle operations: CREATE (with read-only
 *  enforcement), READ, WRITE, FLUSH, CLOSE, LOCK. IPC$ connects
 *  as a pipe tree; the srvsvc pipe carries DCE/RPC share
 *  enumeration (RpcSrvsvc) via transceive or write+read. */
final class SmbFileOps {
    private SmbFileOps() {}

    // ------------------------------------------------ tree
    static SmbOps.Resp treeConnect(SmbOps.Req req) {
        byte[] b = req.body;
        if (b.length < 8) return SmbOps.error(Smb2.ST_INVALID_PARAMETER);
        int nameOff = Smb2.u16(b, 4), nameLen = Smb2.u16(b, 6);
        String path = Smb2.utf16(req.packet, nameOff, nameLen);
        String share = shareOf(path);
        SmbConfig cfg = req.state.config;
        boolean ipc = share.equalsIgnoreCase("IPC$");
        // Share-name match is case-insensitive, like Windows:
        // "nexsmb" connects to a share configured as "NexSMB".
        if (!ipc && !share.equalsIgnoreCase(cfg.shareName)) {
            SmbState.noteEvent("Tree connect refused: share '" + share
                    + "' not found (configured share is '"
                    + cfg.shareName + "') from " + req.remoteIp);
            return SmbOps.error(Smb2.ST_BAD_NETWORK_NAME);
        }
        SmbState.noteEvent("Tree connect: " + path + " from "
                + req.remoteIp + (ipc ? " (share enumeration)" : ""));
        SmbState.Tree tree = req.state.newTree(req.session.id, ipc);
        req.tree = tree;
        Smb2.W w = new Smb2.W(16);
        w.u16(16);
        w.u8(ipc ? 2 : 1);          // ShareType: PIPE / DISK
        w.u8(0);                    // Reserved
        w.u32(0);                   // ShareFlags: manual caching
        w.u32(0);                   // Capabilities
        w.u32(cfg.readOnly && !ipc ? Smb2.ACC_READONLY_MAX : Smb2.ACC_ALL);
        SmbOps.Resp r = SmbOps.ok(w.done());
        r.createdFileId = tree.id; // reused by connection for header TreeId
        return r;
    }

    static String shareOf(String uncPath) {
        String p = uncPath == null ? "" : uncPath.trim();
        while (p.startsWith("\\")) p = p.substring(1);
        int slash = p.indexOf('\\');
        if (slash >= 0) p = p.substring(slash + 1);
        slash = p.indexOf('\\');
        if (slash >= 0) p = p.substring(0, slash);
        return p;
    }

    static SmbOps.Resp treeDisconnect(SmbOps.Req req) {
        if (req.tree != null) req.state.dropTree(req.tree.id);
        Smb2.W w = new Smb2.W(4);
        w.u16(4).u16(0);
        return SmbOps.ok(w.done());
    }

    // ------------------------------------------------ create
    static SmbOps.Resp create(SmbOps.Req req) {
        byte[] b = req.body;
        if (b.length < 56) return SmbOps.error(Smb2.ST_INVALID_PARAMETER);
        int desired = Smb2.u32(b, 24);
        int fileAttrs = Smb2.u32(b, 28);
        int disposition = Smb2.u32(b, 36);
        int options = Smb2.u32(b, 40);
        int nameOff = Smb2.u16(b, 44), nameLen = Smb2.u16(b, 46);
        int ctxOff = Smb2.u32(b, 48), ctxLen = Smb2.u32(b, 52);
        String name = Smb2.utf16(req.packet, nameOff, nameLen);
        SmbConfig cfg = req.state.config;

        if (req.tree.ipc) return createPipe(req, name);

        String rel = SmbPaths.normalizeRel(name);
        if (rel == null) return SmbOps.error(Smb2.ST_OBJECT_NAME_INVALID);
        int access = Smb2.expandAccess(desired, cfg.readOnly);
        boolean wantsWrite = (access & Smb2.ACC_WRITE_ANY) != 0;
        boolean creating = disposition == 0 || disposition == 2
                || disposition == 3 || disposition == 4 || disposition == 5;
        boolean truncating = disposition == 0 || disposition == 4
                || disposition == 5;
        boolean deleteOnClose = (options & 0x1000) != 0;
        if (cfg.readOnly && (wantsWrite || truncating || deleteOnClose
                || (disposition == 2) || (disposition == 3 && !exists(cfg, rel))))
            return SmbOps.error(Smb2.ST_ACCESS_DENIED);

        SmbPaths.Resolved res = SmbPaths.resolve(cfg.root, rel);
        if (res == null) return SmbOps.error(Smb2.ST_ACCESS_DENIED);
        if (!res.parentExists)
            return SmbOps.error(Smb2.ST_OBJECT_PATH_NOT_FOUND);
        File f = res.file;
        int action;
        boolean wantDir = (options & 0x00000001) != 0;
        boolean wantFile = (options & 0x00000040) != 0;
        try {
            if (res.exists) {
                if (disposition == 2) // CREATE: must not exist
                    return SmbOps.error(Smb2.ST_OBJECT_NAME_COLLISION);
                if (f.isDirectory() && wantFile)
                    return SmbOps.error(Smb2.ST_FILE_IS_A_DIRECTORY);
                if (!f.isDirectory() && wantDir)
                    return SmbOps.error(Smb2.ST_NOT_A_DIRECTORY);
                if (truncating) {
                    if (f.isDirectory())
                        return SmbOps.error(Smb2.ST_FILE_IS_A_DIRECTORY);
                    try (RandomAccessFile raf = new RandomAccessFile(f, "rw")) {
                        raf.setLength(0);
                    }
                    action = disposition == 0 ? 0 : 3; // SUPERSEDED/OVERWRITTEN
                } else {
                    action = 1; // OPENED
                }
            } else {
                if (disposition == 1 || disposition == 4) // OPEN/OVERWRITE
                    return SmbOps.error(Smb2.ST_OBJECT_NAME_NOT_FOUND);
                if (cfg.readOnly) return SmbOps.error(Smb2.ST_ACCESS_DENIED);
                if (wantDir || (fileAttrs & Smb2.ATTR_DIRECTORY) != 0) {
                    if (!f.mkdir()) return SmbOps.error(Smb2.ST_ACCESS_DENIED);
                } else {
                    if (!f.createNewFile())
                        return SmbOps.error(Smb2.ST_ACCESS_DENIED);
                }
                action = 2; // CREATED
                res.exists = true;
            }
        } catch (Exception e) {
            return SmbOps.error(Smb2.ST_ACCESS_DENIED);
        }

        SmbState.Handle h = req.state.newHandle(req.session.id, req.tree.id);
        h.file = f;
        h.relPath = rel;
        h.directory = f.isDirectory();
        h.grantedAccess = access == 0 ? Smb2.ACC_READ_ATTRS : access;
        h.deleteOnClose = deleteOnClose && !cfg.readOnly;

        byte[] contexts = createContexts(req, ctxOff, ctxLen, h);
        Smb2.W w = new Smb2.W(88 + contexts.length);
        w.u16(89).u8(0).u8(0);       // StructureSize, OplockLevel none, Flags
        w.u32(action);
        SmbOps.times(w, f);
        w.u64(SmbOps.allocation(f));
        w.u64(f.isDirectory() ? 0 : f.length());
        w.u32(SmbOps.attributes(cfg, f));
        w.u32(0);                    // Reserved2
        w.u64(SmbOps.fileIdOf(f));   // persistent file id
        w.u64(h.id);                 // volatile file id
        if (contexts.length > 0) {
            w.u32(Smb2.HEADER + 88);
            w.u32(contexts.length);
            w.bytes(contexts);
        } else {
            w.u32(0).u32(0);
        }
        SmbOps.Resp r = SmbOps.ok(w.done());
        r.createdFileId = h.id;
        return r;
    }

    private static boolean exists(SmbConfig cfg, String rel) {
        SmbPaths.Resolved r = SmbPaths.resolve(cfg.root, rel);
        return r != null && r.exists;
    }

    /** IPC$ pipe open. srvsvc carries share enumeration
     *  (RpcSrvsvc); lsarpc/samr handles open but their RPC
     *  interface bind is rejected, so clients fall back cleanly. */
    private static SmbOps.Resp createPipe(SmbOps.Req req, String name) {
        String pipe = name == null ? "" : name.replace("\\", "");
        if (!pipe.equalsIgnoreCase("srvsvc") && !pipe.isEmpty()
                && !pipe.equalsIgnoreCase("lsarpc")
                && !pipe.equalsIgnoreCase("samr")) {
            SmbState.noteEvent("Pipe open refused: '" + pipe
                    + "' from " + req.remoteIp);
            return SmbOps.error(Smb2.ST_OBJECT_NAME_NOT_FOUND);
        }
        SmbState.noteEvent("Pipe open: \\" + pipe + " from " + req.remoteIp);
        SmbState.Handle h = req.state.newHandle(req.session.id, req.tree.id);
        h.pipe = true;
        h.relPath = pipe;
        h.grantedAccess = Smb2.ACC_ALL;
        Smb2.W w = new Smb2.W(88);
        w.u16(89).u8(0).u8(0).u32(1);
        SmbOps.times(w, null);
        w.u64(0).u64(0).u32(Smb2.ATTR_NORMAL).u32(0);
        w.u64(0x49504324L).u64(h.id);
        w.u32(0).u32(0);
        SmbOps.Resp r = SmbOps.ok(w.done());
        r.createdFileId = h.id;
        return r;
    }

    /** Answer the create contexts we understand: MxAc (maximal
     *  access) and QFid (file id). Lease (RqLs) and others get
     *  no context back = not granted, which clients accept. */
    private static byte[] createContexts(SmbOps.Req req, int ctxOff, int ctxLen,
                                         SmbState.Handle h) {
        if (ctxOff <= 0 || ctxLen < 16 || ctxOff + ctxLen > req.packet.length)
            return new byte[0];
        Smb2.W out = new Smb2.W();
        int pos = ctxOff, end = ctxOff + ctxLen;
        while (pos + 16 <= end) {
            int next = Smb2.u32(req.packet, pos);
            int nameOff = Smb2.u16(req.packet, pos + 4);
            int nameLen = Smb2.u16(req.packet, pos + 6);
            String cname = new String(Smb2.slice(req.packet, pos + nameOff, nameLen),
                    java.nio.charset.StandardCharsets.US_ASCII);
            if (cname.equals("MxAc")) {
                appendContext(out, "MxAc", mxAcBody(req));
            } else if (cname.equals("QFid")) {
                Smb2.W body = new Smb2.W(32);
                body.u64(SmbOps.fileIdOf(h.file)).u64(h.id).zeros(16);
                appendContext(out, "QFid", body.done());
            }
            if (next == 0) break;
            pos += next;
        }
        return out.done();
    }

    private static byte[] mxAcBody(SmbOps.Req req) {
        Smb2.W body = new Smb2.W(8);
        body.u32(Smb2.ST_SUCCESS);
        body.u32(req.state.config.readOnly ? Smb2.ACC_READONLY_MAX : Smb2.ACC_ALL);
        return body.done();
    }

    private static void appendContext(Smb2.W out, String name, byte[] data) {
        int start = out.len;
        int nameBytes = name.length();
        int dataOff = 16 + nameBytes;
        dataOff = (dataOff + 7) & ~7;
        int total = dataOff + data.length;
        int padded = (total + 7) & ~7;
        out.u32(0); // Next, patched below (0 for last; fixed by caller order)
        out.u16(16).u16(nameBytes);
        out.u16(0).u16(0); // Reserved, DataOffset patched next
        out.u32(data.length);
        out.bytes(name.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        while (out.len - start < dataOff) out.u8(0);
        out.bytes(data);
        while (out.len - start < padded) out.u8(0);
        out.put16(start + 10, dataOff);
        // Link previous context to this one.
        if (start > 0) out.put32(prevContextStart(out, start), start - prevContextStart(out, start));
    }

    private static int prevContextStart(Smb2.W out, int start) {
        int pos = 0, prev = 0;
        while (pos < start) {
            prev = pos;
            int next = Smb2.u32(out.buf, pos);
            if (next == 0) break;
            pos += next;
        }
        return prev;
    }

    // ------------------------------------------------ read/write
    static SmbOps.Resp read(SmbOps.Req req) {
        byte[] b = req.body;
        if (b.length < 48) return SmbOps.error(Smb2.ST_INVALID_PARAMETER);
        int length = Smb2.u32(b, 4);
        long offset = Smb2.u64(b, 8);
        SmbState.Handle h = SmbOps.handleFor(req, Smb2.u64(b, 24));
        if (h == null) return SmbOps.error(Smb2.ST_INVALID_HANDLE);
        if (h.pipe) {
            // Drain queued RPC response PDUs (write-then-read
            // enumeration, or the tail of an overflowed
            // transceive). Offset is meaningless on a pipe.
            byte[] data = RpcSrvsvc.take(h, Math.max(0, length));
            if (data.length == 0) return SmbOps.error(Smb2.ST_PIPE_EMPTY);
            Smb2.W w = new Smb2.W(16 + data.length);
            w.u16(17).u8(Smb2.HEADER + 16).u8(0);
            w.u32(data.length).u32(RpcSrvsvc.queued(h)).u32(0);
            w.bytes(data);
            return SmbOps.ok(w.done());
        }
        if (h.directory) return SmbOps.error(Smb2.ST_FILE_IS_A_DIRECTORY);
        if ((h.grantedAccess & Smb2.ACC_READ_DATA) == 0
                && (h.grantedAccess & Smb2.ACC_EXECUTE) == 0)
            return SmbOps.error(Smb2.ST_ACCESS_DENIED);
        int cap = Math.min(length, 1024 * 1024);
        if (cap < 0) return SmbOps.error(Smb2.ST_INVALID_PARAMETER);
        try {
            RandomAccessFile raf = raf(h, false);
            long size = raf.length();
            if (offset >= size) return SmbOps.error(Smb2.ST_END_OF_FILE);
            int want = (int) Math.min(cap, size - offset);
            byte[] data = new byte[want];
            raf.seek(offset);
            int got = 0;
            while (got < want) {
                int n = raf.read(data, got, want - got);
                if (n < 0) break;
                got += n;
            }
            Smb2.W w = new Smb2.W(16 + got);
            w.u16(17).u8(Smb2.HEADER + 16).u8(0);
            w.u32(got).u32(0).u32(0);
            w.bytes(data, 0, got);
            return SmbOps.ok(w.done());
        } catch (Exception e) {
            return SmbOps.error(Smb2.ST_ACCESS_DENIED);
        }
    }

    static SmbOps.Resp write(SmbOps.Req req) {
        byte[] b = req.body;
        if (b.length < 48) return SmbOps.error(Smb2.ST_INVALID_PARAMETER);
        int dataOff = Smb2.u16(b, 2);
        int length = Smb2.u32(b, 4);
        long offset = Smb2.u64(b, 8);
        SmbState.Handle h = SmbOps.handleFor(req, Smb2.u64(b, 24));
        if (h == null) return SmbOps.error(Smb2.ST_INVALID_HANDLE);
        if (h.pipe) {
            // Feed RPC PDUs; responses queue for pipe READ.
            // A read-only share still enumerates: this is the
            // IPC$ pipe, not the disk share.
            if (dataOff < 0 || length < 0
                    || dataOff + length > req.packet.length)
                return SmbOps.error(Smb2.ST_INVALID_PARAMETER);
            RpcSrvsvc.exchange(req.state, h,
                    Smb2.slice(req.packet, dataOff, length), req.remoteIp);
            Smb2.W w = new Smb2.W(16);
            w.u16(17).u16(0).u32(length).u32(0).u16(0).u16(0);
            return SmbOps.ok(w.done());
        }
        if (req.state.config.readOnly) return SmbOps.error(Smb2.ST_ACCESS_DENIED);
        if (h.directory) return SmbOps.error(Smb2.ST_FILE_IS_A_DIRECTORY);
        if ((h.grantedAccess & (Smb2.ACC_WRITE_DATA | Smb2.ACC_APPEND_DATA)) == 0)
            return SmbOps.error(Smb2.ST_ACCESS_DENIED);
        if (dataOff < 0 || dataOff + length > req.packet.length || length < 0)
            return SmbOps.error(Smb2.ST_INVALID_PARAMETER);
        try {
            RandomAccessFile raf = raf(h, true);
            long at = offset == -1L ? raf.length() : offset; // append
            raf.seek(at);
            raf.write(req.packet, dataOff, length);
            Smb2.W w = new Smb2.W(16);
            w.u16(17).u16(0).u32(length).u32(0).u16(0).u16(0);
            return SmbOps.ok(w.done());
        } catch (Exception e) {
            return SmbOps.error(Smb2.ST_DISK_FULL);
        }
    }

    private static RandomAccessFile raf(SmbState.Handle h, boolean write)
            throws Exception {
        synchronized (h) {
            if (h.raf == null)
                h.raf = new RandomAccessFile(h.file, write ? "rw" : "r");
            return h.raf;
        }
    }

    static SmbOps.Resp flush(SmbOps.Req req) {
        SmbState.Handle h = SmbOps.handleFor(req, Smb2.u64(req.body, 16));
        if (h == null) return SmbOps.error(Smb2.ST_INVALID_HANDLE);
        try {
            if (h.raf != null) h.raf.getFD().sync();
        } catch (Exception ignored) {}
        Smb2.W w = new Smb2.W(4);
        w.u16(4).u16(0);
        return SmbOps.ok(w.done());
    }

    static SmbOps.Resp close(SmbOps.Req req) {
        byte[] b = req.body;
        int flags = b.length >= 2 ? Smb2.u16(b, 2) : 0;
        SmbState.Handle h = SmbOps.handleFor(req, Smb2.u64(b, 16));
        if (h == null) return SmbOps.error(Smb2.ST_INVALID_HANDLE);
        File f = h.file;
        Smb2.W w = new Smb2.W(60);
        w.u16(60).u16(flags & 1).u32(0);
        if ((flags & 1) != 0 && f != null) {
            SmbOps.times(w, f);
            w.u64(SmbOps.allocation(f));
            w.u64(f.isDirectory() ? 0 : f.length());
            w.u32(SmbOps.attributes(req.state.config, f));
        } else {
            w.zeros(32).u64(0).u64(0).u32(0);
        }
        req.state.closeHandle(h);
        return SmbOps.ok(w.done());
    }

    // ------------------------------------------------ lock
    /** Byte-range locks, fail-immediately only (no async wait):
     *  enough for Office-style exclusive locks on a writable
     *  share; conflicting requests get LOCK_NOT_GRANTED. */
    static SmbOps.Resp lock(SmbOps.Req req) {
        byte[] b = req.body;
        if (b.length < 48) return SmbOps.error(Smb2.ST_INVALID_PARAMETER);
        int count = Smb2.u16(b, 2);
        SmbState.Handle h = SmbOps.handleFor(req, Smb2.u64(b, 16));
        if (h == null) return SmbOps.error(Smb2.ST_INVALID_HANDLE);
        String key = h.file == null ? "" : h.file.getAbsolutePath();
        synchronized (req.state.locks) {
            for (int i = 0; i < count; i++) {
                int o = 24 + i * 24;
                if (o + 24 > b.length) break;
                long off = Smb2.u64(b, o), len = Smb2.u64(b, o + 8);
                int flags = Smb2.u32(b, o + 16);
                if ((flags & 0x4) != 0) { // UNLOCK
                    boolean removed = req.state.locks.removeIf(l ->
                            l.handleId == h.id && l.offset == off && l.length == len);
                    if (!removed) return SmbOps.error(Smb2.ST_RANGE_NOT_LOCKED);
                    continue;
                }
                boolean exclusive = (flags & 0x2) != 0;
                for (SmbState.LockRange l : req.state.locks) {
                    if (l.handleId == h.id || !l.pathKey.equals(key)) continue;
                    boolean overlap = off < l.offset + l.length
                            && l.offset < off + len;
                    if (overlap && (exclusive || l.exclusive))
                        return SmbOps.error(Smb2.ST_LOCK_NOT_GRANTED);
                }
                SmbState.LockRange l = new SmbState.LockRange();
                l.handleId = h.id; l.pathKey = key;
                l.offset = off; l.length = len; l.exclusive = exclusive;
                req.state.locks.add(l);
            }
        }
        Smb2.W w = new Smb2.W(4);
        w.u16(4).u16(0);
        return SmbOps.ok(w.done());
    }
}
