package neel.nex.player.modules.vault;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;

/** Loopback-only streaming decrypt server for vault playback.
 *  Random 128-bit token in the path, binds 127.0.0.1 on an
 *  ephemeral port, HTTP Range support so libVLC can seek.
 *  One file per server instance; stop() on player exit/lock. */
final class VaultServer {
    private final File blob;
    private final String token;
    private ServerSocket server;
    private Thread thread;
    private volatile boolean running;

    VaultServer(File blob) {
        this.blob = blob;
        byte[] t = new byte[16];
        new SecureRandom().nextBytes(t);
        StringBuilder sb = new StringBuilder();
        for (byte b : t) sb.append(String.format(Locale.US, "%02x", b));
        token = sb.toString();
    }

    String start() throws Exception {
        VaultCrypto.Header h = VaultCrypto.readHeader(blob);
        server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        running = true;
        thread = new Thread(() -> loop(h), "nex-vault-server");
        thread.setDaemon(true);
        thread.start();
        return "http://127.0.0.1:" + server.getLocalPort() + "/" + token;
    }

    void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (Exception ignored) {}
    }

    private void loop(VaultCrypto.Header h) {
        while (running) {
            try {
                Socket s = server.accept();
                Thread t = new Thread(() -> handle(s, h), "nex-vault-conn");
                t.setDaemon(true); t.start();
            } catch (Exception e) {
                if (!running) return;
            }
        }
    }

    private void handle(Socket s, VaultCrypto.Header h) {
        try (Socket sock = s) {
            sock.setSoTimeout(30000);
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(sock.getInputStream(), StandardCharsets.US_ASCII));
            String line = r.readLine();
            if (line == null || !line.contains("/" + token)) { reply(sock, 403, "Forbidden"); return; }
            long start = 0, end = h.plainSize - 1;
            boolean range = false;
            String hdr;
            while ((hdr = r.readLine()) != null && !hdr.isEmpty()) {
                if (hdr.toLowerCase(Locale.US).startsWith("range:")) {
                    range = true;
                    String v = hdr.substring(6).trim();
                    if (v.startsWith("bytes=")) v = v.substring(6);
                    int dash = v.indexOf('-');
                    if (dash >= 0) {
                        String a = v.substring(0, dash).trim(), b = v.substring(dash + 1).trim();
                        if (!a.isEmpty()) start = Long.parseLong(a);
                        if (!b.isEmpty()) end = Long.parseLong(b);
                        if (a.isEmpty() && !b.isEmpty()) { // suffix range
                            long n = Long.parseLong(b);
                            start = Math.max(0, h.plainSize - n); end = h.plainSize - 1;
                        }
                    }
                }
            }
            if (h.plainSize == 0) { reply(sock, 200, ""); return; }
            if (start < 0 || start >= h.plainSize) { reply(sock, 416, "Range Not Satisfiable"); return; }
            end = Math.min(end, h.plainSize - 1);
            long len = end - start + 1;
            OutputStream out = sock.getOutputStream();
            String head = "HTTP/1.1 " + (range ? "206 Partial Content" : "200 OK") + "\r\n"
                    + "Content-Type: application/octet-stream\r\n"
                    + "Accept-Ranges: bytes\r\n"
                    + "Content-Length: " + len + "\r\n"
                    + (range ? "Content-Range: bytes " + start + "-" + end + "/" + h.plainSize + "\r\n" : "")
                    + "Connection: close\r\n\r\n";
            out.write(head.getBytes(StandardCharsets.US_ASCII));
            VaultCrypto.decryptRange(blob, h, start, len, out);
            out.flush();
        } catch (Exception ignored) {
            // Client seek/close mid-stream is normal for libVLC.
        }
    }

    private void reply(Socket s, int code, String msg) {
        try {
            OutputStream out = s.getOutputStream();
            out.write(("HTTP/1.1 " + code + " " + msg + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            out.flush();
        } catch (Exception ignored) {}
    }
}
