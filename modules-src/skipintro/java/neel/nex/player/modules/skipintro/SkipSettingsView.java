package neel.nex.player.modules.skipintro;

import android.app.Activity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import neel.nex.player.modules.host.ModuleHost;

/** Settings page (under the feature switches): how it works and the
 *  known limit. */
final class SkipSettingsView {
    private SkipSettingsView() {}

    static View create(Activity a, ModuleHost host) {
        ModuleHost.Palette p = SkipUi.orDefault(host == null ? null : host.palette(a));
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = SkipUi.dp(a, 16);
        col.setPadding(pad, pad, pad, pad);
        TextView t = SkipUi.text(a, SkipScreen.HOW + "\n\n" + SkipScreen.LIMIT, 13,
                p.secondary, false);
        t.setLineSpacing(0, 1.3f);
        col.addView(t);
        return col;
    }
}
