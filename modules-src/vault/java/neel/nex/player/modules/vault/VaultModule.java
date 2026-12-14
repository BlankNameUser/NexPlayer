package neel.nex.player.modules.vault;

import android.app.Activity;
import android.app.ProgressDialog;
import android.content.Intent;
import android.view.View;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NexModule;

/** Private Vault module entry point, shipped inside vault.nx.
 *  The host loader instantiates this class from the .nx dex and
 *  reaches the vault only through the NexModule contract.
 *  Everything vault-specific (UI, crypto, storage, session)
 *  lives in this package; vault data stays in host private
 *  storage (files/vault + Keystore alias) so deleting the
 *  module can restore files and reinstalling sees them again. */
public final class VaultModule implements NexModule {
    private ModuleHost host;
    private VaultScreen screen;

    public VaultModule() {}

    @Override public void onLoad(ModuleHost host) { this.host = host; }

    @Override public View createScreen(Activity activity) {
        screen = new VaultScreen(activity, host);
        return screen.buildView();
    }
    @Override public void onScreenResume() { if (screen != null) screen.onResume(); }
    @Override public void onScreenPause() { if (screen != null) screen.onPause(); }
    @Override public boolean onBackPressed() {
        return screen != null && screen.onBackPressed();
    }
    @Override public void onActivityResult(int req, int res, Intent data) {
        if (screen != null) screen.onActivityResult(req, res, data);
    }

    @Override public String itemMenuLabel() { return "Hide in Vault"; }
    @Override public void onItemMenu(Activity activity, File root, boolean isDirectory,
                                     String displayName, Runnable onDone) {
        hide(activity, root, isDirectory, displayName, onDone);
    }

    @Override public String removalPrompt(Activity activity) {
        int count;
        try { count = new VaultStore(activity).entries().size(); }
        catch (Exception e) { count = -1; }
        if (count == 0) return "The vault is empty. The module will be removed.";
        return "All " + (count > 0 ? count + " " : "")
                + "vaulted file(s) will be restored to their original "
                + "places first, then the module is deleted. "
                + "If any restore fails, the module and files stay.";
    }

    /** Delete hook: restore everything first; failure keeps both
     *  module and files (host deletes the .nx only on success). */
    @Override public int[] onRemove(Activity activity, ModuleHost.Progress progress,
                                    String[] errorOut) {
        int[] r = restoreAll(activity, progress, errorOut);
        if (r[1] == 0) VaultSession.lock();
        return r;
    }

    @Override public void lock() { VaultSession.lock(); }

    public static boolean isEmpty(Activity activity) {
        return new VaultStore(activity).isEmpty();
    }

    /** Item-menu slot: hide local file/folder, batch encrypt with
     *  real progress, originals removed only after index commit. */
    public static void hide(Activity activity, File root, boolean isDirectory,
                            String displayName, Runnable onDone) {
        ProgressDialog pd = progressDialog(activity, "Private Vault", "Encrypting…");
        new Thread(() -> {
            List<File> files = new ArrayList<>();
            collectLocal(root, files);
            String msg;
            if (files.isEmpty()) {
                msg = "No files to hide";
            } else {
                List<String> rels = new ArrayList<>();
                for (File f : files) {
                    rels.add(isDirectory
                            ? displayName + "/" + root.toPath().relativize(f.toPath())
                            : f.getName());
                }
                VaultStore.Result r = new VaultStore(activity)
                        .hideBatch(files, rels, progress(activity, pd, "Encrypting"));
                if (isDirectory && r.failed == 0) deleteEmptyDirs(root);
                msg = r.ok + " file(s) hidden in vault"
                        + (r.failed > 0 ? "; stopped: " + r.firstError : "");
            }
            activity.runOnUiThread(() -> {
                pd.dismiss();
                Toast.makeText(activity, msg, Toast.LENGTH_LONG).show();
                if (onDone != null) onDone.run();
            });
        }, "nex-vault-hide").start();
    }

    /** Module-removal slot: restore all, aggregate progress. */
    public static int[] restoreAll(Activity activity, ModuleHost.Progress progress,
                                   String[] errorOut) {
        VaultStore.Result r = new VaultStore(activity).restoreAll(progress);
        if (errorOut != null && errorOut.length > 0) errorOut[0] = r.firstError;
        return new int[]{r.ok, r.failed};
    }

    // ------------------------------------------------ progress UI
    static ProgressDialog progressDialog(Activity a, String title, String message) {
        ProgressDialog pd = new ProgressDialog(a);
        pd.setTitle(title);
        pd.setMessage(message);
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setCancelable(false);
        pd.show();
        return pd;
    }

    /** Throttled by the pipeline (~250 ms); posts to UI thread. */
    static ModuleHost.Progress progress(Activity a, ProgressDialog pd, String verb) {
        return (done, total, mbps) -> a.runOnUiThread(() -> {
            int pct = total <= 0 ? 100 : (int) (done * 100 / total);
            pd.setProgress(pct);
            pd.setMessage(String.format(Locale.US, "%s… %d%% · %.0f / %.0f MiB · %.0f MiB/s",
                    verb, pct, done / 1048576.0, total / 1048576.0, mbps));
        });
    }

    private static void collectLocal(File f, List<File> out) {
        if (f.isFile()) { out.add(f); return; }
        File[] kids = f.listFiles();
        if (kids == null) return;
        Arrays.sort(kids, (x, y) -> x.getName().compareToIgnoreCase(y.getName()));
        for (File k : kids) collectLocal(k, out);
    }
    private static void deleteEmptyDirs(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) if (k.isDirectory()) deleteEmptyDirs(k);
        f.delete();
    }
}
