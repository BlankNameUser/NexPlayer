package neel.nex.player.modules.vault;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AbsListView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import neel.nex.player.modules.host.ModuleHost;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/** Private Vault module screen, shipped inside vault.nx.
 *  UI is built in code (frosted glass over coral-cream) so the
 *  module needs no host resources. Biometric-only
 *  entry: every entry asks, session lives inside the section,
 *  leaving/backgrounding locks. Folder/search/sort/scroll state
 *  is kept in VaultSession so re-authentication restores the
 *  exact place. FLAG_SECURE + recents exclusion + frosted lock
 *  overlay (content blurred on API 31+). */
public final class VaultScreen {
    // Module-owned palette (inside vault.nx only, no host assets):
    // official Vault matches host coral Dimm roles exactly —
    // coral #EA9897, ivory #F4EFE8, sage #A3A88B, cream #E5D9CC,
    // charcoal #403A35, deep coral #BD6868. Community modules
    // choose their own colours inside their .nx.
    private static final int IVORY = 0xFFF4EFE8;
    private static final int CREAM = 0xFFE5D9CC;
    private static final int CORAL = 0xFFEA9897;
    private static final int DEEP = 0xFFBD6868;
    private static final int CHARCOAL = 0xFF403A35;
    private static final int SAGE = 0xFFA3A88B;
    // Derived only from roles above: accent ink = deep+charcoal
    // for readable accent text; secondary = charcoal at alpha.
    private static final int ACCENT_INK = 0xFF6C4A47;
    private static final int TEXT2 = 0xB3403A35;
    private static final int HINT = 0x80403A35;

    private final Activity activity;
    private final ModuleHost host;
    // Host palette, fetched fresh every open (createScreen), so
    // White/Dark/Dimm inside the vault matches the host theme.
    // Fallback = module-owned Dimm palette on an old host.
    private ModuleHost.Palette pal;

    private ModuleHost.Palette palette() {
        if (pal != null) return pal;
        try { pal = host.palette(activity); } catch (Throwable ignored) {}
        if (pal == null) pal = new ModuleHost.Palette(IVORY, 0xFFFFFFFF,
                CHARCOAL, TEXT2, CORAL, ACCENT_INK, 0x66BD6868,
                0xFFEECDBF, 0xFFFFFFFF);
        return pal;
    }
    private static int alpha(int color, int a) {
        return (a << 24) | (color & 0x00FFFFFF);
    }

    VaultScreen(Activity activity, ModuleHost host) {
        this.activity = activity;
        this.host = host;
    }

    private VaultStore store;
    private ListView list;
    private EditText searchBox;
    private TextView pathLabel, emptyLabel, sortLabel, lockNote;
    private View lockOverlay, content;
    private boolean authenticating, promptShownOnce;
    private final List<Object> rows = new ArrayList<>(); // String folder or Entry
    private static VaultServer activeServer;

    View buildView() {
        activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        store = new VaultStore(activity);
        float d = activity.getResources().getDisplayMetrics().density;

        FrameLayout root = new FrameLayout(activity);
        ModuleHost.Palette p0 = palette();
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{p0.background, p0.surface, p0.accentSoft});
        root.setBackground(bg);

        content = new LinearLayout(activity);
        ((LinearLayout) content).setOrientation(LinearLayout.VERTICAL);
        root.addView(content, match());

        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding((int) (18 * d), (int) (22 * d), (int) (18 * d), (int) (10 * d));
        TextView title = text("Private Vault", 28, palette().text, true);
        header.addView(title);
        pathLabel = text("Biometric protected \u00b7 encrypted", 13, palette().secondary, false);
        header.addView(pathLabel);

        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding((int) (6 * d), (int) (6 * d), (int) (6 * d), (int) (6 * d));
        bar.setBackground(glassBg(d));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        barLp.topMargin = (int) (14 * d);
        bar.setLayoutParams(barLp);
        searchBox = new EditText(activity);
        searchBox.setHint("Search vault");
        searchBox.setSingleLine(true);
        searchBox.setBackground(null);
        searchBox.setTextColor(palette().text);
        searchBox.setHintTextColor(alpha(palette().secondary, 0x80));
        searchBox.setPadding((int) (12 * d), 0, (int) (8 * d), 0);
        searchBox.setLayoutParams(new LinearLayout.LayoutParams(0, (int) (44 * d), 1f));
        sortLabel = text("Name", 15, palette().focus, true);
        sortLabel.setPadding((int) (10 * d), (int) (10 * d), (int) (10 * d), (int) (10 * d));
        TextView add = text("+ Add", 15, palette().focus, true);
        add.setPadding((int) (10 * d), (int) (10 * d), (int) (10 * d), (int) (10 * d));
        add.setOnClickListener(v -> pickFiles());
        bar.addView(searchBox);
        bar.addView(sortLabel);
        bar.addView(add);
        header.addView(bar);
        ((LinearLayout) content).addView(header);

        emptyLabel = text("Vault is empty.\nHide files from the \u22ee menu in folders, or tap + Add.",
                15, palette().secondary, false);
        emptyLabel.setGravity(Gravity.CENTER);
        emptyLabel.setPadding((int) (32 * d), (int) (32 * d), (int) (32 * d), (int) (32 * d));
        emptyLabel.setVisibility(View.GONE);
        emptyLabel.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        ((LinearLayout) content).addView(emptyLabel);

        list = new ListView(activity);
        list.setDivider(null);
        list.setDividerHeight((int) (10 * d));
        list.setPadding((int) (16 * d), (int) (6 * d), (int) (16 * d), (int) (16 * d));
        list.setClipToPadding(false);
        list.setVerticalScrollBarEnabled(false);
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        list.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        ((LinearLayout) content).addView(list);

        lockOverlay = new FrameLayout(activity);
        lockOverlay.setBackgroundColor(alpha(palette().background, 0x59));
        LinearLayout lockCard = new LinearLayout(activity);
        lockCard.setOrientation(LinearLayout.VERTICAL);
        lockCard.setGravity(Gravity.CENTER_HORIZONTAL);
        lockCard.setPadding((int) (28 * d), (int) (28 * d), (int) (28 * d), (int) (28 * d));
        lockCard.setBackground(glassBg(d));
        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        cardLp.leftMargin = cardLp.rightMargin = (int) (28 * d);
        lockCard.setLayoutParams(cardLp);
        lockCard.addView(text("\ud83d\udd12", 36, palette().text, false));
        TextView locked = text("Vault locked", 22, palette().text, true);
        locked.setPadding(0, (int) (14 * d), 0, 0);
        lockCard.addView(locked);
        lockNote = text("Biometric verification only", 14, palette().secondary, false);
        lockNote.setGravity(Gravity.CENTER);
        lockNote.setPadding(0, (int) (6 * d), 0, 0);
        lockCard.addView(lockNote);
        TextView unlock = text("Unlock with biometric", 15, palette().focus, true);
        unlock.setPadding((int) (28 * d), (int) (13 * d), (int) (28 * d), (int) (13 * d));
        unlock.setBackground(glassRowBg(d));
        LinearLayout.LayoutParams unlockLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        unlockLp.topMargin = (int) (20 * d);
        unlock.setLayoutParams(unlockLp);
        unlock.setOnClickListener(v -> authenticate());
        lockCard.addView(unlock);
        ((FrameLayout) lockOverlay).addView(lockCard);
        root.addView(lockOverlay, match());

        searchBox.setText(VaultSession.search);
        searchBox.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) {
                VaultSession.search = s.toString();
                VaultSession.scrollIndex = 0; VaultSession.scrollOffset = 0;
                if (VaultSession.unlocked) refresh(false);
            }
        });
        sortLabel.setOnClickListener(v -> {
            VaultSession.sort = (VaultSession.sort + 1) % 3;
            refresh(false);
        });
        list.setOnItemClickListener((p, v, pos, id) -> onRow(rows.get(pos)));
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            Object r = rows.get(pos);
            if (r instanceof VaultStore.Entry) showEntryMenu((VaultStore.Entry) r);
            return true;
        });
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            public void onScrollStateChanged(AbsListView view, int state) { saveScroll(); }
            public void onScroll(AbsListView view, int first, int count, int total) { saveScroll(); }
        });
        showLock();
        return root;
    }

    private FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT);
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView tv = new TextView(activity);
        tv.setText(s);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(tv.getTypeface(), Typeface.BOLD);
        return tv;
    }

    GradientDrawable glassBg(float d) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(alpha(palette().surface, 0x80));
        g.setCornerRadius(20 * d);
        g.setStroke(Math.max(1, (int) d), alpha(palette().accent, 0x66));
        return g;
    }

    GradientDrawable glassRowBg(float d) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(alpha(palette().surface, 0x73));
        g.setCornerRadius(16 * d);
        g.setStroke(Math.max(1, (int) d), alpha(palette().border, 0x66));
        return g;
    }

    void onResume() {
        if (!host.modulesEnabled(activity)) { activity.finish(); return; }
        if (VaultSession.unlocked) { hideLock(); refresh(true); }
        else {
            if (activeServer != null) { activeServer.stop(); activeServer = null; }
            showLock();
            if (!promptShownOnce) { promptShownOnce = true; authenticate(); }
        }
    }

    void onPause() {
        saveScroll();
        // Leaving the vault section (player, background, other tab)
        // ends the session. The biometric prompt itself is exempt.
        if (!authenticating) { VaultSession.lock(); promptShownOnce = false; }
    }

    boolean onBackPressed() {
        if (VaultSession.unlocked && !VaultSession.folder.isEmpty()
                && VaultSession.search.isEmpty()) {
            int slash = VaultSession.folder.lastIndexOf('/');
            VaultSession.folder = slash >= 0 ? VaultSession.folder.substring(0, slash) : "";
            VaultSession.scrollIndex = 0; VaultSession.scrollOffset = 0;
            refresh(false);
            return true;
        }
        VaultSession.lock();
        return false;
    }

    private void saveScroll() {
        if (list == null || list.getChildCount() == 0) return;
        VaultSession.scrollIndex = list.getFirstVisiblePosition();
        View first = list.getChildAt(0);
        VaultSession.scrollOffset = first == null ? 0 : first.getTop() - list.getPaddingTop();
    }

    // ------------------------------------------------ biometric
    private void showLock() {
        lockOverlay.setVisibility(View.VISIBLE);
        if (Build.VERSION.SDK_INT >= 31) {
            content.setRenderEffect(RenderEffect.createBlurEffect(
                    28f, 28f, Shader.TileMode.CLAMP));
        }
        String note = host.biometricUnavailableNote(activity);
        lockNote.setText(note.isEmpty() ? "Biometric verification only" : note);
    }
    private void hideLock() {
        lockOverlay.setVisibility(View.GONE);
        if (Build.VERSION.SDK_INT >= 31) content.setRenderEffect(null);
    }

    private void authenticate() {
        if (authenticating || VaultSession.unlocked) return;
        if (!host.biometricAvailable(activity)) { showLock(); return; }
        authenticating = true;
        host.authenticateBiometric(activity, "Private Vault",
                "Biometric verification only",
                new neel.nex.player.modules.host.ModuleHost.BiometricCallback() {
                    @Override public void onSuccess() {
                        authenticating = false;
                        VaultSession.unlocked = true;
                        hideLock();
                        refresh(true); // exact folder/search/sort/scroll
                    }
                    @Override public void onError() {
                        authenticating = false;
                        showLock();
                    }
                });
    }

    // ------------------------------------------------ listing
    private void refresh(boolean restoreScroll) {
        sortLabel.setText(new String[]{"Name", "Newest", "Size"}[VaultSession.sort]);
        pathLabel.setText(VaultSession.folder.isEmpty()
                ? "Biometric protected · encrypted"
                : "Vault / " + VaultSession.folder);
        new Thread(() -> {
            List<VaultStore.Entry> all;
            try { all = store.entries(); }
            catch (Exception e) {
                activity.runOnUiThread(() -> toast("Vault index error: " + e.getMessage()));
                return;
            }
            List<Object> built = buildRows(all);
            activity.runOnUiThread(() -> {
                rows.clear(); rows.addAll(built);
                list.setAdapter(new VaultAdapter());
                emptyLabel.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
                list.setVisibility(rows.isEmpty() ? View.GONE : View.VISIBLE);
                if (restoreScroll && !rows.isEmpty()) {
                    int idx = Math.min(VaultSession.scrollIndex, rows.size() - 1);
                    list.setSelectionFromTop(idx, VaultSession.scrollOffset);
                }
            });
        }, "nex-vault-list").start();
    }

    private List<Object> buildRows(List<VaultStore.Entry> all) {
        List<Object> out = new ArrayList<>();
        String q = VaultSession.search.trim().toLowerCase(Locale.US);
        if (!q.isEmpty()) {
            for (VaultStore.Entry e : all)
                if (e.relPath.toLowerCase(Locale.US).contains(q)) out.add(e);
        } else {
            String prefix = VaultSession.folder.isEmpty() ? "" : VaultSession.folder + "/";
            TreeSet<String> folders = new TreeSet<>();
            List<VaultStore.Entry> files = new ArrayList<>();
            for (VaultStore.Entry e : all) {
                if (!e.relPath.startsWith(prefix)) continue;
                String rest = e.relPath.substring(prefix.length());
                int slash = rest.indexOf('/');
                if (slash >= 0) folders.add(rest.substring(0, slash));
                else files.add(e);
            }
            out.addAll(folders);
            sortEntries(files);
            out.addAll(files);
        }
        if (!q.isEmpty()) {
            List<VaultStore.Entry> files = new ArrayList<>();
            for (Object o : out) files.add((VaultStore.Entry) o);
            sortEntries(files);
            out.clear(); out.addAll(files);
        }
        return out;
    }
    private void sortEntries(List<VaultStore.Entry> files) {
        if (VaultSession.sort == 1)
            Collections.sort(files, (a, b) -> Long.compare(b.added, a.added));
        else if (VaultSession.sort == 2)
            Collections.sort(files, (a, b) -> Long.compare(b.size, a.size));
        else Collections.sort(files, (a, b) ->
                a.name.compareToIgnoreCase(b.name));
    }

    private final class VaultAdapter extends ArrayAdapter<Object> {
        VaultAdapter() { super(activity, 0, rows); }
        @Override public View getView(int pos, View convert, ViewGroup parent) {
            TextView tv = convert instanceof TextView ? (TextView) convert : new TextView(getContext());
            Object r = rows.get(pos);
            float d = activity.getResources().getDisplayMetrics().density;
            tv.setBackground(glassRowBg(d));
            tv.setPadding((int) (18 * d), (int) (16 * d), (int) (18 * d), (int) (16 * d));
            tv.setTextColor(palette().text);
            if (r instanceof String) {
                tv.setText("📁  " + r);
                tv.setTextSize(16);
            } else {
                VaultStore.Entry e = (VaultStore.Entry) r;
                String icon = e.isVideo() ? "🎬" : e.isAudio() ? "🎵" : "📄";
                tv.setText(icon + "  " + e.name + "\n" + formatSize(e.size)
                        + (VaultSession.search.isEmpty() ? "" : "  ·  " + e.relPath));
                tv.setTextSize(15);
            }
            return tv;
        }
    }

    private void onRow(Object r) {
        if (!VaultSession.unlocked) return;
        if (r instanceof String) {
            VaultSession.folder = VaultSession.folder.isEmpty()
                    ? (String) r : VaultSession.folder + "/" + r;
            VaultSession.scrollIndex = 0; VaultSession.scrollOffset = 0;
            refresh(false);
        } else {
            VaultStore.Entry e = (VaultStore.Entry) r;
            if (e.isVideo() || e.isAudio()) play(e);
            else showEntryMenu(e);
        }
    }

    private void showEntryMenu(VaultStore.Entry e) {
        List<String> items = new ArrayList<>();
        if (e.isVideo() || e.isAudio()) items.add("Play");
        items.add("Restore to original place");
        items.add("Delete permanently");
        new AlertDialog.Builder(activity).setTitle(e.name)
                .setItems(items.toArray(new String[0]), (d, which) -> {
                    String pick = items.get(which);
                    if (pick.equals("Play")) play(e);
                    else if (pick.startsWith("Restore")) restoreOne(e);
                    else confirmDelete(e);
                }).show();
    }

    private void play(VaultStore.Entry e) {
        saveScroll();
        new Thread(() -> {
            try {
                if (activeServer != null) activeServer.stop();
                activeServer = new VaultServer(store.blob(e));
                String url = activeServer.start();
                activity.runOnUiThread(() -> host.playForMe(activity, url, e.name, true));
            } catch (Exception ex) {
                activity.runOnUiThread(() -> toast("Vault playback failed: " + ex.getMessage()));
            }
        }, "nex-vault-play").start();
    }

    // ------------------------------------------------ actions
    private void pickFiles() { host.pickMediaFiles(activity, 77); }

    void onActivityResult(int req, int res, Intent data) {
        if (req != 77 || res != Activity.RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++)
                uris.add(data.getClipData().getItemAt(i).getUri());
        } else if (data.getData() != null) uris.add(data.getData());
        if (uris.isEmpty()) return;
        ProgressDialog pd = VaultModule.progressDialog(activity, "Private Vault", "Encrypting…");
        new Thread(() -> {
            int ok = 0, keptOriginal = 0;
            String error = "";
            for (Uri uri : uris) {
                try {
                    String name = "file"; long size = -1;
                    try (Cursor c = activity.getContentResolver().query(uri, null, null, null, null)) {
                        if (c != null && c.moveToFirst()) {
                            int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                            int si = c.getColumnIndex(OpenableColumns.SIZE);
                            if (ni >= 0) name = c.getString(ni);
                            if (si >= 0 && !c.isNull(si)) size = c.getLong(si);
                        }
                    }
                    if (size < 0) throw new IllegalStateException("unknown file size");
                    try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
                        if (in == null) throw new IllegalStateException("cannot open file");
                        store.importStream(in, name, size, VaultModule.progress(activity, pd, "Encrypting"));
                    }
                    ok++;
                    try {
                        if (!DocumentsContract.deleteDocument(activity.getContentResolver(), uri))
                            keptOriginal++;
                    } catch (Exception ex) { keptOriginal++; }
                } catch (Exception ex) { error = ex.getMessage(); }
            }
            final int fOk = ok, fKept = keptOriginal;
            final String fErr = error;
            activity.runOnUiThread(() -> {
                pd.dismiss();
                toast(fOk + " hidden in vault"
                        + (fKept > 0 ? "; original kept for " + fKept + " (delete manually)" : "")
                        + (fErr.isEmpty() ? "" : "; error: " + fErr));
                refresh(false);
            });
        }, "nex-vault-import").start();
    }

    private void restoreOne(VaultStore.Entry e) {
        ProgressDialog pd = VaultModule.progressDialog(activity, "Private Vault", "Restoring…");
        new Thread(() -> {
            String msg;
            try { msg = "Restored to " + store.restore(e, VaultModule.progress(activity, pd, "Restoring")).getAbsolutePath(); }
            catch (Exception ex) { msg = "Restore failed, file kept in vault: " + ex.getMessage(); }
            final String m = msg;
            activity.runOnUiThread(() -> { pd.dismiss(); toast(m); refresh(false); });
        }, "nex-vault-restore").start();
    }

    private void confirmDelete(VaultStore.Entry e) {
        new AlertDialog.Builder(activity)
                .setTitle("Delete permanently?")
                .setMessage(e.name + "\n\nThis cannot be undone. The encrypted vault copy is destroyed.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (d, w) -> new Thread(() -> {
                    try { store.deleteForever(e); }
                    catch (Exception ignored) {}
                    activity.runOnUiThread(() -> refresh(false));
                }, "nex-vault-delete").start())
                .show();
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024)
            return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
        return String.format(Locale.US, "%.2f GB", bytes / 1073741824.0);
    }
    private void toast(String m) { Toast.makeText(activity, m, Toast.LENGTH_LONG).show(); }
}
