package neel.nex.player.modules.smbserver;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.Locale;

/** LAN discovery, best effort and honest about limits:
 *  - mDNS/Bonjour "_smb._tcp" on port 1445 via the system
 *    NsdManager daemon (no multicast-lock permission needed for
 *    registration). macOS Finder and Linux (Avahi/GVfs) can
 *    discover the share this way; Windows Explorer network
 *    discovery does not use mDNS.
 *  - NetBIOS name service (UDP 137): binding a privileged port
 *    normally fails for an Android app, so this is attempted,
 *    reported in the UI, and never claimed when it fails. A
 *    registration announcement is also broadcast from an
 *    ephemeral port. Even with NetBIOS names, Windows still
 *    connects to port 445 by default — see the address card. */
final class Discovery {
    private final Context app;
    private NsdManager nsd;
    private NsdManager.RegistrationListener listener;
    private DatagramSocket nbSocket;
    private Thread nbThread;
    private volatile boolean running;
    volatile String mdnsStatus = "mDNS: off";
    volatile String netbiosStatus = "NetBIOS: off";

    Discovery(Context context) {
        this.app = context.getApplicationContext();
    }

    void start(String shareName, String bindIp, int prefixLength, int port) {
        stop();
        running = true;
        startMdns(shareName, port);
        startNetbios(bindIp, prefixLength);
    }

    void stop() {
        running = false;
        if (nsd != null && listener != null) {
            try { nsd.unregisterService(listener); } catch (Exception ignored) {}
        }
        listener = null;
        if (nbSocket != null) {
            try { nbSocket.close(); } catch (Exception ignored) {}
            nbSocket = null;
        }
        mdnsStatus = "mDNS: off";
        netbiosStatus = "NetBIOS: off";
    }

    private void startMdns(String shareName, int port) {
        try {
            nsd = (NsdManager) app.getSystemService(Context.NSD_SERVICE);
            if (nsd == null) {
                mdnsStatus = "mDNS: unavailable on this device";
                return;
            }
            NsdServiceInfo info = new NsdServiceInfo();
            info.setServiceName("NexPlayer SMB");
            info.setServiceType("_smb._tcp");
            info.setPort(port);
            try { info.setAttribute("share", shareName); }
            catch (Exception ignored) {}
            listener = new NsdManager.RegistrationListener() {
                @Override public void onServiceRegistered(NsdServiceInfo i) {
                    mdnsStatus = "mDNS: advertising _smb._tcp port " + port
                            + " (Finder / Linux can discover it)";
                }
                @Override public void onRegistrationFailed(NsdServiceInfo i, int e) {
                    mdnsStatus = "mDNS: registration failed (code " + e + ")";
                }
                @Override public void onServiceUnregistered(NsdServiceInfo i) {}
                @Override public void onUnregistrationFailed(NsdServiceInfo i, int e) {}
            };
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener);
            mdnsStatus = "mDNS: registering _smb._tcp port " + port + "…";
        } catch (Exception e) {
            mdnsStatus = "mDNS: failed (" + e.getMessage() + ")";
        }
    }

    private void startNetbios(String bindIp, int prefixLength) {
        announceNetbios(bindIp, prefixLength);
        try {
            nbSocket = new DatagramSocket(137, InetAddress.getByName(bindIp));
            netbiosStatus = "NetBIOS: answering name queries on UDP 137";
            nbThread = new Thread(() -> nbLoop(bindIp), "nex-smb-netbios");
            nbThread.setDaemon(true);
            nbThread.start();
        } catch (Exception e) {
            nbSocket = null;
            netbiosStatus = "NetBIOS: UDP 137 is privileged and could not be "
                    + "bound (" + e.getMessage() + ") — name discovery "
                    + "unavailable, direct address still works";
        }
    }

    /** Broadcast a NetBIOS name registration for NEXPLAYER from
     *  an ephemeral port (binding 137 is the privileged part;
     *  sending to it is not). Best effort only. */
    private void announceNetbios(String bindIp, int prefixLength) {
        new Thread(() -> {
            try (DatagramSocket s = new DatagramSocket()) {
                s.setBroadcast(true);
                byte[] packet = nbRegistration(bindIp);
                String broadcast = broadcastOf(bindIp, prefixLength);
                s.send(new DatagramPacket(packet, packet.length,
                        InetAddress.getByName(broadcast), 137));
            } catch (Exception ignored) {}
        }, "nex-smb-nb-announce").start();
    }

    static String broadcastOf(String ip, int prefixLength) {
        long v = SmbConfig.ipv4(ip);
        if (v < 0) return "255.255.255.255";
        int prefix = prefixLength >= 8 && prefixLength <= 32 ? prefixLength : 24;
        long mask = (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
        long b = (v & mask) | (~mask & 0xFFFFFFFFL);
        return ((b >> 24) & 0xFF) + "." + ((b >> 16) & 0xFF) + "."
                + ((b >> 8) & 0xFF) + "." + (b & 0xFF);
    }

    private void nbLoop(String bindIp) {
        byte[] buf = new byte[512];
        while (running && nbSocket != null && !nbSocket.isClosed()) {
            try {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                nbSocket.receive(p);
                byte[] response = nbResponse(buf, p.getLength(), bindIp);
                if (response != null) {
                    nbSocket.send(new DatagramPacket(response, response.length,
                            p.getAddress(), p.getPort()));
                }
            } catch (Exception e) {
                break;
            }
        }
    }

    // ------------------------------------------------ NBNS wire
    static byte[] encodeNbName(String name) {
        String padded = (name.toUpperCase(Locale.US) + "                ")
                .substring(0, 15) + "\u0020"; // suffix 0x20: file server
        byte[] out = new byte[34];
        out[0] = 32;
        for (int i = 0; i < 16; i++) {
            int c = padded.charAt(i);
            out[1 + i * 2] = (byte) ('A' + (c >> 4));
            out[2 + i * 2] = (byte) ('A' + (c & 0x0F));
        }
        out[33] = 0;
        return out;
    }

    static String decodeNbName(byte[] b, int off) {
        if (off + 34 > b.length || b[off] != 32) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 15; i++) {
            int hi = b[off + 1 + i * 2] - 'A';
            int lo = b[off + 2 + i * 2] - 'A';
            if (hi < 0 || hi > 15 || lo < 0 || lo > 15) return "";
            sb.append((char) ((hi << 4) | lo));
        }
        return sb.toString().trim();
    }

    private byte[] nbRegistration(String bindIp) {
        Smb2.W w = new Smb2.W(64);
        w.u8(0x4E).u8(0x58); // transaction id "NX"
        w.u8(0x29).u8(0x10); // registration, broadcast, recursion desired
        w.u8(0).u8(1);       // QDCOUNT
        w.u8(0).u8(0); w.u8(0).u8(0); w.u8(0).u8(1); // AN/NS/AR
        w.bytes(encodeNbName("NEXPLAYER"));
        w.u8(0).u8(0x20).u8(0).u8(1); // NB, IN
        w.bytes(encodeNbName("NEXPLAYER"));
        w.u8(0).u8(0x20).u8(0).u8(1);
        w.u8(0).u8(3).u8(0xF4).u8(0x80); // TTL
        w.u8(0).u8(6);       // RDLENGTH
        w.u8(0).u8(0);       // name flags: unique, B-node
        long ip = SmbConfig.ipv4(bindIp);
        w.u8((int) (ip >> 24)).u8((int) (ip >> 16))
                .u8((int) (ip >> 8)).u8((int) ip);
        return w.done();
    }

    private byte[] nbResponse(byte[] query, int len, String bindIp) {
        if (len < 50) return null;
        int flags = ((query[2] & 0xFF) << 8) | (query[3] & 0xFF);
        if ((flags & 0x8000) != 0) return null; // not a query
        String name = decodeNbName(query, 12);
        if (!name.equalsIgnoreCase("NEXPLAYER")) return null;
        Smb2.W w = new Smb2.W(64);
        w.u8(query[0]).u8(query[1]); // transaction id
        w.u8(0x85).u8(0x00);         // response, authoritative
        w.u8(0).u8(0);               // QDCOUNT
        w.u8(0).u8(1);               // ANCOUNT
        w.u8(0).u8(0); w.u8(0).u8(0);
        w.bytes(encodeNbName("NEXPLAYER"));
        w.u8(0).u8(0x20).u8(0).u8(1);
        w.u8(0).u8(0).u8(0x0E).u8(0x10); // TTL 3600
        w.u8(0).u8(6);
        w.u8(0).u8(0);
        long ip = SmbConfig.ipv4(bindIp);
        w.u8((int) (ip >> 24)).u8((int) (ip >> 16))
                .u8((int) (ip >> 8)).u8((int) ip);
        return w.done();
    }
}
