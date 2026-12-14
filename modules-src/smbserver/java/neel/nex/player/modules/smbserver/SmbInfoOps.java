package neel.nex.player.modules.smbserver;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** QUERY_DIRECTORY, QUERY_INFO, SET_INFO and IOCTL. Set-info is
 *  where rename/delete-pending/truncate live — all refused on a
 *  read-only share. IOCTL implements FSCTL_PIPE_TRANSCEIVE /
 *  FSCTL_PIPE_WAIT for the srvsvc pipe (share enumeration, see
 *  RpcSrvsvc); other FSCTLs answer NOT_SUPPORTED. */
final class SmbInfoOps {
    private SmbInfoOps() {}

    // ------------------------------------------------ query dir
    static SmbOps.Resp queryDirectory(SmbOps.Req req) {
        byte[] b = req.body;
        if (b.length < 32) return SmbOps.error(Smb2.ST_INVALID_PARAMETER);
        int infoClass = Smb2.u8(b, 2);
        int flags = Smb2.u8(b, 3);
        int fileIndex = Smb2.u32(b, 4);
        SmbState.Handle h = SmbOps.handleFor(req, Smb2.u64(b, 16));
        int nameOff = Smb2.u16(b, 24), nameLen = Smb2.u16(b, 26);
        int outLen = Smb2.u32(b, 28);
        if (h == null) return SmbOps.error(Smb2.ST_INVALID_HANDLE);
        if (h.pipe || !h.directory) return SmbOps.error(Smb2.ST_NOT_A_DIRECTORY);
        String pattern = Smb2.utf16(req.packet, nameOff, nameLen);
        if (pattern.isEmpty()) pattern = "*";
        // Pattern is a single component (may contain wildcards);
        // strip any directory prefix clients include.
        int slash = pattern.lastIndexOf('\\');
        if (slash >= 0) pattern = pattern.substring(slash + 1);
        if (pattern.contains(":"))
            return SmbOps.error(Smb2.ST_OBJECT_NAME_INVALID);

        boolean restart = (flags & 0x01) != 0 || (flags & 0x10) != 0;
        boolean single = (flags & 0x02) != 0;
        boolean indexSpecified = (flags & 0x04) != 0;
        synchronized (h) {
            if (restart || h.scanEntries == null
                    || !pattern.equals(h.scanPattern)) {
                h.scanPattern = pattern;
                h.scanEntries = scan(h.file, pattern);
                h.scanIndex = 0;
                if (h.scanEntries.isEmpty()) {
                    return SmbOps.error(SmbPaths.hasWildcard(pattern)
                            ? Smb2.ST_NO_MORE_FILES : Smb2.ST_NO_SUCH_FILE);
                }
            }
            if (indexSpecified) h.scanIndex = Math.max(0, fileIndex);
            if (h.scanIndex >= h.scanEntries.size())
                return SmbOps.error(Smb2.ST_NO_MORE_FILES);

            Smb2.W out = new Smb2.W(Math.min(outLen, 65536));
            int startIndex = h.scanIndex;
            int lastEntryPos = -1;
            while (h.scanIndex < h.scanEntries.size()) {
                File f = h.scanEntries.get(h.scanIndex);
                byte[] entry = dirEntry(req, infoClass, f, h.scanIndex);
                if (entry == null)
                    return SmbOps.error(Smb2.ST_INVALID_INFO_CLASS);
                int padded = (entry.length + 7) & ~7;
                if (out.len > 0 && out.len + padded > outLen) break;
                if (out.len == 0 && entry.length > outLen)
                    return SmbOps.error(Smb2.ST_INFO_LENGTH_MISMATCH);
                lastEntryPos = out.len;
                out.bytes(entry);
                while ((out.len & 7) != 0) out.u8(0);
                h.scanIndex++;
                if (single) break;
            }
            if (lastEntryPos < 0) return SmbOps.error(Smb2.ST_NO_MORE_FILES);
            // Patch NextEntryOffset chain; last entry gets 0 and
            // the buffer is trimmed to its real end (no padding).
            int pos = 0;
            while (pos < lastEntryPos) {
                int entryLen = dirEntryLength(req, infoClass,
                        h.scanEntries.get(startIndex++));
                int next = (entryLen + 7) & ~7;
                out.put32(pos, next);
                pos += next;
            }
            out.put32(lastEntryPos, 0);
            int realEnd = lastEntryPos + dirEntryLength(req, infoClass,
                    h.scanEntries.get(h.scanIndex - 1));
            byte[] data = Arrays.copyOf(out.buf, realEnd);
            Smb2.W w = new Smb2.W(8 + data.length);
            w.u16(9).u16(Smb2.HEADER + 8).u32(data.length);
            w.bytes(data);
            return SmbOps.ok(w.done());
        }
    }

    private static List<File> scan(File dir, String pattern) {
        List<File> out = new ArrayList<>();
        File[] kids = dir.listFiles();
        if (kids == null) return out;
        Arrays.sort(kids, (a, b2) -> a.getName().compareToIgnoreCase(b2.getName()));
        for (File k : kids)
            if (SmbPaths.wildcardMatch(pattern, k.getName())) out.add(k);
        return out;
    }

    private static int dirEntryFixed(int infoClass) {
        switch (infoClass) {
            case 1: return 64;    // FileDirectoryInformation
            case 2: return 68;    // FileFullDirectoryInformation
            case 38: return 80;   // FileIdFullDirectoryInformation
            case 3: return 94;    // FileBothDirectoryInformation
            case 37: return 104;  // FileIdBothDirectoryInformation
            case 12: return 12;   // FileNamesInformation
            default: return -1;
        }
    }

    private static int dirEntryLength(SmbOps.Req req, int infoClass, File f) {
        int fixed = dirEntryFixed(infoClass);
        return fixed + f.getName().getBytes(StandardCharsets.UTF_16LE).length;
    }

    private static byte[] dirEntry(SmbOps.Req req, int infoClass, File f, int index) {
        int fixed = dirEntryFixed(infoClass);
        if (fixed < 0) return null;
        byte[] name = f.getName().getBytes(StandardCharsets.UTF_16LE);
        Smb2.W w = new Smb2.W(fixed + name.length);
        w.u32(0);                 // NextEntryOffset, patched by caller
        w.u32(index + 1);         // FileIndex
        if (infoClass == 12) {
            w.u32(name.length);
            w.bytes(name);
            return w.done();
        }
        SmbOps.times(w, f);
        w.u64(f.isDirectory() ? 0 : f.length());
        w.u64(SmbOps.allocation(f));
        w.u32(SmbOps.attributes(req.state.config, f));
        w.u32(name.length);
        if (infoClass == 2 || infoClass == 38 || infoClass == 3 || infoClass == 37)
            w.u32(0);             // EaSize
        if (infoClass == 38) {
            w.u32(0);             // Reserved
            w.u64(SmbOps.fileIdOf(f));
        }
        if (infoClass == 3 || infoClass == 37) {
            w.u8(0).u8(0);        // ShortNameLength, Reserved
            w.zeros(24);          // ShortName
            if (infoClass == 37) {
                w.u16(0);         // Reserved2
                w.u64(SmbOps.fileIdOf(f));
            }
        }
        w.bytes(name);
        return w.done();
    }

    // ------------------------------------------------ query info
    static SmbOps.Resp queryInfo(SmbOps.Req req) {
        byte[] b = req.body;
        if (b.length < 40) return SmbOps.error(Smb2.ST_INVALID_PARAMETER);
        int infoType = Smb2.u8(b, 2);
        int infoClass = Smb2.u8(b, 3);
        int outLen = Smb2.u32(b, 4);
        int additional = Smb2.u32(b, 16);
        SmbState.Handle h = SmbOps.handleFor(req, Smb2.u64(b, 32));
        if (h == null) return SmbOps.error(Smb2.ST_INVALID_HANDLE);
        byte[] data;
        switch (infoType) {
            case 1: data = fileInfo(req, h, infoClass); break;
            case 2: data = fsInfo(req, infoClass); break;
            case 3: data = securityInfo(req, h, additional); break;
            default: return SmbOps.error(Smb2.ST_NOT_SUPPORTED);
        }
        if (data == null) return SmbOps.error(Smb2.ST_INVALID_INFO_CLASS);
        if (data.length > outLen && outLen > 0)
            data = Arrays.copyOf(data, outLen);
        Smb2.W w = new Smb2.W(8 + data.length);
        w.u16(9).u16(Smb2.HEADER + 8).u32(data.length);
        w.bytes(data);
        return SmbOps.ok(w.done());
    }

    private static byte[] fileInfo(SmbOps.Req req, SmbState.Handle h, int cls) {
        File f = h.file;
        SmbConfig cfg = req.state.config;
        Smb2.W w = new Smb2.W(128);
        switch (cls) {
            case 4: // Basic
                SmbOps.times(w, f);
                w.u32(SmbOps.attributes(cfg, f)).u32(0);
                break;
            case 5: // Standard
                w.u64(SmbOps.allocation(f));
                w.u64(f != null && !f.isDirectory() ? f.length() : 0);
                w.u32(1).u8(h.deleteOnClose ? 1 : 0)
                        .u8(h.directory ? 1 : 0).u16(0);
                break;
            case 6: // Internal
                w.u64(f == null ? 0 : SmbOps.fileIdOf(f));
                break;
            case 7: // Ea
                w.u32(0);
                break;
            case 8: // Access
                w.u32(h.grantedAccess);
                break;
            case 9: { // Name: \relative\path
                String name = "\\" + h.relPath.replace('/', '\\');
                byte[] n = name.getBytes(StandardCharsets.UTF_16LE);
                w.u32(n.length).bytes(n);
                break;
            }
            case 14: // Position
                w.u64(h.position);
                break;
            case 16: // Mode
                w.u32(0);
                break;
            case 17: // Alignment
                w.u32(0);
                break;
            case 18: { // All: Basic+Standard+Internal+Ea+Access+Position+Mode+Alignment+Name
                SmbOps.times(w, f);
                w.u32(SmbOps.attributes(cfg, f)).u32(0);
                w.u64(SmbOps.allocation(f));
                w.u64(f != null && !f.isDirectory() ? f.length() : 0);
                w.u32(1).u8(h.deleteOnClose ? 1 : 0)
                        .u8(h.directory ? 1 : 0).u16(0);
                w.u64(f == null ? 0 : SmbOps.fileIdOf(f));
                w.u32(0);                 // EaSize
                w.u32(h.grantedAccess);
                w.u64(h.position);
                w.u32(0);                 // Mode
                w.u32(0);                 // Alignment
                String name = "\\" + h.relPath.replace('/', '\\');
                byte[] n = name.getBytes(StandardCharsets.UTF_16LE);
                w.u32(n.length).bytes(n);
                break;
            }
            case 21: { // AlternateName: same as name (no 8.3 names)
                String base = f == null ? "" : f.getName();
                byte[] n = base.getBytes(StandardCharsets.UTF_16LE);
                w.u32(n.length).bytes(n);
                break;
            }
            case 23: // Pipe: message read mode, queue completion
                w.u32(1).u32(0);
                break;
            case 22: { // Stream: one unnamed $DATA stream
                if (h.directory) return new byte[0];
                byte[] n = "::$DATA".getBytes(StandardCharsets.UTF_16LE);
                w.u32(0).u32(n.length);
                w.u64(f == null ? 0 : f.length());
                w.u64(SmbOps.allocation(f));
                w.bytes(n);
                break;
            }
            case 28: // Compression
                w.zeros(16);
                break;
            case 34: // NetworkOpen
                SmbOps.times(w, f);
                w.u64(SmbOps.allocation(f));
                w.u64(f != null && !f.isDirectory() ? f.length() : 0);
                w.u32(SmbOps.attributes(cfg, f)).u32(0);
                break;
            case 35: // AttributeTag
                w.u32(SmbOps.attributes(cfg, f)).u32(0);
                break;
            default:
                return null;
        }
        return w.done();
    }

    private static byte[] fsInfo(SmbOps.Req req, int cls) {
        SmbConfig cfg = req.state.config;
        File root = cfg.root;
        long total = root.getTotalSpace(), free = root.getUsableSpace();
        Smb2.W w = new Smb2.W(64);
        switch (cls) {
            case 1: { // Volume
                w.u64(Smb2.fileTime(req.state.startMillis));
                w.u32(0x4E455850); // serial "NEXP"
                byte[] label = cfg.shareName.getBytes(StandardCharsets.UTF_16LE);
                w.u32(label.length).u8(0).u8(0).bytes(label);
                break;
            }
            case 3: // Size
                w.u64(total / 4096).u64(free / 4096).u32(8).u32(512);
                break;
            case 7: // FullSize
                w.u64(total / 4096).u64(free / 4096).u64(free / 4096)
                        .u32(8).u32(512);
                break;
            case 4: // Device: disk, remote
                w.u32(7).u32(0x10);
                break;
            case 5: { // Attribute
                // Case-preserved names + Unicode on disk. No ACLs,
                // no named streams (ADS is refused), no quotas.
                w.u32(0x00000002 | 0x00000004);
                w.u32(255);
                byte[] fs = "NTFS".getBytes(StandardCharsets.UTF_16LE);
                w.u32(fs.length).bytes(fs);
                break;
            }
            case 11: // SectorSize
                w.u32(512).u32(4096).u32(0).u32(0);
                break;
            default:
                return null;
        }
        return w.done();
    }

    /** Minimal self-relative security descriptor: owner/group =
     *  Everyone, one DACL ACE allowing Everyone the share's
     *  maximal access. Enough for Explorer/Finder properties;
     *  real ACLs are not modeled (single-user share). */
    private static byte[] securityInfo(SmbOps.Req req, SmbState.Handle h,
                                       int additional) {
        byte[] everyone = {1, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0}; // S-1-1-0
        int mask = req.state.config.readOnly ? Smb2.ACC_READONLY_MAX : Smb2.ACC_ALL;
        // DACL: revision 2, size, ace count 1; ACE: allow, flags
        // inherit, size 20, mask, SID.
        Smb2.W dacl = new Smb2.W(28);
        dacl.u8(2).u8(0).u16(28).u16(1).u16(0);
        dacl.u8(0).u8(0x03).u16(20).u32(mask).bytes(everyone);
        boolean wantOwner = (additional & 0x1) != 0;
        boolean wantGroup = (additional & 0x2) != 0;
        boolean wantDacl = (additional & 0x4) != 0;
        if (additional == 0) { wantOwner = wantGroup = wantDacl = true; }
        int header = 20;
        int ownerOff = wantOwner ? header : 0;
        int groupOff = wantGroup ? header + (wantOwner ? everyone.length : 0) : 0;
        int daclOff = wantDacl ? header + (wantOwner ? everyone.length : 0)
                + (wantGroup ? everyone.length : 0) : 0;
        Smb2.W w = new Smb2.W(64);
        w.u8(1).u8(0).u16(0x8004); // revision, control: self-relative + DACL present
        w.u32(ownerOff).u32(groupOff).u32(0).u32(daclOff);
        if (wantOwner) w.bytes(everyone);
        if (wantGroup) w.bytes(everyone);
        if (wantDacl) w.bytes(dacl.done());
        return w.done();
    }

    // ------------------------------------------------ set info
    static SmbOps.Resp setInfo(SmbOps.Req req) {
        byte[] b = req.body;
        if (b.length < 32) return SmbOps.error(Smb2.ST_INVALID_PARAMETER);
        int infoType = Smb2.u8(b, 2);
        int infoClass = Smb2.u8(b, 3);
        int bufLen = Smb2.u32(b, 4);
        int bufOff = Smb2.u16(b, 8);
        SmbState.Handle h = SmbOps.handleFor(req, Smb2.u64(b, 24));
        if (h == null) return SmbOps.error(Smb2.ST_INVALID_HANDLE);
        byte[] data = Smb2.slice(req.packet, bufOff, bufLen);
        SmbConfig cfg = req.state.config;
        if (infoType != 1) return SmbOps.error(Smb2.ST_NOT_SUPPORTED);
        switch (infoClass) {
            case 4: { // Basic: times/attributes
                if (cfg.readOnly) return SmbOps.error(Smb2.ST_ACCESS_DENIED);
                long write = data.length >= 24 ? Smb2.u64(data, 16) : 0;
                if (write > 0 && h.file != null)
                    h.file.setLastModified(Smb2.epochMillis(write));
                break;
            }
            case 10: { // Rename
                if (cfg.readOnly) return SmbOps.error(Smb2.ST_ACCESS_DENIED);
                return rename(req, h, data);
            }
            case 13: { // Disposition: delete pending
                if (cfg.readOnly) return SmbOps.error(Smb2.ST_ACCESS_DENIED);
                boolean del = data.length > 0 && data[0] != 0;
                if (del && h.directory && h.file != null) {
                    String[] kids = h.file.list();
                    if (kids != null && kids.length > 0)
                        return SmbOps.error(Smb2.ST_DIRECTORY_NOT_EMPTY);
                }
                h.deleteOnClose = del;
                break;
            }
            case 14: // Position
                h.position = data.length >= 8 ? Smb2.u64(data, 0) : 0;
                break;
            case 16: // Mode: accepted, nothing to model
                break;
            case 20: { // EndOfFile: truncate/extend
                if (cfg.readOnly) return SmbOps.error(Smb2.ST_ACCESS_DENIED);
                if (h.directory) return SmbOps.error(Smb2.ST_FILE_IS_A_DIRECTORY);
                long size = data.length >= 8 ? Smb2.u64(data, 0) : 0;
                try {
                    if (h.raf == null) h.raf = new RandomAccessFile(h.file, "rw");
                    h.raf.setLength(size);
                } catch (Exception e) {
                    return SmbOps.error(Smb2.ST_DISK_FULL);
                }
                break;
            }
            default:
                return SmbOps.error(Smb2.ST_INVALID_INFO_CLASS);
        }
        Smb2.W w = new Smb2.W(2);
        w.u16(2);
        return SmbOps.ok(w.done());
    }

    private static SmbOps.Resp rename(SmbOps.Req req, SmbState.Handle h,
                                      byte[] data) {
        if (data.length < 20) return SmbOps.error(Smb2.ST_INVALID_PARAMETER);
        boolean replace = data[0] != 0;
        int nameLen = Smb2.u32(data, 16);
        String name = Smb2.utf16(data, 20, nameLen);
        String rel = SmbPaths.normalizeRel(name);
        if (rel == null || rel.isEmpty())
            return SmbOps.error(Smb2.ST_OBJECT_NAME_INVALID);
        // A bare new name (no directory) renames within the
        // current folder; a path is share-relative.
        if (!rel.contains("/") && h.relPath.contains("/")) {
            rel = h.relPath.substring(0, h.relPath.lastIndexOf('/') + 1) + rel;
        }
        SmbPaths.Resolved res = SmbPaths.resolve(req.state.config.root, rel);
        if (res == null) return SmbOps.error(Smb2.ST_ACCESS_DENIED);
        if (!res.parentExists) return SmbOps.error(Smb2.ST_OBJECT_PATH_NOT_FOUND);
        File dest = res.file;
        try {
            if (res.exists) {
                if (dest.getCanonicalPath().equals(h.file.getCanonicalPath())) {
                    // Case-only rename on a case-insensitive share.
                    h.relPath = rel;
                    Smb2.W w = new Smb2.W(2); w.u16(2);
                    return SmbOps.ok(w.done());
                }
                if (!replace) return SmbOps.error(Smb2.ST_OBJECT_NAME_COLLISION);
                if (dest.isDirectory())
                    return SmbOps.error(Smb2.ST_ACCESS_DENIED);
                if (!dest.delete()) return SmbOps.error(Smb2.ST_ACCESS_DENIED);
            }
            if (h.raf != null) { h.raf.close(); h.raf = null; }
            if (!h.file.renameTo(dest))
                return SmbOps.error(Smb2.ST_ACCESS_DENIED);
            h.file = dest;
            h.relPath = rel;
        } catch (Exception e) {
            return SmbOps.error(Smb2.ST_ACCESS_DENIED);
        }
        Smb2.W w = new Smb2.W(2);
        w.u16(2);
        return SmbOps.ok(w.done());
    }

    // ------------------------------------------------ ioctl
    static SmbOps.Resp ioctl(SmbOps.Req req) {
        byte[] b = req.body;
        if (b.length < 56) return SmbOps.error(Smb2.ST_INVALID_PARAMETER);
        int ctl = Smb2.u32(b, 4);
        SmbState.Handle h = SmbOps.handleFor(req, Smb2.u64(b, 16));
        if (h == null) return SmbOps.error(Smb2.ST_INVALID_HANDLE);
        if (ctl == RpcSrvsvc.FSCTL_PIPE_WAIT && h.pipe)
            return ioctlResponse(req, ctl, h, new byte[0], Smb2.ST_SUCCESS);
        if (ctl != RpcSrvsvc.FSCTL_PIPE_TRANSCEIVE || !h.pipe) {
            // DFS referrals, network-interface query, sparse /
            // zero-data, pipe IOCTL on a disk handle: clean
            // NOT_SUPPORTED lets clients fall back instead of
            // hanging, and lastEvent shows what was asked for.
            SmbState.noteEvent("IOCTL 0x" + Integer.toHexString(ctl)
                    + " not supported (from " + req.remoteIp + ")");
            return SmbOps.error(Smb2.ST_NOT_SUPPORTED);
        }
        int inputOff = Smb2.u32(b, 24), inputCount = Smb2.u32(b, 28);
        int maxOutput = Smb2.u32(b, 44);
        if (inputCount < 0 || inputOff < 0
                || inputOff + inputCount > req.packet.length)
            return SmbOps.error(Smb2.ST_INVALID_PARAMETER);
        RpcSrvsvc.exchange(req.state, h,
                Smb2.slice(req.packet, inputOff, inputCount), req.remoteIp);
        byte[] output = RpcSrvsvc.take(h, Math.max(0, maxOutput));
        // Response longer than MaxOutputResponse: BUFFER_OVERFLOW
        // with the first chunk; the rest stays queued for READ.
        int status = RpcSrvsvc.queued(h) > 0
                ? Smb2.ST_BUFFER_OVERFLOW : Smb2.ST_SUCCESS;
        return ioctlResponse(req, ctl, h, output, status);
    }

    private static SmbOps.Resp ioctlResponse(SmbOps.Req req, int ctl,
                                             SmbState.Handle h,
                                             byte[] output, int status) {
        Smb2.W w = new Smb2.W(48 + output.length);
        w.u16(49).u16(0).u32(ctl);
        w.u64(0x49504324L).u64(h.id); // FileId persistent + volatile
        w.u32(0).u32(0); // InputOffset / InputCount: none returned
        w.u32(output.length > 0 ? Smb2.HEADER + 48 : 0);
        w.u32(output.length);
        w.u32(0).u32(0); // Flags, Reserved2
        w.bytes(output);
        return new SmbOps.Resp(status, w.done());
    }
}
