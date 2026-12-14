package neel.nex.player.modules.smbserver;

import java.io.File;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Live server state shared across connections: sessions, trees,
 *  open handles and byte-range locks. Ids are server-assigned;
 *  handles are bound to (session, tree) so one client can never
 *  use another client's handle id. */
final class SmbState {
    /** Diagnostic for the module UI: the most recent notable
     *  client event (negotiate / auth / tree connect / srvsvc
     *  share enumeration / refusal), human-readable, never
     *  containing credentials. Process-wide static so the UI can
     *  read it without holding the live server instance:
     *  {@code SmbState.lastEvent} + {@code SmbState.lastEventMillis}
     *  (also {@code SmbServerModule.lastClientEvent()}). */
    static volatile String lastEvent = "";
    static volatile long lastEventMillis;

    static void noteEvent(String event) {
        if (event == null || event.isEmpty()) return;
        lastEvent = event;
        lastEventMillis = System.currentTimeMillis();
    }

    final SmbConfig config;
    final AuthLimiter limiter = new AuthLimiter();
    final long startMillis = System.currentTimeMillis();
    final Map<Long, Session> sessions = new ConcurrentHashMap<>();
    final Map<Integer, Tree> trees = new ConcurrentHashMap<>();
    final Map<Long, Handle> handles = new ConcurrentHashMap<>();
    final List<LockRange> locks = new ArrayList<>();
    private final AtomicLong nextSession = new AtomicLong(
            0x1000 + (System.nanoTime() & 0xFFFF));
    private final AtomicLong nextTree = new AtomicLong(1);
    private final AtomicLong nextHandle = new AtomicLong(1);

    SmbState(SmbConfig config) { this.config = config; }

    static final class Session {
        final long id;
        String user = "";
        boolean guest;
        boolean authenticated;
        byte[] signingKey; // null for guest
        // Pending NTLM handshake
        byte[] challenge, type1, type2;
        Session(long id) { this.id = id; }
    }

    static final class Tree {
        final int id;
        final long sessionId;
        final boolean ipc;
        Tree(int id, long sessionId, boolean ipc) {
            this.id = id; this.sessionId = sessionId; this.ipc = ipc;
        }
    }

    static final class Handle {
        final long id;
        final long sessionId;
        final int treeId;
        File file;
        String relPath; // normalized, '/' separated, "" = root
        boolean directory;
        boolean pipe;
        int grantedAccess;
        boolean deleteOnClose;
        long position;
        RandomAccessFile raf;
        // QUERY_DIRECTORY scan state
        List<File> scanEntries;
        String scanPattern;
        int scanIndex;
        // srvsvc named-pipe RPC state (RpcSrvsvc), per handle so
        // concurrent enumeration clients never share a context.
        byte[] rpcIn;              // partial PDU reassembly
        byte[] rpcStub;            // fragmented request stub
        int rpcStubCallId, rpcStubContextId, rpcStubOpnum;
        boolean rpcStubActive;
        java.util.Set<Integer> rpcContexts; // accepted p_cont_ids
        int rpcMaxFrag = 4280;     // client max_recv_frag
        byte[] pipeOut;            // queued response bytes
        int pipeOutPos;            // drain offset into pipeOut
        Handle(long id, long sessionId, int treeId) {
            this.id = id; this.sessionId = sessionId; this.treeId = treeId;
        }
    }

    static final class LockRange {
        long handleId;
        String pathKey;
        long offset, length;
        boolean exclusive;
    }

    Session newSession() {
        Session s = new Session(nextSession.incrementAndGet());
        sessions.put(s.id, s);
        return s;
    }

    Tree newTree(long sessionId, boolean ipc) {
        Tree t = new Tree((int) nextTree.incrementAndGet(), sessionId, ipc);
        trees.put(t.id, t);
        return t;
    }

    Handle newHandle(long sessionId, int treeId) {
        Handle h = new Handle(nextHandle.incrementAndGet(), sessionId, treeId);
        handles.put(h.id, h);
        return h;
    }

    void closeHandle(Handle h) {
        if (h == null) return;
        handles.remove(h.id);
        synchronized (locks) {
            locks.removeIf(l -> l.handleId == h.id);
        }
        if (h.raf != null) {
            try { h.raf.close(); } catch (Exception ignored) {}
            h.raf = null;
        }
        if (h.deleteOnClose && !config.readOnly && h.file != null) {
            // Delete-on-close: files directly, directories only
            // when empty (File.delete semantics give exactly that).
            try { h.file.delete(); } catch (Exception ignored) {}
        }
    }

    void dropTree(int treeId) {
        trees.remove(treeId);
        List<Handle> mine = new ArrayList<>();
        for (Handle h : handles.values())
            if (h.treeId == treeId) mine.add(h);
        for (Handle h : mine) closeHandle(h);
    }

    void dropSession(long sessionId) {
        sessions.remove(sessionId);
        List<Integer> mine = new ArrayList<>();
        for (Tree t : trees.values())
            if (t.sessionId == sessionId) mine.add(t.id);
        for (int id : mine) dropTree(id);
    }

    void closeAll() {
        for (Handle h : new ArrayList<>(handles.values())) closeHandle(h);
        trees.clear();
        sessions.clear();
        synchronized (locks) { locks.clear(); }
    }
}
