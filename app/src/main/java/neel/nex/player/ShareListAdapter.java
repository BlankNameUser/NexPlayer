package neel.nex.player;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

/** SMB share rows (v7): proper rows — folder icon tile + share name +
 *  "SMB share" subtitle — in the same item_server.xml style as the
 *  server list. v6 showed shares with SimpleListAdapter = bare text
 *  lines, so a list of probe-fabricated names looked like a real share
 *  list and gave no visual cue which rows were real. Tapping a row
 *  opens the share exactly as before. */
public class ShareListAdapter extends RecyclerView.Adapter<ShareListAdapter.VH> {
    public interface Listener { void onClick(String share); }

    private final List<String> shares;
    private final Listener listener;

    public ShareListAdapter(List<String> shares, Listener listener) {
        this.shares = shares;
        this.listener = listener;
    }

    @NonNull @Override public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_server, parent, false);
        return new VH(v);
    }

    @Override public void onBindViewHolder(@NonNull VH h, int position) {
        final String share = shares.get(position);
        h.icon.setImageResource(R.drawable.ic_folder);
        h.name.setText(share);
        h.ip.setText("SMB share");
        h.itemView.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { listener.onClick(share); }
        });
    }

    @Override public int getItemCount() { return shares.size(); }

    static class VH extends RecyclerView.ViewHolder {
        ImageView icon;
        TextView name, ip;
        VH(View v) {
            super(v);
            icon = v.findViewById(R.id.serverIcon);
            name = v.findViewById(R.id.serverName);
            ip = v.findViewById(R.id.serverIp);
        }
    }
}
