package neel.nex.player.modules.smbserver;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.WindowInsets;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import neel.nex.player.modules.host.ModuleHost;

import java.io.File;

/** SMB Server module screen, shipped inside smb-server.nx.
 *
 *  Layout contract (redesigned after on-device feedback):
 *  - One scalable ScrollView column (capped width on wide
 *    screens, sp text, 48dp touch targets, nothing fixed-height
 *    that can clip at large font scales).
 *  - Keyboard-safe: IME insets grow the scroll bottom padding
 *    (adjustResize equivalent, without touching the host
 *    window) and the focused field is scrolled into view, so
 *    the password field can never hide under the keyboard.
 *  - Generous permanent bottom padding, so the last rows and
 *    Save & Apply always scroll fully clear of any bottom nav,
 *    whether the host hides it inside module pages or not.
 *  - Saved password is prefilled masked (real dots) with a
 *    "Saved" badge; the eye is a drawn vector icon, no emoji.
 *    Blank on save keeps the saved password.
 *  - Frosted cards over the host palette (White/Dark/Dimm).
 *  Addresses are honest about port 1445: the TV/manual URL is
 *  the prominent one; Explorer cannot take a port, so Windows
 *  gets the mapping command. Tap an address to copy it.
 *  Card builders live in SmbScreenCards, view factories
 *  and drawn views in SmbScreenViews (chunk limit). */
final class SmbScreen {
    static final int REQ_PICK_FOLDER = 88;
    /** Permanent scroll bottom padding: clears a bottom nav
     *  (~64dp) plus breathing room, nav hidden or not. */
    private static final int BOTTOM_CLEARANCE_DP = 136;

    final Activity activity;
    final ModuleHost host;
    private final SmbServerModule module;
    final SmbScreenViews views = new SmbScreenViews(this);
    final SmbScreenCards cards = new SmbScreenCards(this);
    private ModuleHost.Palette pal;
    SmbSettings settings;
    float d;

    private ScrollView scroll;
    View statusDot;
    TextView statusLine, detailLine, discoveryLine, clientLine;
    TextView urlLine, winLine;
    TextView folderName, folderPath, autoOffValue;
    TextView savedBadge, passHelper;
    EditText shareField, userField, passField;
    EyeView eyeView;
    Switch enableSwitch, readOnlySwitch;
    boolean passwordShown, passwordDirty, fieldsDirty;
    boolean suppressDirty, applying;
    private int imeBottomPx;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            refreshStatus();
            handler.postDelayed(this, 2000);
        }
    };

    SmbScreen(Activity activity, ModuleHost host, SmbServerModule module) {
        this.activity = activity;
        this.host = host;
        this.module = module;
    }

    ModuleHost.Palette palette() {
        if (pal != null) return pal;
        try { pal = host.palette(activity); } catch (Throwable ignored) {}
        if (pal == null) pal = new ModuleHost.Palette(0xFFF4EFE8, 0xFFFFFFFF,
                0xFF403A35, 0xB3403A35, 0xFFEA9897, 0xFF6C4A47,
                0x66BD6868, 0xFFEECDBF, 0xFFFFFFFF);
        return pal;
    }
    int dp(float v) { return Math.round(v * d); }

    // ------------------------------------------------ build
    View buildView() {
        settings = new SmbSettings(activity);
        d = activity.getResources().getDisplayMetrics().density;
        ModuleHost.Palette p = palette();

        FrameLayout root = new FrameLayout(activity);
        root.setBackgroundColor(p.background);
        root.addView(new BackdropView(activity, p), views.match());

        scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        // Cap the column on wide screens; full-bleed padding on phones.
        int screenDp = Math.round(activity.getResources()
                .getDisplayMetrics().widthPixels / d);
        int side = Math.max(dp(18), dp((screenDp - 640) / 2f));
        col.setPadding(side, dp(24), side, dp(8));
        scroll.addView(col, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, views.match());
        applyScrollPadding();
        installImeInsets(root);

        // ---- header
        col.addView(views.text("SMB Server", 27, p.text, true));
        TextView sub = views.text("Share one folder on your Wi-Fi · SMB 2.1 · port "
                + SmbServerModule.PORT, 13, p.secondary, false);
        sub.setPadding(0, dp(3), 0, 0);
        col.addView(sub);

        cards.buildStatusCard(col);
        cards.buildConnectCard(col);
        cards.buildFolderCard(col);
        cards.buildAccessCard(col);
        cards.buildOptionsCard(col);
        cards.buildSave(col);

        loadPasswordField();
        refreshStatus();
        return root;
    }

    // ------------------------------------------------ keyboard / insets
    /** IME inset -> scroll bottom padding, so content (and the
     *  focused field) can always scroll clear of the keyboard.
     *  Equivalent of adjustResize without mutating the host
     *  window's soft-input mode. */
    private void installImeInsets(View root) {
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int ime = 0;
            if (Build.VERSION.SDK_INT >= 30) {
                ime = insets.getInsets(WindowInsets.Type.ime()).bottom;
            } else {
                // Pre-30: system window inset bottom tracks the IME
                // when the window is resized/panned for it.
                ime = Math.max(0, insets.getSystemWindowInsetBottom()
                        - dp(24));
            }
            if (ime != imeBottomPx) {
                imeBottomPx = ime;
                applyScrollPadding();
                View focused = activity.getCurrentFocus();
                if (focused instanceof EditText && ime > 0)
                    scrollFieldIntoView(focused);
            }
            return insets;
        });
    }

    private void applyScrollPadding() {
        if (scroll == null) return;
        scroll.setPadding(0, 0, 0, dp(BOTTOM_CLEARANCE_DP) + imeBottomPx);
    }

    /** Scroll so the field sits in the upper part of the visible
     *  area — comfortably above the keyboard, never under it. */
    void scrollFieldIntoView(View field) {
        if (scroll == null || field == null) return;
        scroll.postDelayed(() -> {
            if (scroll == null) return;
            Rect fieldRect = new Rect();
            field.getDrawingRect(fieldRect);
            scroll.offsetDescendantRectToMyCoords(field, fieldRect);
            int viewport = scroll.getHeight() - scroll.getPaddingBottom();
            if (viewport <= 0) viewport = scroll.getHeight();
            int desiredTop = Math.min(dp(140), Math.max(dp(48), viewport / 4));
            int target = Math.max(0, fieldRect.top - desiredTop);
            scroll.smoothScrollTo(0, target);
        }, 60);
    }

    // ------------------------------------------------ actions
    void onEnableToggled(boolean on) {
        if (on) {
            saveAndApply(true);
        } else {
            settings.enabled = false;
            settings.save();
            module.stopRuntime(activity, host, "user");
            refreshStatus();
        }
    }

    void saveAndApply(boolean start) {
        settings.shareName = shareField.getText().toString().trim();
        settings.username = userField.getText().toString().trim();
        settings.readOnly = readOnlySwitch.isChecked();
        String typed = passField.getText().toString();
        boolean newPassword = passwordDirty && !typed.isEmpty();

        // Validate everything else BEFORE sealing a new password,
        // so a rejected save never persists half-applied secrets.
        String problem = SmbServerModule.validate(settings);
        if (problem != null && !(newPassword && "Set a password".equals(problem))) {
            views.toast(problem);
            syncSwitches();
            return;
        }
        if (newPassword && !settings.setPassword(typed)) {
            views.toast("Could not seal the password — not saved");
            syncSwitches();
            return;
        }
        problem = SmbServerModule.validate(settings);
        if (problem != null) {
            views.toast(problem);
            syncSwitches();
            return;
        }

        if (!start) {
            settings.enabled = false;
            settings.save();
            onSaved();
            views.toast("Saved");
            refreshStatus();
            return;
        }
        new Thread(() -> {
            String error = module.startRuntime(activity, settings);
            activity.runOnUiThread(() -> {
                if (error.isEmpty()) {
                    settings.enabled = true;
                    settings.save();
                    onSaved();
                    views.toast("SMB server running");
                } else {
                    settings.enabled = false;
                    settings.save();
                    views.toast(error);
                }
                syncSwitches();
                refreshStatus();
            });
        }, "nex-smb-start").start();
    }

    /** After a successful save the field goes back to showing the
     *  saved password masked — dots + Saved badge, never blank
     *  and never left revealed. */
    private void onSaved() {
        fieldsDirty = false;
        loadPasswordField();
    }

    void togglePassword() {
        passwordShown = !passwordShown;
        passField.setInputType(InputType.TYPE_CLASS_TEXT | (passwordShown
                ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                : InputType.TYPE_TEXT_VARIATION_PASSWORD));
        passField.setSelection(passField.getText().length());
        eyeView.setShown(passwordShown);
        eyeView.setContentDescription(
                passwordShown ? "Hide password" : "Show password");
    }

    /** Prefill the saved password masked so reopening the screen
     *  shows dots + Saved badge instead of a misleading blank. */
    private void loadPasswordField() {
        passwordShown = false;
        passwordDirty = false;
        suppressDirty = true;
        passField.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passField.setText(settings.hasPassword()
                ? settings.revealPassword() : "");
        suppressDirty = false;
        eyeView.setShown(false);
        eyeView.setContentDescription("Show password");
        updatePasswordState();
    }

    void updatePasswordState() {
        boolean saved = settings.hasPassword();
        savedBadge.setVisibility(saved && !passwordDirty
                ? View.VISIBLE : View.GONE);
        if (!saved) {
            passField.setHint("Set a password");
            passHelper.setText("Required — other devices sign in with it.");
        } else if (passwordDirty && passField.getText().toString().isEmpty()) {
            passField.setHint("Blank keeps the saved password");
            passHelper.setText("Blank keeps the saved password. "
                    + "Type a new one to change it.");
        } else if (passwordDirty) {
            passHelper.setText("New password — applies on Save & Apply.");
        } else {
            passField.setHint("Saved password");
            passHelper.setText("Saved password — tap the eye to view, "
                    + "or type to change it.");
        }
    }

    void pickAutoOff() {
        String[] labels = {"Never", "30 minutes", "1 hour", "2 hours",
                "4 hours", "8 hours"};
        int[] values = {0, 30, 60, 120, 240, 480};
        new AlertDialog.Builder(activity)
                .setTitle("Auto-off timer")
                .setItems(labels, (dialog, which) -> {
                    settings.autoOffMinutes = values[which];
                    settings.save();
                    refreshStatus();
                    if (SmbServerModule.isRunning())
                        views.toast("Timer applies on next start / Save & Apply");
                }).show();
    }

    void onActivityResult(int req, int res, Intent data) {
        if (req != REQ_PICK_FOLDER || res != Activity.RESULT_OK || data == null)
            return;
        String path = data.getStringExtra(ModuleHost.EXTRA_PICKED_FOLDER);
        if (path == null || path.isEmpty()) return;
        settings.folder = path;
        settings.save();
        refreshStatus();
    }

    void onResume() {
        settings.load();
        if (!fieldsDirty) {
            suppressDirty = true;
            shareField.setText(settings.shareName);
            userField.setText(settings.username);
            suppressDirty = false;
            readOnlySwitch.setChecked(settings.readOnly);
            loadPasswordField();
        }
        syncSwitches();
        refreshStatus();
        handler.removeCallbacks(ticker);
        handler.postDelayed(ticker, 2000);
    }

    void onPause() {
        handler.removeCallbacks(ticker);
    }

    void refreshSoon() {
        handler.post(() -> {
            syncSwitches();
            refreshStatus();
        });
    }

    private void syncSwitches() {
        applying = true;
        enableSwitch.setChecked(SmbServerModule.isRunning());
        applying = false;
    }

    // ------------------------------------------------ refresh
    private void refreshStatus() {
        if (statusLine == null) return;
        ModuleHost.Palette p = palette();
        ModuleHost.NetworkState net = host.networkState(activity);
        boolean running = SmbServerModule.isRunning();

        statusLine.setText(running ? "Running" : "Stopped");
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(running ? p.focus : SmbScreenViews.alpha(p.secondary, 0x66));
        if (running) dot.setStroke(Math.max(1, dp(2)), SmbScreenViews.alpha(p.accent, 0xB3));
        statusDot.setBackground(dot);

        StringBuilder detail = new StringBuilder();
        if (!net.lan) {
            detail.append(net.note);
        } else {
            detail.append(net.wifiIp).append("/").append(net.prefixLength);
            if (!net.ssid.isEmpty()) detail.append(" · ").append(net.ssid);
            if (running && SmbServerModule.server != null) {
                int n = SmbServerModule.server.connectionCount();
                detail.append(" · ").append(n)
                        .append(n == 1 ? " connection" : " connections");
            }
        }
        if (!SmbServerModule.statusNote.isEmpty())
            detail.append("\n").append(SmbServerModule.statusNote);
        detailLine.setText(detail.toString());

        if (running && SmbServerModule.discovery != null) {
            discoveryLine.setVisibility(View.VISIBLE);
            discoveryLine.setText(SmbServerModule.discovery.mdnsStatus
                    + "\n" + SmbServerModule.discovery.netbiosStatus);
        } else {
            discoveryLine.setVisibility(View.GONE);
        }

        // Last client event: visible even when stopped (the
        // refusal that matters may be why it never connected).
        String client = SmbServerModule.lastClientEvent();
        if (client == null || client.isEmpty()) {
            clientLine.setVisibility(View.GONE);
        } else {
            clientLine.setVisibility(View.VISIBLE);
            clientLine.setText("Last client: " + client);
        }

        refreshAddresses(net);
        folderName.setText(settings.folder.isEmpty()
                ? "No folder chosen yet"
                : new File(settings.folder).getName());
        folderPath.setText(settings.folder.isEmpty()
                ? "Pick the folder other devices will see."
                : settings.folder);
        autoOffValue.setText(settings.autoOffMinutes == 0
                ? "Never"
                : settings.autoOffMinutes < 60
                        ? settings.autoOffMinutes + " min"
                        : (settings.autoOffMinutes / 60) + " h");
    }

    void refreshAddresses() {
        refreshAddresses(host.networkState(activity));
    }

    void refreshAddresses(ModuleHost.NetworkState net) {
        if (urlLine == null) return;
        String share = shareField != null
                ? shareField.getText().toString().trim() : "";
        if (share.isEmpty()) share = settings.shareName.trim();
        if (share.isEmpty()) share = "Share";
        String ip = net.wifiIp.isEmpty() ? "<phone-ip>" : net.wifiIp;
        urlLine.setText("smb://" + ip + ":" + SmbServerModule.PORT + "/" + share);
        winLine.setText("New-SmbMapping -LocalPath * -RemotePath \\\\"
                + ip + "\\" + share + " -TcpPort " + SmbServerModule.PORT);
    }

    TextWatcher simpleWatcher(Runnable onChange) {
        return new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) {
                if (!suppressDirty) onChange.run();
            }
        };
    }
}
