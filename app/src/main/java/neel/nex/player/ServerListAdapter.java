package neel.nex.player;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** SMB server rows: a proper server vector icon, the hostname on one line
 *  and the IP on a second line. No text glyphs — a mis-parsed hostname
 *  can never render as a replacement character here, because the name
 *  is sanitized in SmbClient before it reaches this adapter. */
public class ServerListAdapter extends RecyclerView.Adapter<ServerListAdapter.VH> {
    public interface Listener {
        void onClick(SmbClient.SmbServer server);
        /** v12: long-press a server row to forget its saved login. */
        void onLongClick(SmbClient.SmbServer server);
    }

    private final List<SmbClient.SmbServer> servers;
    private final Listener listener;
    /** Hosts with a saved login — shown as "Saved login" on the row. */
    private Set<String> savedHosts = new HashSet<>();

    /** v12: which hosts have a saved login (for the row subtitle). */
    public void setSavedHosts(Set<String> hosts) {
        savedHosts = hosts == null ? new HashSet<String>() : new HashSet<>(hosts);
    }

    public ServerListAdapter(List<SmbClient.SmbServer> servers, Listener listener) {
        this.servers = servers;
        this.listener = listener;
    }

    @NonNull @Override public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_server, parent, false);
        return new VH(v);
    }

    @Override public void onBindViewHolder(@NonNull VH h, int position) {
        final SmbClient.SmbServer s = servers.get(position);
        // Name is already sanitized; if it equals the IP, show the IP once.
        h.name.setText(s.name.equals(s.address) ? s.address : s.name);
        String ipLine = s.name.equals(s.address) ? "SMB server" : s.address;
        if (savedHosts.contains(s.address)) ipLine += "  \u2022  Saved login";
        h.ip.setText(ipLine);
        h.itemView.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { listener.onClick(s); }
        });
        h.itemView.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { listener.onLongClick(s); return true; }
        });
    }

    @Override public int getItemCount() { return servers.size(); }

    static class VH extends RecyclerView.ViewHolder {
        TextView name, ip;
        VH(View v) {
            super(v);
            name = v.findViewById(R.id.serverName);
            ip = v.findViewById(R.id.serverIp);
        }
    }
}
