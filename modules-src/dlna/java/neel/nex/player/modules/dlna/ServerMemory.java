package neel.nex.player.modules.dlna;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import neel.nex.player.modules.host.NexModuleNetworkSource.NetworkRow;

/** The servers this module knows: every one found before (remembered,
 *  so it shows the moment Network opens) and which of them answered
 *  this search. A remembered server that hasn't answered
 *  {@link #NOT_FOUND_MS} after the search started says "Not found"
 *  until it does. Pure; saved as JSON in the module's preferences. */
final class ServerMemory {
    static final long NOT_FOUND_MS = 8_000;
    static final String SUB_FOUND = "DLNA";
    static final String SUB_NOT_FOUND = "DLNA \u00b7 Not found";

    private static final class Server {
        final String id;
        String name, uri;
        long lastSeen;
        Server(String id, String name, String uri, long lastSeen) {
            this.id = id; this.name = name; this.uri = uri; this.lastSeen = lastSeen;
        }
    }

    private final Map<String, Server> servers = new LinkedHashMap<>();
    private final Set<String> foundNow = new HashSet<>();
    private long searchStart = -1;

    /** A server answered (again): remember it, update its name and
     *  address, and count it as found in this search. */
    /** The name shown for a server. Windows calls its media server
     *  "PC: account"; an account that is an email is dropped, so the
     *  address never shows in Network or a title. */
    static String displayName(String name) {
        String n = name == null ? "" : name.trim();
        int colon = n.indexOf(':');
        if (colon >= 0 && n.substring(colon + 1).contains("@")) n = n.substring(0, colon).trim();
        return n.isEmpty() ? "Media server" : n;
    }

    synchronized void found(String id, String name, String uri, long now) {
        if (id == null || id.isEmpty() || uri == null || uri.isEmpty()) return;
        String n = displayName(name);
        Server s = servers.get(id);
        if (s == null) servers.put(id, new Server(id, n, uri, now));
        else { s.name = n; s.uri = uri; s.lastSeen = now; }
        foundNow.add(id);
    }

    /** The server said goodbye: still remembered, no longer found. */
    synchronized void lost(String id) { foundNow.remove(id); }

    /** Forget: gone until it is found again. */
    synchronized void forget(String id) {
        servers.remove(id);
        foundNow.remove(id);
    }

    /** A new search: nothing counts as found until it answers. */
    synchronized void searchStarted(long now) {
        searchStart = now;
        foundNow.clear();
    }

    /** The Network rows now, sorted by name (case ignored). */
    synchronized List<NetworkRow> rows(long now) {
        List<Server> list = new ArrayList<>(servers.values());
        Collections.sort(list, (a, b) -> {
            int c = a.name.toLowerCase(Locale.ROOT).compareTo(b.name.toLowerCase(Locale.ROOT));
            return c != 0 ? c : a.id.compareTo(b.id);
        });
        boolean windowOver = searchStart >= 0 && now - searchStart >= NOT_FOUND_MS;
        List<NetworkRow> out = new ArrayList<>();
        for (Server s : list) {
            boolean missing = windowOver && !foundNow.contains(s.id);
            out.add(new NetworkRow(s.id, s.name, missing ? SUB_NOT_FOUND : SUB_FOUND, s.uri));
        }
        return out;
    }

    /** The name of the server a folder link belongs to (same scheme,
     *  host and port), or null. */
    synchronized String nameFor(String uri) {
        String want = authority(uri);
        if (want == null) return null;
        for (Server s : servers.values()) if (want.equals(authority(s.uri))) return s.name;
        return null;
    }

    private static String authority(String uri) {
        if (uri == null) return null;
        int scheme = uri.indexOf("://");
        if (scheme < 0) return null;
        int end = uri.length();
        for (char c : new char[]{'/', '?', '#'}) {
            int i = uri.indexOf(c, scheme + 3);
            if (i >= 0) end = Math.min(end, i);
        }
        return uri.substring(0, end).toLowerCase(Locale.ROOT);
    }

    synchronized String save() {
        JSONArray a = new JSONArray();
        try {
            for (Server s : servers.values()) {
                JSONObject o = new JSONObject();
                o.put("id", s.id);
                o.put("name", s.name);
                o.put("uri", s.uri);
                o.put("lastSeen", s.lastSeen);
                a.put(o);
            }
        } catch (Exception ignored) {
            // a value JSON can't hold: save what was written
        }
        return a.toString();
    }

    /** Never throws: a missing or damaged save is an empty memory. */
    static ServerMemory load(String json) {
        ServerMemory m = new ServerMemory();
        if (json == null || json.isEmpty()) return m;
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id", ""), uri = o.optString("uri", "");
                if (id.isEmpty() || uri.isEmpty()) continue;
                m.servers.put(id, new Server(id, displayName(o.optString("name", "")), uri,
                        o.optLong("lastSeen", 0)));
            }
        } catch (Exception e) {
            return new ServerMemory();
        }
        return m;
    }
}
