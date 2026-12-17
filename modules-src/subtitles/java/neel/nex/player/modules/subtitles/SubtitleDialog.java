package neel.nex.player.modules.subtitles;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputType;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import neel.nex.player.modules.host.ModuleHost;

/** The player's "Download subtitles" dialog: this video's past
 *  downloads first (tap to use), then language, search and results.
 *  Network work runs on a background thread; the player keeps playing. */
final class SubtitleDialog {
    static final String[] LANG_CODES = {"en", "bn", "hi", "ja", "es", "fr", "de", "ar", "pt", "ru"};
    static final String[] LANG_NAMES = {"English", "Bangla", "Hindi", "Japanese", "Spanish",
            "French", "German", "Arabic", "Portuguese", "Russian"};

    /** What the player is playing now (sanitized URI, "" when nothing). */
    interface NowPlaying { String uri(); }

    private SubtitleDialog() {}

    /** A finished download is attached only while its dialog is open
     *  and the player still plays the video it was searched for. */
    static boolean shouldAttach(boolean dialogClosed, String dialogUri, String nowUri) {
        return !dialogClosed && dialogUri != null && !dialogUri.isEmpty()
                && dialogUri.equals(nowUri);
    }

    static int dp(Activity a, int v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }

    static TextView text(Activity a, String s, float size) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(size);
        t.setPadding(dp(a, 4), dp(a, 6), dp(a, 4), dp(a, 6));
        return t;
    }

    static EditText field(Activity a, String hint, String value, boolean secret) {
        EditText e = new EditText(a);
        e.setHint(hint);
        e.setText(value);
        e.setSingleLine(true);
        if (secret) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return e;
    }

    static Spinner languageSpinner(Activity a, String current) {
        Spinner s = new Spinner(a);
        s.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, LANG_NAMES));
        for (int i = 0; i < LANG_CODES.length; i++) if (LANG_CODES[i].equals(current)) s.setSelection(i);
        return s;
    }

    static void show(Activity a, ModuleHost host, SubtitleSettings settings, SubtitleIndex index,
                     String uri, String title, NowPlaying now) {
        if (uri == null || uri.isEmpty()) {
            new AlertDialog.Builder(a).setTitle("Download subtitles")
                    .setMessage("Start playing the video first, then try again.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(a, 20), dp(a, 8), dp(a, 20), dp(a, 8));

        if (!settings.hasKey()) {
            root.addView(text(a, "Add your free OpenSubtitles API key first.\n\n"
                    + SubtitleSettingsView.HOW_TO, 14));
            EditText key = field(a, "Paste API key", "", true);
            root.addView(key);
            new AlertDialog.Builder(a).setTitle("Download subtitles").setView(root)
                    .setPositiveButton("Save key", (d, w) -> {
                        if (settings.save(key.getText().toString(), settings.username(),
                                settings.password(), settings.language()) && settings.hasKey())
                            show(a, host, settings, index, uri, title, now);
                        else
                            new AlertDialog.Builder(a).setMessage("The key could not be saved securely.")
                                    .setPositiveButton("OK", null).show();
                    })
                    .setNegativeButton("Cancel", null).show();
            return;
        }

        String videoKey = SubtitleText.videoKey(uri);
        String localPath = SubtitleText.localPath(uri);
        TextView status = text(a, "", 13);

        // This video's past downloads: one tap attaches and remembers it.
        List<SubtitleIndex.Entry> past = index.forVideo(videoKey);
        if (!past.isEmpty()) {
            root.addView(text(a, "Downloaded for this video", 15));
            for (SubtitleIndex.Entry e : past) {
                Button b = new Button(a);
                b.setAllCaps(false);
                b.setText(e.language.toUpperCase(Locale.ROOT) + " \u00b7 " + e.fileName
                        + (e.selected ? "  \u2713" : ""));
                b.setOnClickListener(v -> {
                    index.select(e);
                    boolean ok = host.playerAddSubtitle(a, new File(e.path), true);
                    status.setText(ok ? "Subtitle added: " + e.fileName
                            : "The player refused this subtitle file.");
                });
                root.addView(b);
            }
        }

        EditText query = field(a, "Search title", SubtitleText.queryFromTitle(title), false);
        Spinner lang = languageSpinner(a, settings.language());
        Button search = new Button(a);
        search.setText("Search subtitles");
        ListView results = new ListView(a);
        results.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(a, 280)));
        root.addView(query);
        root.addView(lang);
        root.addView(search);
        root.addView(status);
        root.addView(results);

        List<OpenSubtitlesClient.Result> found = new ArrayList<>();
        ArrayAdapter<String> adapter = new ArrayAdapter<>(a,
                android.R.layout.simple_list_item_1, new ArrayList<>());
        results.setAdapter(adapter);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        AtomicBoolean closed = new AtomicBoolean(false);
        OpenSubtitlesClient client = new OpenSubtitlesClient(settings);

        AlertDialog dialog = new AlertDialog.Builder(a).setTitle("Download subtitles")
                .setView(root).setNegativeButton("Close", null).create();
        dialog.setOnDismissListener(d -> {
            closed.set(true);
            worker.shutdownNow();
        });
        dialog.show();

        search.setOnClickListener(v -> {
            String code = LANG_CODES[Math.max(0, lang.getSelectedItemPosition())];
            settings.saveLanguage(code);
            String q = query.getText().toString();
            status.setText("Searching\u2026");
            worker.execute(() -> {
                try {
                    String hash = localPath == null ? "" : SubtitleText.movieHash(new File(localPath));
                    List<OpenSubtitlesClient.Result> r = client.search(q, code, hash);
                    a.runOnUiThread(() -> {
                        if (closed.get()) return;
                        found.clear();
                        found.addAll(r);
                        adapter.clear();
                        for (OpenSubtitlesClient.Result x : r) adapter.add(x.label());
                        adapter.notifyDataSetChanged();
                        status.setText(r.isEmpty()
                                ? "No subtitles found. Try a shorter title or another language."
                                : r.size() + " results. Tap one to download it.");
                    });
                } catch (OpenSubtitlesClient.ApiException e) {
                    ui(a, closed, () -> status.setText("Search failed: " + e.getMessage()));
                } catch (RuntimeException e) {
                    // Never let a module thread take the player down.
                    ui(a, closed, () -> status.setText("Search failed. Try again."));
                }
            });
        });

        results.setOnItemClickListener((parent, view, pos, id) -> {
            if (pos < 0 || pos >= found.size()) return;
            OpenSubtitlesClient.Result r = found.get(pos);
            status.setText("Downloading " + r.fileName + "\u2026");
            worker.execute(() -> {
                try {
                    File local = client.download(r, new File(settings.downloadsDir(), videoKey));
                    SubtitleIndex.Entry e = new SubtitleIndex.Entry();
                    e.videoKey = videoKey; e.title = title == null ? "" : title;
                    e.fileName = local.getName(); e.path = local.getAbsolutePath();
                    e.language = r.language; e.release = r.release;
                    index.add(e);
                    a.runOnUiThread(() -> {
                        // Closed, or the player moved on: keep the download
                        // (it is saved for its own video), attach nothing.
                        if (!shouldAttach(closed.get(), uri, now.uri())) return;
                        boolean ok = host.playerAddSubtitle(a, local, true);
                        status.setText(ok ? "Subtitle added: " + local.getName()
                                + "\nIt comes back next time you play this video."
                                : "Downloaded, but the player refused the file.");
                    });
                } catch (OpenSubtitlesClient.ApiException e) {
                    ui(a, closed, () -> status.setText("Download failed: " + e.getMessage()));
                } catch (RuntimeException e) {
                    ui(a, closed, () -> status.setText("Download failed. Try again."));
                }
            });
        });
        search.performClick();
    }

    /** Runs on the UI thread unless the dialog has closed. */
    private static void ui(Activity a, AtomicBoolean closed, Runnable r) {
        a.runOnUiThread(() -> { if (!closed.get()) r.run(); });
    }
}
