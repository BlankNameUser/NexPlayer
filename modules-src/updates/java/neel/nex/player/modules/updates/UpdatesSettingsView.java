package neel.nex.player.modules.updates;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import neel.nex.player.modules.host.ModuleHost;

/** Settings page (under the feature switches): how it works, and
 *  Delete downloaded update. */
final class UpdatesSettingsView {
    private UpdatesSettingsView() {}

    static final String HOW =
            "Once a day, the first time you open NexPlayer, this module asks GitHub "
            + "whether a newer NexPlayer is out. If one is, a red dot appears on the "
            + "Modules tab. Open this module to read what's new, download it and install. "
            + "Nothing downloads or installs without your tap, and only an update "
            + "signed with NexPlayer's own key can be installed.";

    static View create(final Activity a, ModuleHost host) {
        ModuleHost.Palette p = UpdatesUi.orDefault(host == null ? null : host.palette(a));
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = UpdatesScreen.dp(a, 16);
        col.setPadding(pad, pad, pad, pad);
        TextView how = UpdatesUi.text(a, HOW, 13, p.secondary, false);
        how.setLineSpacing(0, 1.3f);
        col.addView(how);
        TextView del = UpdatesUi.soft(a, p, "Delete downloaded update");
        del.setOnClickListener(v -> new AlertDialog.Builder(a)
                .setMessage("Delete the downloaded update file?")
                .setPositiveButton("Delete", (d, w) -> {
                    if (UpdateDownloader.STATE.running) {
                        Toast.makeText(a, "Wait for the download to finish", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    UpdateDownloader.clear(a);
                    Toast.makeText(a, "Deleted", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show());
        col.addView(del);
        return col;
    }
}
