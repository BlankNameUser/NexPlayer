package neel.nex.player.modules.smbserver;

import java.io.File;

/** Shared operation plumbing: one request context, one response
 *  (NTSTATUS + body after the 64-byte header), and the file
 *  metadata encoders every command reuses. */
final class SmbOps {
    private SmbOps() {}

    static final class Req {
        SmbState state;
        SmbState.Session session;
        SmbState.Tree tree;
        int command;
        byte[] body;       // after the 64-byte header
        byte[] packet;     // whole compound segment (header+body)
        long relatedFileId = -1; // previous CREATE handle (related compound)
        boolean related;
        String remoteIp = "";    // for SmbState.lastEvent diagnostics
    }

    static final class Resp {
        final int status;
        final byte[] body;
        long createdFileId = -1;
        Resp(int status, byte[] body) { this.status = status; this.body = body; }
    }

    static Resp ok(byte[] body) { return new Resp(Smb2.ST_SUCCESS, body); }

    /** SMB2 ERROR response body: StructureSize 9, no error data. */
    static Resp error(int status) {
        Smb2.W w = new Smb2.W(9);
        w.u16(9).u8(0).u8(0).u32(0).u8(0);
        return new Resp(status, w.done());
    }

    static int attributes(SmbConfig cfg, File f) {
        if (f == null) return Smb2.ATTR_NORMAL;
        int a = 0;
        if (f.isDirectory()) a |= Smb2.ATTR_DIRECTORY;
        if (cfg.readOnly || !f.canWrite()) a |= Smb2.ATTR_READONLY;
        if (f.getName().startsWith(".")) a |= Smb2.ATTR_HIDDEN;
        if (a == 0) a = Smb2.ATTR_ARCHIVE;
        else if (!f.isDirectory()) a |= Smb2.ATTR_ARCHIVE;
        return a;
    }

    static long allocation(File f) {
        if (f == null || f.isDirectory()) return 0;
        long len = f.length();
        return (len + 4095) & ~4095L;
    }

    /** Creation/access/write/change times — Android exposes only
     *  last-modified through java.io.File, so all four carry it. */
    static void times(Smb2.W w, File f) {
        long t = Smb2.fileTime(f == null ? System.currentTimeMillis()
                : Math.max(0, f.lastModified()));
        w.u64(t).u64(t).u64(t).u64(t);
    }

    /** Stable 64-bit file id from the canonical path. */
    static long fileIdOf(File f) {
        String p;
        try { p = f.getCanonicalPath(); }
        catch (Exception e) { p = f.getAbsolutePath(); }
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < p.length(); i++) {
            h ^= p.charAt(i);
            h *= 0x100000001b3L;
        }
        return h == 0 ? 1 : h;
    }

    static SmbState.Handle handleFor(Req req, long volatileId) {
        long id = volatileId;
        if (id == -1L && req.related) id = req.relatedFileId; // 0xFFFF... placeholder
        if (id <= 0) return null;
        SmbState.Handle h = req.state.handles.get(id);
        if (h == null) return null;
        if (req.session == null || h.sessionId != req.session.id) return null;
        if (req.tree != null && h.treeId != req.tree.id) return null;
        return h;
    }
}
