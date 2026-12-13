package neel.nex.player;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

import neel.nex.player.modules.host.NxPackage;

/** Open-with installer for .nx module files: another app hands
 *  NexPlayer a .nx file, this page shows the verified module and
 *  the user's only task is tapping Install. If the Modules tab
 *  is disabled, nothing is installed: a message says to enable
 *  Modules from Settings, and Back lands on NexPlayer Home. */
public class NxInstallActivity extends ThemedActivity {
    private TextView info;
    private Button installBtn;
    private byte[] bytes;
    private NxPackage.Parsed parsed;
    private boolean modulesOn;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        modulesOn = new Prefs(this).modulesTabShown();
        float d = getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding((int) (24 * d), (int) (32 * d), (int) (24 * d), (int) (24 * d));
        root.setBackgroundColor(Themes.color(this, R.attr.nexBg));

        TextView title = new TextView(this);
        title.setText("Install module");
        title.setTextSize(28);
        title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
        title.setTextColor(Themes.color(this, R.attr.nexText));
        root.addView(title);

        info = new TextView(this);
        info.setTextSize(16);
        info.setTextColor(Themes.color(this, R.attr.nexText2));
        info.setPadding(0, (int) (16 * d), 0, (int) (24 * d));
        root.addView(info);

        installBtn = new Button(this);
        installBtn.setText("Install");
        installBtn.setEnabled(false);
        installBtn.setOnClickListener(v -> install());
        root.addView(installBtn);

        Button cancel = new Button(this);
        cancel.setText("Cancel");
        cancel.setOnClickListener(v -> onBackPressed());
        root.addView(cancel);
        setContentView(root);

        if (!modulesOn) {
            info.setText("Modules are turned off.\n\nEnable the Modules tab "
                    + "from Settings first, then open this .nx file again.");
            installBtn.setVisibility(android.view.View.GONE);
            return;
        }
        Uri uri = getIntent() == null ? null : getIntent().getData();
        if (uri == null && getIntent() != null
                && Intent.ACTION_SEND.equals(getIntent().getAction()))
            uri = getIntent().getParcelableExtra(Intent.EXTRA_STREAM);
        if (uri == null) {
            info.setText("No module file was given.");
            return;
        }
        final Uri fileUri = uri;
        info.setText("Checking module…");
        new Thread(() -> {
            try {
                byte[] data = readAll(fileUri);
                NxPackage.Parsed p = ModuleLoader.inspect(data);
                runOnUiThread(() -> {
                    bytes = data;
                    parsed = p;
                    boolean official = ModuleLoader.isOfficial(p.fingerprint);
                    String perms = p.manifest.permissions.isEmpty()
                            ? "none declared"
                            : String.join(", ", p.manifest.permissions);
                    info.setText(p.manifest.name + " v" + p.manifest.version
                            + "\nAuthor: " + p.manifest.author
                            + "\n" + (official
                                    ? "Official module, signature verified."
                                    : "Community module — NOT verified by NexPlayer. "
                                            + "It runs code inside NexPlayer.")
                            + "\nPermissions: " + perms
                            + "\nAuthor key: " + p.fingerprint.substring(0, 16) + "…"
                            + (p.manifest.description == null ? ""
                                    : "\n\n" + p.manifest.description));
                    installBtn.setEnabled(true);
                });
            } catch (Exception e) {
                runOnUiThread(() -> info.setText("Module refused: " + e.getMessage()));
            }
        }, "nex-nx-open").start();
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

    private void install() {
        if (bytes == null || parsed == null) return;
        installBtn.setEnabled(false);
        new Thread(() -> {
            try {
                boolean live = ModuleLoader.install(this, bytes);
                runOnUiThread(() -> {
                    Toast.makeText(this, live
                            ? parsed.manifest.name + " installed"
                            : parsed.manifest.name
                                    + " updated — restart NexPlayer to load it",
                            Toast.LENGTH_LONG).show();
                    openModules();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    installBtn.setEnabled(true);
                    info.setText("Install failed: " + e.getMessage());
                });
            }
        }, "nex-nx-install").start();
    }

    private void openModules() {
        Intent i = new Intent(this, ModulesActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(i);
        finish();
    }

    @Override public void onBackPressed() {
        if (!modulesOn) {
            // Disabled: nothing happened; Back = NexPlayer Home.
            Intent i = new Intent(this, HomeActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(i);
            finish();
            return;
        }
        openModules();
    }
}
