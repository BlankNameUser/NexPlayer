package neel.nex.player;

import android.app.Activity;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import neel.nex.player.modules.host.NxPackage;

/** Module detail page (5.3.1): tile, name, origin/version line,
 *  one primary Open button, description, the module's real
 *  feature switches (and its settings page, if any), then
 *  Delete module in red — inside the module, never on the list.
 *  Theme tokens only, same spacing/type scale as the list rows.
 *  No disable-module mechanism exists in the host, so none is
 *  shown; no invented toggles for core module behaviour. */
final class ModuleDetailView {
    interface Actions {
        void open(ModuleLoader.Loaded l);
        void delete(ModuleLoader.Loaded l);
        void back();
    }

    private ModuleDetailView() {}

    private static int dp(Activity a, float v) {
        return (int) ModuleRowView.dp(a, v);
    }

    private static View divider(Activity a, int topDp) {
        View v = new View(a);
        v.setBackgroundColor(Themes.color(a, R.attr.nexDivider));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Math.max(1, dp(a, 1)));
        lp.topMargin = dp(a, topDp);
        v.setLayoutParams(lp);
        return v;
    }

    static View build(Activity a, ModuleLoader.Loaded l, Actions actions) {
        int text = Themes.color(a, R.attr.nexText);
        int text2 = Themes.color(a, R.attr.nexText2);

        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, dp(a, 8), 0, dp(a, 16));

        TextView back = new TextView(a);
        back.setText("‹  Modules");
        back.setTextSize(15);
        back.setTextColor(Themes.color(a, R.attr.nexAccentInk));
        back.setPadding(0, dp(a, 8), dp(a, 16), dp(a, 8));
        back.setClickable(true);
        back.setFocusable(true);
        back.setContentDescription("Back to modules");
        back.setOnClickListener(v -> actions.back());
        root.addView(back);

        LinearLayout header = new LinearLayout(a);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(a, 8);
        header.setLayoutParams(hlp);
        header.addView(ModuleRowView.tile(a, l, 56));
        LinearLayout titles = new LinearLayout(a);
        titles.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = dp(a, 14);
        titles.setLayoutParams(tp);
        TextView name = new TextView(a);
        name.setText(l.manifest.name);
        name.setTextSize(20);
        name.setTextColor(text);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        titles.addView(name);
        TextView meta = new TextView(a);
        meta.setText(l.official
                ? "NexPlayer · Official\nVersion " + l.manifest.version
                : l.manifest.author + " · Community\nVersion "
                        + l.manifest.version);
        meta.setTextSize(13);
        meta.setTextColor(text2);
        meta.setLineSpacing(0, 1.2f);
        titles.addView(meta);
        header.addView(titles);
        root.addView(header);

        if (!l.official) {
            TextView warn = new TextView(a);
            warn.setText("Community module — not verified by NexPlayer. "
                    + "It runs code inside NexPlayer.");
            warn.setTextSize(13);
            warn.setTextColor(text2);
            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            wlp.topMargin = dp(a, 14);
            warn.setLayoutParams(wlp);
            root.addView(warn);
        }

        TextView open = new TextView(a);
        open.setText("Open " + l.manifest.name);
        open.setTextSize(16);
        open.setTypeface(Typeface.DEFAULT_BOLD);
        open.setTextColor(Themes.color(a, R.attr.nexOnAccent));
        open.setGravity(Gravity.CENTER);
        open.setBackgroundResource(R.drawable.btn_primary);
        open.setClickable(true);
        open.setFocusable(true);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(a, 52));
        olp.topMargin = dp(a, 20);
        open.setLayoutParams(olp);
        open.setOnClickListener(v -> actions.open(l));
        root.addView(open);

        if (!l.manifest.description.isEmpty()) {
            TextView desc = new TextView(a);
            desc.setText(l.manifest.description);
            desc.setTextSize(15);
            desc.setTextColor(text);
            desc.setLineSpacing(0, 1.25f);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            dlp.topMargin = dp(a, 20);
            desc.setLayoutParams(dlp);
            root.addView(desc);
        }

        boolean hasFeatures = !l.manifest.features.isEmpty();
        boolean hasSettings = l.module
                instanceof neel.nex.player.modules.host.NexModuleSettings;
        if (hasFeatures || hasSettings) {
            root.addView(divider(a, 24));
            TextView label = new TextView(a);
            label.setText(hasSettings && !hasFeatures ? "SETTINGS" : "FEATURES");
            label.setTextSize(12);
            label.setTypeface(Typeface.DEFAULT_BOLD);
            label.setTextColor(text2);
            label.setLetterSpacing(0.08f);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            llp.topMargin = dp(a, 16);
            llp.bottomMargin = dp(a, 4);
            label.setLayoutParams(llp);
            root.addView(label);
            for (NxPackage.Feature f : l.manifest.features) {
                View row = a.getLayoutInflater().inflate(
                        R.layout.item_setting_row, root, false);
                row.setPadding(0, dp(a, 6), 0, dp(a, 6));
                final String id = f.id;
                SettingsActivity.switchRow(row, f.name,
                        ModuleFeatureStore.enabled(a, l.manifest.id, id),
                        on -> ModuleFeatureStore.set(a, l, id, on));
                root.addView(row);
            }
            if (hasSettings) {
                try {
                    View page = ((neel.nex.player.modules.host.NexModuleSettings)
                            l.module).createSettings(a);
                    if (page != null) {
                        if (page.getParent() instanceof android.view.ViewGroup)
                            ((android.view.ViewGroup) page.getParent())
                                    .removeView(page);
                        root.addView(page);
                    }
                } catch (Throwable t) {
                    android.util.Log.w("NexModules",
                            "settings page failed in " + l.manifest.id, t);
                }
            }
        }

        root.addView(divider(a, 24));
        TextView delete = new TextView(a);
        delete.setText("Delete module");
        delete.setTextSize(16);
        delete.setTextColor(a.getColor(R.color.nex_red));
        delete.setPadding(0, dp(a, 16), dp(a, 16), dp(a, 16));
        delete.setClickable(true);
        delete.setFocusable(true);
        delete.setContentDescription("Delete " + l.manifest.name + " module");
        delete.setOnClickListener(v -> actions.delete(l));
        root.addView(delete);
        return root;
    }
}
