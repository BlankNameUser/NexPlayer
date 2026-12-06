package neel.nex.player;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

/** Tiny single-text-row adapter (SMB server / share lists, favourites). */
public class SimpleListAdapter extends RecyclerView.Adapter<SimpleListAdapter.VH> {
    public interface Listener { void onClick(String row); }

    private final List<String> rows;
    private final Listener listener;

    public SimpleListAdapter(List<String> rows, Listener listener) {
        this.rows = rows;
        this.listener = listener;
    }

    @NonNull @Override public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(android.R.layout.simple_list_item_1, parent, false);
        return new VH(v);
    }

    @Override public void onBindViewHolder(@NonNull VH h, int position) {
        final String row = rows.get(position);
        h.text.setText(row);
        h.text.setTextSize(16);
        h.text.setPadding(16, 28, 16, 28);
        h.itemView.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { listener.onClick(row); }
        });
    }

    @Override public int getItemCount() { return rows.size(); }

    static class VH extends RecyclerView.ViewHolder {
        TextView text;
        VH(View v) {
            super(v);
            text = v.findViewById(android.R.id.text1);
        }
    }
}
