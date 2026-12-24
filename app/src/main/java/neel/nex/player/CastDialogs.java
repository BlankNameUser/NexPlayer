package neel.nex.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

import neel.nex.player.modules.host.ModuleHost;

/** The Displays dialog (host 5.4.13, VLC-style; moved from the Cast module, which now only enables): tap the Home
 *  cast icon, pick a TV from the renderer list (connected
 *  one carries a check), DISCONNECT when a TV is
 *  connected. Picking dismisses the dialog and toasts
 *  Connected to renderer '<name>', exactly as VLC's
 *  RenderersDialog.connect; then play any file normally
 *  and it casts. Single-instance,
 *  transparent window background set before show, heading
 *  and close inside the one rounded tree, uiListener
 *  cleared only by its owner (ghost fixes). */
final class CastDialogs {
    private CastDialogs() {}

    private static AlertDialog displaysDialog;

    private static ModuleHost.Palette palette(Activity a, ModuleHost host) {
        return CastUi.orDefault(host == null ? null : host.palette(a));
    }

    static boolean displays(Activity a, ModuleHost host,
            CastHostState mod, Runnable onDismiss) {
        if (a == null || a.isFinishing()
                || (displaysDialog != null
                        && displaysDialog.isShowing()))
            return false; // single-instance
        ModuleHost.Palette p = palette(a, host);
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = CastUi.dp(a, 20);
        col.setPadding(pad, CastUi.dp(a, 14), pad, CastUi.dp(a, 14));
        col.setBackground(CastUi.shape(p.background,
                CastUi.dp(a, 20), 0, 0));

        LinearLayout header = new LinearLayout(a);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(CastUi.text(a, "Displays", 18, p.text, true),
                CastUi.weight());
        TextView close = CastUi.text(a, "\u2715", 16, p.secondary,
                false);
        close.setPadding(CastUi.dp(a, 12), CastUi.dp(a, 4),
                CastUi.dp(a, 2), CastUi.dp(a, 4));
        header.addView(close);
        col.addView(header, CastUi.full());

        TextView hint = CastUi.text(a,
                "Pick a TV, then play a file normally (or use "
                        + "Send to TV) — it plays on the TV "
                        + "instead of this phone.",
                13, p.secondary, false);
        hint.setPadding(0, CastUi.dp(a, 4), 0, CastUi.dp(a, 6));
        col.addView(hint, CastUi.full());

        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        col.addView(list, CastUi.full());

        // DISCONNECT, VLC's word and place: below the list,
        // only while a TV is selected/connected.
        // Open controller: back to the live cast screen
        // without reloading the file (Neel, 24 Dec).
        TextView controller = CastUi.primary(a, p,
                "Open controller");
        LinearLayout.LayoutParams clp = CastUi.full();
        clp.topMargin = CastUi.dp(a, 14);
        controller.setLayoutParams(clp);
        col.addView(controller);
        TextView disconnect = CastUi.primary(a, p, "DISCONNECT");
        LinearLayout.LayoutParams dlp = CastUi.full();
        dlp.topMargin = CastUi.dp(a, 14);
        disconnect.setLayoutParams(dlp);
        col.addView(disconnect);

        AlertDialog dialog = new AlertDialog.Builder(a)
                .setView(col)
                .create();
        displaysDialog = dialog;
        close.setOnClickListener(v -> dialog.dismiss());
        disconnect.setOnClickListener(v -> {
            mod.stopCast();
            dialog.dismiss();
        });
        controller.setOnClickListener(v -> {
            dialog.dismiss();
            android.content.Intent i = new android.content.Intent(
                    a, PlayerActivity.class);
            i.setFlags(android.content.Intent
                    .FLAG_ACTIVITY_SINGLE_TOP
                    | android.content.Intent
                            .FLAG_ACTIVITY_CLEAR_TOP);
            i.putExtra(PlayerActivity.EXTRA_CAST_REOPEN, true);
            i.putExtra(PlayerActivity.EXTRA_URI, CastNotify.uri);
            i.putExtra(PlayerActivity.EXTRA_TITLE,
                    CastNotify.title);
            try { a.startActivity(i); }
            catch (Exception ignored) {}
        });

        String[] lastKey = {"\0"};
        Runnable fill = () -> {
            List<ModuleHost.CastDevice> devices = mod.deviceList();
            boolean searching = mod.searching();
            StringBuilder key = new StringBuilder();
            for (ModuleHost.CastDevice d : devices)
                key.append(d.id).append('|').append(d.name)
                        .append('|').append(CastUtil.nz(d.type))
                        .append(';');
            key.append('#').append(searching);
            key.append('#').append(mod.selected == null
                    ? "" : mod.selected.id);
            key.append('#').append(mod.playerState());
            key.append('#').append(mod.selecting);
            key.append('#').append(mod.hasSession());
            if (key.toString().equals(lastKey[0])) return;
            lastKey[0] = key.toString();
            disconnect.setVisibility(mod.hasSession()
                    ? View.VISIBLE : View.GONE);
            boolean casting = mod.hasSession()
                    && !CastNotify.uri.isEmpty()
                    && ("playing".equals(mod.playerState())
                        || "paused".equals(mod.playerState())
                        || "buffering".equals(mod.playerState())
                        || "loading".equals(mod.playerState()));
            controller.setVisibility(casting
                    ? View.VISIBLE : View.GONE);
            list.removeAllViews();
            if (devices.isEmpty()) {
                TextView empty = CastUi.text(a, searching
                        ? "Searching for TVs on this Wi-Fi…"
                        : CastUtil.NO_DEVICE_GUIDE,
                        14, p.secondary, false);
                empty.setPadding(0, CastUi.dp(a, 8), 0, CastUi.dp(a, 12));
                list.addView(empty);
                list.addView(CastUi.hairline(a, p));
            }
            for (ModuleHost.CastDevice d : devices) {
                boolean isSelected = mod.selected != null
                        && mod.selected.id.equals(d.id)
                        && (mod.selecting
                                || CastUtil.isSelectedPlus(
                                        mod.playerState()));
                TextView trailing = CastUi.text(a,
                        isSelected ? "\u2713" : CastUi.chevron(), 18,
                        isSelected ? p.text : p.secondary,
                        isSelected);
                String type = CastUtil.nz(d.type).isEmpty()
                        ? "Chromecast" : d.type;
                String subtitle = isSelected
                        ? type + " \u00b7 " + stateWord(mod)
                        : type;
                LinearLayout row = CastUi.row(a, p, list, d.name,
                        subtitle, trailing);
                row.setClickable(true);
                // VLC connect(): renderer.value = item,
                // dismissAllowingStateLoss(), snacker.
                row.setOnClickListener(v -> {
                    mod.pickDevice(a, d);
                    dialog.dismiss();
                });
                list.addView(CastUi.hairline(a, p));
            }
            LinearLayout search = CastUi.row(a, p, list,
                    searching ? "Searching…" : "Search again", null, null);
            search.setClickable(true);
            search.setOnClickListener(v -> mod.discover(a));
        };
        fill.run();
        mod.setUiListener(fill);
        dialog.setOnDismissListener(d -> {
            if (displaysDialog == dialog) displaysDialog = null;
            mod.clearUiListener(fill); // only our own
            if (onDismiss != null) onDismiss.run();
        });
        // Transparent window bg + no animation BEFORE show:
        // the default dialog background flashed as a ghost
        // rectangle behind the rounded content.
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().setWindowAnimations(0);
        }
        dialog.show();
        return true;
    }

    private static String stateWord(CastHostState mod) {
        if (mod.selecting
                && !CastUtil.isSelectedPlus(mod.playerState()))
            return "Connecting…";
        switch (mod.playerState()) {
            case "loading": return "Connecting…";
            case "buffering": return "Buffering…";
            case "playing": return "Playing";
            case "paused": return "Paused";
            case "ended": return "Finished";
            case "error": return "Error";
            case "device-lost": return "Disconnected";
            default: return "Connected";
        }
    }
}
