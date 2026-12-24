package neel.nex.player;

import android.app.ProgressDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;

import neel.nex.player.modules.host.ModuleRegistry;
import neel.nex.player.modules.host.NxPackage;

/** Modules screen: installed .nx modules as plain rows,
 *  Install module loads one from a file, Visit repo opens
 *  the official module repo. Tapping a row opens the
 *  module detail page (Open, real feature switches, Delete
 *  inside). No placeholders. Deleting runs the module's
 *  onRemove hook first (Vault restores its files); failure
 *  keeps the module. */
public class ModulesActivity extends ThemedActivity {
    private static final int REQ_PICK_NX = 91;
    private LinearLayout listBox;
    private String detailId;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_modules);
        SecUtil.guardSensitiveWindow(getWindow());
        listBox = findViewById(R.id.modulesList);
        findViewById(R.id.moduleAdd).setOnClickListener(v -> pickModule());
        findViewById(R.id.moduleVisitRepo).setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(
                        "https://github.com/OverhaulxNeel/NexPlayerModules")));
            } catch (Exception ignored) {}
        });
        BottomNav.attach(this, BottomNav.MODULES);
        CastHeader.attach(this, findViewById(R.id.btnCast),
                false);
        refresh();
    }

    @Override protected void onResume() {
        super.onResume();
        CastHeader.refresh(this, findViewById(R.id.btnCast),
                false);
        BottomNav.attach(this, BottomNav.MODULES);
        BottomNav.showBarAnimated(this);
        refresh();
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    private void refresh() {
        if (listBox == null) return;
        List<ModuleLoader.Loaded> modules = ModuleRegistry.installed(this);
        TextView sub = findViewById(R.id.modulesSubtitle);
        if (sub != null) sub.setText(modules.size() + " installed");
        findViewById(R.id.moduleActions).setVisibility(
                detailId == null ? View.VISIBLE : View.GONE);
        listBox.removeAllViews();
        if (detailId != null) {
            for (ModuleLoader.Loaded l : modules) {
                if (detailId.equals(l.manifest.id)) {
                    listBox.addView(ModuleDetailView.build(this, l,
                            new ModuleDetailView.Actions() {
                                @Override public void open(ModuleLoader.Loaded m) {
                                    ModuleRegistry.open(ModulesActivity.this,
                                            m.manifest.id);
                                }
                                @Override public void delete(ModuleLoader.Loaded m) {
                                    confirmDelete(m);
                                }
                                @Override public void back() {
                                    detailId = null;
                                    refresh();
                                }
                            }));
                    return;
                }
            }
            detailId = null; // module gone (deleted): back to list
            findViewById(R.id.moduleActions).setVisibility(View.VISIBLE);
        }
        if (modules.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.modules_empty);
            empty.setGravity(Gravity.CENTER);
            empty.setTextColor(Themes.color(this, R.attr.nexText2));
            empty.setTextSize(15);
            empty.setLineSpacing(0, 1.3f);
            empty.setPadding(0, (int) dp(64), 0, 0);
            listBox.addView(empty);
            return;
        }
        boolean first = true;
        for (ModuleLoader.Loaded l : modules) {
            if (!first) listBox.addView(hairline());
            first = false;
            listBox.addView(ModuleRowView.build(this, l,
                    m -> { detailId = m.manifest.id; refresh(); }));
        }
    }

    /** Hairline between plain rows, inset to the text column
     *  (44dp tile + 14dp gap) so it never crosses the tile. */
    private View hairline() {
        View v = new View(this);
        v.setBackgroundColor(Themes.color(this, R.attr.nexDivider));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Math.max(1, (int) dp(1)));
        lp.leftMargin = (int) dp(58);
        v.setLayoutParams(lp);
        return v;
    }

    @Override public void onBackPressed() {
        if (detailId != null) { detailId = null; refresh(); return; }
        super.onBackPressed();
    }

    // ------------------------------------------------ install
    private void pickModule() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, REQ_PICK_NX);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK_NX || res != RESULT_OK || data == null
                || data.getData() == null) return;
        Uri uri = data.getData();
        new Thread(() -> {
            try {
                byte[] bytes = readAll(uri);
                NxPackage.Parsed p = ModuleLoader.inspect(bytes);
                runOnUiThread(() -> warnAndInstall(bytes, p));
            } catch (Exception e) {
                runOnUiThread(() -> toast("Module refused: " + e.getMessage()));
            }
        }, "nex-module-inspect").start();
    }

    private byte[] readAll(Uri uri) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IllegalStateException("cannot open file");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > NxPackage.MAX_BYTES)
                    throw new IllegalStateException("module file too large");
            }
            return out.toByteArray();
        }
    }

    private void warnAndInstall(byte[] bytes, NxPackage.Parsed p) {
        boolean official = ModuleLoader.isOfficial(p.fingerprint);
        String perms = p.manifest.permissions.isEmpty()
                ? "none declared" : String.join(", ", p.manifest.permissions);
        String msg = p.manifest.name + " v" + p.manifest.version
                + "\nAuthor: " + p.manifest.author
                + "\n" + (official ? "Official module, signature verified."
                        : "Community module — NOT verified by NexPlayer. "
                                + "It runs code inside NexPlayer.")
                + "\nPermissions: " + perms
                + "\nAuthor key: " + p.fingerprint.substring(0, 16) + "…";
        new AlertDialog.Builder(this)
                .setTitle(official ? "Install module?" : "Install community module?")
                .setMessage(msg)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Install", (d, w) -> install(bytes, p))
                .show();
    }

    private void install(byte[] bytes, NxPackage.Parsed p) {
        new Thread(() -> {
            try {
                boolean live = ModuleLoader.install(this, bytes);
                runOnUiThread(() -> {
                    toast(live ? p.manifest.name + " installed"
                            : p.manifest.name + " updated — restart NexPlayer to load it");
                    refresh();
                });
            } catch (Exception e) {
                runOnUiThread(() -> toast("Install failed: " + e.getMessage()));
            }
        }, "nex-module-install").start();
    }

    // ------------------------------------------------ delete
    private void confirmDelete(ModuleLoader.Loaded l) {
        String prompt = l.module.removalPrompt(this);
        new AlertDialog.Builder(this)
                .setTitle("Delete " + l.manifest.name + "?")
                .setMessage(prompt != null ? prompt
                        : "The module will be removed from NexPlayer.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (d, w) -> delete(l))
                .show();
    }

    private void delete(ModuleLoader.Loaded l) {
        ProgressDialog pd = new ProgressDialog(this);
        pd.setTitle(l.manifest.name);
        pd.setMessage("Removing…");
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setCancelable(false);
        pd.show();
        new Thread(() -> {
            String[] err = {""};
            int[] r;
            try {
                r = l.module.onRemove(this, (done, total, mbps) -> runOnUiThread(() -> {
                    int pct = total <= 0 ? 100 : (int) (done * 100 / total);
                    pd.setProgress(pct);
                    pd.setMessage(String.format(Locale.US,
                            "Restoring… %d%% · %.0f MiB/s", pct, mbps));
                }), err);
            } catch (Exception e) {
                r = new int[]{0, 1};
                err[0] = e.getMessage();
            }
            final int ok = r[0], failed = r[1];
            final String error = err[0];
            runOnUiThread(() -> {
                pd.dismiss();
                if (failed > 0) {
                    toast("Delete stopped: " + failed + " file(s) could not be "
                            + "restored, module kept. " + error);
                    refresh();
                    return;
                }
                try {
                    ModuleLoader.deleteFile(this, l);
                    // 5.4.13: removing the Cast enabler stops
                    // the host cast session/discovery at once.
                    CastHostState.moduleRemoved(this, l);
                    detailId = null;
                    toast(l.manifest.name + " deleted"
                            + (ok > 0 ? ", " + ok + " file(s) restored" : ""));
                } catch (Exception e) {
                    toast("Module data restored but file delete failed: " + e.getMessage());
                }
                refresh();
            });
        }, "nex-module-delete").start();
    }

    private void toast(String m) { Toast.makeText(this, m, Toast.LENGTH_LONG).show(); }
}
