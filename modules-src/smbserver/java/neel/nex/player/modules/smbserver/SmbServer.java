package neel.nex.player.modules.smbserver;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/** SMB2 server socket: binds ONLY the Wi-Fi LAN address given in
 *  the config (never 0.0.0.0, never mobile data), rejects
 *  non-LAN / other-subnet peers before any protocol bytes, caps
 *  concurrent connections, and stops by closing the listener and
 *  every live connection. Port 1445 in production (445 needs
 *  privilege Android apps do not have); tests use an ephemeral
 *  loopback port. */
final class SmbServer {
    private final SmbConfig config;
    private final SmbState state;
    private final Semaphore slots;
    private final Set<SmbConnection> connections = ConcurrentHashMap.newKeySet();
    private ServerSocket listener;
    private ExecutorService pool;
    private Thread acceptThread;
    private volatile boolean running;
    private volatile String lastError = "";

    SmbServer(SmbConfig config) {
        this.config = config;
        this.state = new SmbState(config);
        this.slots = new Semaphore(config.maxConnections);
    }

    synchronized boolean start() {
        if (running) return true;
        try {
            if (config.root == null || !config.root.isDirectory()) {
                lastError = "Shared folder does not exist";
                return false;
            }
            InetAddress bind = InetAddress.getByName(config.bindIp);
            listener = new ServerSocket(config.port, 32, bind);
            pool = Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r, "nex-smb-conn");
                t.setDaemon(true);
                return t;
            });
            running = true;
            lastError = "";
            // If a client tries the default port 445 nothing
            // reaches this server and lastEvent stays on this
            // line with an old timestamp — that absence is the
            // diagnostic for a missing :1445 in the client URL.
            SmbState.noteEvent("Listening on " + config.bindIp + ":"
                    + boundPort() + ", share '" + config.shareName
                    + "' — waiting for a client");
            acceptThread = new Thread(this::acceptLoop, "nex-smb-accept");
            acceptThread.setDaemon(true);
            acceptThread.start();
            return true;
        } catch (Exception e) {
            lastError = e.getMessage() == null ? "Could not start server"
                    : e.getMessage();
            running = false;
            return false;
        }
    }

    private void acceptLoop() {
        while (running) {
            Socket socket;
            try {
                socket = listener.accept();
            } catch (Exception e) {
                break; // listener closed by stop()
            }
            String remote = socket.getInetAddress() == null ? ""
                    : socket.getInetAddress().getHostAddress();
            if (!config.remoteAllowed(remote) || !slots.tryAcquire()) {
                try { socket.close(); } catch (Exception ignored) {}
                continue;
            }
            SmbConnection conn = new SmbConnection(state, socket);
            connections.add(conn);
            pool.execute(() -> {
                try { conn.run(); }
                finally {
                    connections.remove(conn);
                    slots.release();
                }
            });
        }
    }

    synchronized void stop() {
        running = false;
        if (listener != null) {
            try { listener.close(); } catch (Exception ignored) {}
            listener = null;
        }
        for (SmbConnection c : connections) c.close();
        connections.clear();
        if (pool != null) { pool.shutdownNow(); pool = null; }
        state.closeAll();
    }

    boolean isRunning() { return running; }
    String lastError() { return lastError; }
    int boundPort() {
        return listener != null ? listener.getLocalPort() : config.port;
    }
    int connectionCount() { return connections.size(); }
    SmbConfig config() { return config; }
}
