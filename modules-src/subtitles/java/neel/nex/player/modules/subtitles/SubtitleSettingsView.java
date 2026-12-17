package neel.nex.player.modules.subtitles;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import neel.nex.player.modules.host.ModuleHost;

/** Settings page: API key with how-to, optional login, default
 *  language, and the downloaded subtitles with Delete selected /
 *  Clean all. Rebuilds itself after a change. */
final class SubtitleSettingsView {
    static final String HOW_TO =
            "How to get a free API key:\n"
            + "1. Create an account at opensubtitles.com (note: .com)\n"
            + "2. Verify your email and log in\n"
            + "3. Profile \u2192 API consumers \u2192 New Consumer\n"
            + "4. Name it NexPlayer, allow anonymous, save\n"
            + "5. Copy the API key and paste it here\n\n"
            + "Username and password are optional and raise the daily "
            + "download quota. Everything stays on this phone, encrypted.";

    private SubtitleSettingsView() {}

    static View create(Activity a, ModuleHost host, SubtitleSettings settings, SubtitleIndex index) {
        FrameLayout holder = new FrameLayout(a);
        fill(a, host, settings, index, holder);
        return holder;
    }

    private static void fill(Activity a, ModuleHost host, SubtitleSettings settings,
                             SubtitleIndex index, FrameLayout holder) {
        holder.removeAllViews();
        ModuleHost.Palette p = host == null ? null : host.palette(a);
        Runnable refresh = () -> fill(a, host, settings, index, holder);

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = SubtitleDialog.dp(a, 16);
        col.setPadding(pad, pad, pad, pad);
        if (p != null) col.setBackgroundColor(p.background);

        col.addView(styled(a, p, "OpenSubtitles", 18, true));
        col.addView(styled(a, p, HOW_TO, 13, false));
        Button site = new Button(a);
        site.setText("Open opensubtitles.com");
        site.setOnClickListener(v -> {
            try { a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.opensubtitles.com"))); }
            catch (Exception ignored) {}
        });
        col.addView(site);

        EditText key = SubtitleDialog.field(a, "API key (required)", settings.apiKey(), true);
        EditText user = SubtitleDialog.field(a, "Username (optional, raises quota)", settings.username(), false);
        EditText pass = SubtitleDialog.field(a, "Password (optional)", settings.password(), true);
        Spinner lang = SubtitleDialog.languageSpinner(a, settings.language());
        col.addView(styled(a, p, "API key", 13, false));
        col.addView(key);
        col.addView(styled(a, p, "OpenSubtitles account (optional)", 13, false));
        col.addView(user);
        col.addView(pass);
        col.addView(styled(a, p, "Default language", 13, false));
        col.addView(lang);
        Button save = new Button(a);
        save.setText("Save");
        save.setOnClickListener(v -> {
            boolean ok = settings.save(key.getText().toString(), user.getText().toString(),
                    pass.getText().toString(),
                    SubtitleDialog.LANG_CODES[Math.max(0, lang.getSelectedItemPosition())]);
            Toast.makeText(a, ok ? "Saved" : "Could not save securely", Toast.LENGTH_SHORT).show();
            if (ok) refresh.run();
        });
        col.addView(save);

        List<SubtitleIndex.Entry> entries = index.all();
        col.addView(styled(a, p, "Downloaded subtitles: " + entries.size()
                + " (" + (index.totalBytes() / 1024) + " KB)", 16, true));
        if (entries.isEmpty())
            col.addView(styled(a, p, "Nothing downloaded yet. In the player, open Audio & "
                    + "Subtitles and tap Download subtitles.", 13, false));
        List<CheckBox> boxes = new ArrayList<>();
        for (SubtitleIndex.Entry e : entries) {
            CheckBox cb = new CheckBox(a);
            cb.setText(e.language.toUpperCase(Locale.ROOT) + " \u00b7 " + e.fileName
                    + "\n" + e.title + (e.selected ? " \u00b7 in use" : ""));
            if (p != null) cb.setTextColor(p.text);
            cb.setTag(e);
            boxes.add(cb);
            col.addView(cb);
        }
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button deleteSel = new Button(a);
        deleteSel.setText("Delete selected");
        deleteSel.setOnClickListener(v -> {
            List<SubtitleIndex.Entry> victims = new ArrayList<>();
            for (CheckBox cb : boxes) if (cb.isChecked()) victims.add((SubtitleIndex.Entry) cb.getTag());
            if (victims.isEmpty()) {
                Toast.makeText(a, "Tick the subtitles to delete first", Toast.LENGTH_SHORT).show();
                return;
            }
            confirm(a, "Delete " + victims.size() + " downloaded subtitle(s)?", () -> {
                index.delete(victims);
                refresh.run();
            });
        });
        Button cleanAll = new Button(a);
        cleanAll.setText("Clean all");
        cleanAll.setEnabled(!entries.isEmpty());
        cleanAll.setOnClickListener(v -> confirm(a,
                "Delete all " + entries.size() + " downloaded subtitles?", () -> {
                    index.cleanAll(settings.downloadsDir());
                    refresh.run();
                }));
        row.addView(deleteSel);
        row.addView(cleanAll);
        col.addView(row);

        ScrollView scroll = new ScrollView(a);
        scroll.addView(col);
        holder.addView(scroll);
    }

    private static TextView styled(Activity a, ModuleHost.Palette p, String s, float size, boolean head) {
        TextView t = SubtitleDialog.text(a, s, size);
        if (p != null) t.setTextColor(head ? p.text : p.secondary);
        if (head) t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        return t;
    }

    private static void confirm(Activity a, String msg, Runnable yes) {
        new AlertDialog.Builder(a).setMessage(msg)
                .setPositiveButton("Delete", (d, w) -> yes.run())
                .setNegativeButton("Cancel", null).show();
    }
}
