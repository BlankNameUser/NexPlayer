package neel.nex.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.text.InputType;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;

/** Subtitle Downloader UI: player Download-subtitles dialog
 *  (VLC-style language/search/results) and Modules management
 *  (API key + how-to, downloaded list, clean). Coral Dimm via
 *  theme attrs where the host screen provides them. */
final class SubtitleModuleDialog {
    static final String[] LANG_CODES = {"en", "bn", "hi", "ja", "es", "fr", "de", "ar", "pt", "ru"};
    static final String[] LANG_NAMES = {"English", "Bangla", "Hindi", "Japanese", "Spanish",
            "French", "German", "Arabic", "Portuguese", "Russian"};
    static final String HOW_TO =
            "How to get a free API key:\n"
            + "1. Create an account at opensubtitles.com (note: .com)\n"
            + "2. Verify your email and log in\n"
            + "3. Profile → API consumers → New Consumer\n"
            + "4. Name it NexPlayer, allow anonymous, save\n"
            + "5. Copy the API key and paste it here\n\n"
            + "Username/password are optional and raise the daily "
            + "download quota. Your key stays on this phone, encrypted.";

    interface OnDownloaded { void apply(File subtitle, String language); }

    private SubtitleModuleDialog() {}

    private static int dp(Activity a, int v) {
        return (int) (v * a.getResources().getDisplayMetrics().density);
    }

    private static TextView text(Activity a, String s, float size) {
        TextView t = new TextView(a);
        t.setText(s); t.setTextSize(size);
        t.setPadding(dp(a, 4), dp(a, 6), dp(a, 4), dp(a, 6));
        return t;
    }

    private static EditText field(Activity a, String hint, String value, boolean secret) {
        EditText e = new EditText(a);
        e.setHint(hint); e.setText(value); e.setSingleLine(true);
        if (secret) e.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return e;
    }

    private static Spinner languageSpinner(Activity a, String current) {
        Spinner s = new Spinner(a);
        s.setAdapter(new ArrayAdapter<>(a,
                android.R.layout.simple_spinner_dropdown_item, LANG_NAMES));
        for (int i = 0; i < LANG_CODES.length; i++)
            if (LANG_CODES[i].equals(current)) s.setSelection(i);
        return s;
    }

    /** Player dialog. pathKey/folder/title describe the video;
     *  localFile may be null (SMB: query search only). */
    static void showPlayerDialog(Activity a, String pathKey, String folder,
                                 String title, File localFile, OnDownloaded cb) {
        SubtitleModuleStore store = new SubtitleModuleStore(a);
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(a, 20), dp(a, 8), dp(a, 20), dp(a, 8));

        if (store.apiKey().isEmpty()) {
            root.addView(text(a, "No OpenSubtitles API key saved yet.\n\n" + HOW_TO, 14));
            EditText key = field(a, "Paste API key", "", true);
            root.addView(key);
            AlertDialog d = new AlertDialog.Builder(a)
                    .setTitle("Download subtitles").setView(root)
                    .setPositiveButton("Save key", (di, w) -> {
                        if (store.saveSettings(key.getText().toString(), store.username(),
                                store.password(), store.language()))
                            showPlayerDialog(a, pathKey, folder, title, localFile, cb);
                        else toast(a, "Could not store the key securely");
                    })
                    .setNegativeButton("Cancel", null).create();
            d.show();
            return;
        }

        EditText query = field(a, "Search title",
                SubtitleModuleApi.queryFromTitle(title), false);
        Spinner lang = languageSpinner(a, store.language());
        TextView status = text(a, "Tap Search. Tap a result to download; "
                + "it is selected for this video at once. Download more if you like.", 13);
        ListView results = new ListView(a);
        results.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(a, 300)));
        Button search = new Button(a);
        search.setText("Search subtitles");
        root.addView(query); root.addView(lang); root.addView(search);
        root.addView(status); root.addView(results);

        List<SubtitleModuleApi.Result> found = new ArrayList<>();
        ArrayAdapter<String> adapter = new ArrayAdapter<>(a,
                android.R.layout.simple_list_item_1, new ArrayList<>());
        results.setAdapter(adapter);

        AlertDialog dialog = new AlertDialog.Builder(a)
                .setTitle("Download subtitles").setView(root)
                .setNegativeButton("Close", null).create();
        dialog.show();

        search.setOnClickListener(v -> {
            String code = LANG_CODES[lang.getSelectedItemPosition()];
            status.setText("Searching…");
            Executors.newSingleThreadExecutor().execute(() -> {
                try {
                    String hash = localFile == null ? "" : SubtitleModuleApi.movieHash(localFile);
                    List<SubtitleModuleApi.Result> r = new SubtitleModuleApi(store)
                            .search(query.getText().toString(), code, hash);
                    a.runOnUiThread(() -> {
                        found.clear(); found.addAll(r);
                        adapter.clear();
                        for (SubtitleModuleApi.Result x : r) adapter.add(x.label());
                        adapter.notifyDataSetChanged();
                        status.setText(r.isEmpty()
                                ? "No subtitles found. Try a shorter title or another language."
                                : r.size() + " results — tap one to download.");
                    });
                } catch (Exception e) {
                    a.runOnUiThread(() -> status.setText("Search failed: " + e.getMessage()));
                }
            });
        });

        results.setOnItemClickListener((parent, view, pos, id) -> {
            if (pos < 0 || pos >= found.size()) return;
            SubtitleModuleApi.Result r = found.get(pos);
            status.setText("Downloading " + r.fileName + "…");
            Executors.newSingleThreadExecutor().execute(() -> {
                try {
                    File local = new SubtitleModuleApi(store).download(r, store.dirFor(pathKey));
                    store.addDownload(pathKey, title, folder, local.getName(), local,
                            r.language, r.release);
                    a.runOnUiThread(() -> {
                        status.setText("Downloaded and selected: " + local.getName()
                                + "\nTap another result to download more, or Close.");
                        if (cb != null) cb.apply(local, r.language);
                    });
                } catch (Exception e) {
                    a.runOnUiThread(() -> status.setText("Download failed: " + e.getMessage()));
                }
            });
        });
        search.performClick();
    }

    /** Modules-section management block, appended by ModulesActivity. */
    static View managementView(Activity a, Runnable refresh) {
        SubtitleModuleStore store = new SubtitleModuleStore(a);
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(a, 16), dp(a, 12), dp(a, 16), dp(a, 16));
        root.setBackgroundResource(R.drawable.row_bg);

        root.addView(text(a, "Subtitle Downloader settings", 17));
        root.addView(text(a, HOW_TO, 13));
        Button openSite = new Button(a);
        openSite.setText("Open opensubtitles.com");
        openSite.setOnClickListener(v -> {
            try { a.startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://www.opensubtitles.com"))); }
            catch (Exception ignored) {}
        });
        root.addView(openSite);

        EditText key = field(a, "API key (required)", store.apiKey(), true);
        EditText user = field(a, "Username (optional, raises quota)", store.username(), false);
        EditText pass = field(a, "Password (optional)", store.password(), true);
        Spinner lang = languageSpinner(a, store.language());
        root.addView(text(a, "API key", 13)); root.addView(key);
        root.addView(text(a, "OpenSubtitles account (optional)", 13));
        root.addView(user); root.addView(pass);
        root.addView(text(a, "Default language", 13)); root.addView(lang);
        Button save = new Button(a);
        save.setText("Save settings");
        save.setOnClickListener(v -> {
            boolean ok = store.saveSettings(key.getText().toString(),
                    user.getText().toString(), pass.getText().toString(),
                    LANG_CODES[lang.getSelectedItemPosition()]);
            toast(a, ok ? "Subtitle settings saved" : "Could not store securely");
            if (ok && refresh != null) refresh.run();
        });
        root.addView(save);

        List<SubtitleModuleStore.Entry> entries = store.entries();
        root.addView(text(a, "Downloaded subtitles: " + entries.size()
                + " (" + (store.totalBytes() / 1024) + " KB, private storage)", 15));
        List<CheckBox> boxes = new ArrayList<>();
        if (entries.isEmpty()) {
            root.addView(text(a, "Nothing downloaded yet. Play a video and tap "
                    + "Download subtitles in the player.", 13));
        }
        for (SubtitleModuleStore.Entry e : entries) {
            CheckBox cb = new CheckBox(a);
            cb.setText(e.language.toUpperCase() + " · " + e.fileName
                    + "\n" + e.videoTitle + (e.selected ? " · selected" : ""));
            cb.setTag(e);
            boxes.add(cb);
            root.addView(cb);
        }
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button deleteSel = new Button(a);
        deleteSel.setText("Delete selected");
        deleteSel.setOnClickListener(v -> {
            List<SubtitleModuleStore.Entry> victims = new ArrayList<>();
            for (CheckBox cb : boxes)
                if (cb.isChecked()) victims.add((SubtitleModuleStore.Entry) cb.getTag());
            if (victims.isEmpty()) { toast(a, "Select subtitles first"); return; }
            confirm(a, "Delete " + victims.size() + " downloaded subtitle(s)?", () -> {
                store.deleteEntries(victims);
                toast(a, "Deleted");
                if (refresh != null) refresh.run();
            });
        });
        Button cleanAll = new Button(a);
        cleanAll.setText("Clean all");
        cleanAll.setOnClickListener(v -> {
            if (entries.isEmpty()) { toast(a, "Nothing to clean"); return; }
            confirm(a, "Delete all " + entries.size() + " downloaded subtitles?", () -> {
                store.cleanAll();
                toast(a, "All downloaded subtitles cleaned");
                if (refresh != null) refresh.run();
            });
        });
        row.addView(deleteSel); row.addView(cleanAll);
        root.addView(row);
        return root;
    }

    private static void confirm(Activity a, String msg, Runnable yes) {
        new AlertDialog.Builder(a).setMessage(msg)
                .setPositiveButton("Delete", (d, w) -> yes.run())
                .setNegativeButton("Cancel", null).show();
    }

    private static void toast(Activity a, String s) {
        Toast.makeText(a, s, Toast.LENGTH_LONG).show();
    }
}
