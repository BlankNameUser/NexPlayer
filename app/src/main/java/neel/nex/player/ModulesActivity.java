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

/** Modules screen: installed .nx modules, + in the corner to
 *  add/load one from a file, delete button per module. No
 *  placeholders. Deleting runs the module's onRemove hook first
 *  (Vault restores its files); failure keeps the module. */
public class ModulesActivity extends ThemedActivity {
    private static final int REQ_PICK_NX = 91;
    private LinearLayout listBox;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_modules);
        SecUtil.guardSensitiveWindow(getWindow());
        listBox = findViewById(R.id.modulesList);
        findViewById(R.id.moduleAdd).setOnClickListener(v -> pickModule());
        BottomNav.attach(this, BottomNav.MODULES);
        refresh();
    }

    @Override protected void onResume() {
        super.onResume();
        BottomNav.attach(this, BottomNav.MODULES);
        BottomNav.showBarAnimated(this);
        refresh();
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    private void refresh() {
        if (listBox == null) return;
        listBox.removeAllViews();
        List<ModuleLoader.Loaded> modules = ModuleRegistry.installed(this);
        if (modules.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.modules_empty);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, (int) dp(64), 0, 0);
            listBox.addView(empty);
            return;
        }
        for (ModuleLoader.Loaded l : modules) {
            listBox.addView(ModuleCardView.build(this, l,
                    new ModuleCardView.Actions() {
                        @Override public void open(ModuleLoader.Loaded m) {
                            ModuleRegistry.open(ModulesActivity.this, m.manifest.id);
                        }
                        @Override public void delete(ModuleLoader.Loaded m) {
                            confirmDelete(m);
                        }
                        @Override public void features(ModuleLoader.Loaded m) {
                            showFeatures(m);
                        }
                    }));
        }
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

    // ------------------------------------------------ features (5.1)
    /** One switch per feature the module's manifest declares. The
     *  host stores the state (ModuleFeatureStore); the module reads
     *  it through ModuleHost.featureEnabled and hears changes. */
    private void showFeatures(ModuleLoader.Loaded l) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, (int) dp(8), 0, 0);
        for (NxPackage.Feature f : l.manifest.features) {
            View row = getLayoutInflater().inflate(R.layout.item_setting_row, box, false);
            final String id = f.id;
            SettingsActivity.switchRow(row, f.name,
                    ModuleFeatureStore.enabled(this, l.manifest.id, id),
                    on -> ModuleFeatureStore.set(this, l, id, on));
            box.addView(row);
        }
        // 5.1: the module's own settings page (NexModuleSettings),
        // under the switches. A module that throws shows switches only.
        boolean hasPage = false;
        if (l.module instanceof neel.nex.player.modules.host.NexModuleSettings) {
            try {
                View page = ((neel.nex.player.modules.host.NexModuleSettings) l.module)
                        .createSettings(this);
                if (page != null) {
                    if (page.getParent() instanceof android.view.ViewGroup)
                        ((android.view.ViewGroup) page.getParent()).removeView(page);
                    box.addView(page);
                    hasPage = true;
                }
            } catch (Throwable t) {
                android.util.Log.w("NexModules", "settings page failed in " + l.manifest.id, t);
            }
        }
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(box);
        new AlertDialog.Builder(this)
                .setTitle(l.manifest.name + (hasPage ? " settings" : " features"))
                .setView(scroll)
                .setPositiveButton("Done", null)
                .show();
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
