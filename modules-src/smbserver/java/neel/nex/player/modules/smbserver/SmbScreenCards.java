package neel.nex.player.modules.smbserver;

import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import neel.nex.player.modules.host.ModuleHost;

/** Card builders for {@link SmbScreen}: status (incl. the
 *  last-client diagnostic line), connect, shared folder,
 *  access, options and Save & Apply. Split out of SmbScreen
 *  to keep every file under the 599-line chunk limit;
 *  layout and behaviour are unchanged. State lives on
 *  SmbScreen (package-private fields), view factories on
 *  {@link SmbScreenViews}. */
final class SmbScreenCards {
    private final SmbScreen s;

    SmbScreenCards(SmbScreen screen) { this.s = screen; }

    void buildStatusCard(LinearLayout col) {
        ModuleHost.Palette p = s.palette();
        LinearLayout card = s.views.card(col, "Status");

        LinearLayout row = s.views.row(card);
        s.statusDot = new View(s.activity);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(s.dp(12), s.dp(12));
        dotLp.rightMargin = s.dp(10);
        s.statusDot.setLayoutParams(dotLp);
        row.addView(s.statusDot);
        LinearLayout texts = s.views.vbox();
        s.statusLine = s.views.text("", 18, p.text, true);
        texts.addView(s.statusLine);
        s.detailLine = s.views.text("", 13, p.secondary, false);
        s.detailLine.setPadding(0, s.dp(2), 0, 0);
        texts.addView(s.detailLine);
        row.addView(texts, s.views.weight());
        s.enableSwitch = s.views.themedSwitch();
        s.enableSwitch.setContentDescription("Enable SMB server");
        s.enableSwitch.setChecked(SmbServerModule.isRunning());
        s.enableSwitch.setOnCheckedChangeListener((v, on) -> {
            if (!s.applying) s.onEnableToggled(on);
        });
        row.addView(s.enableSwitch);

        s.discoveryLine = s.views.text("", 12, p.secondary, false);
        s.discoveryLine.setPadding(s.dp(22), s.dp(8), 0, 0);
        card.addView(s.discoveryLine);

        // Last client event (negotiate/auth/tree/refusal):
        // makes TV connection failures visible on the phone.
        // Refreshed by SmbScreen.refreshStatus() on resume
        // and on its 2s ticker while the screen is open.
        s.clientLine = s.views.text("", 12, p.secondary, false);
        s.clientLine.setPadding(s.dp(22), s.dp(8), 0, 0);
        s.clientLine.setVisibility(View.GONE);
        card.addView(s.clientLine);

        TextView note = s.views.text("Same Wi-Fi only · stops if the Wi-Fi changes",
                12, p.secondary, false);
        note.setPadding(s.dp(22), s.dp(6), 0, 0);
        card.addView(note);
    }

    void buildConnectCard(LinearLayout col) {
        ModuleHost.Palette p = s.palette();
        LinearLayout card = s.views.card(col, "Connect from another device");

        card.addView(s.views.text("TV / NexPlayer — add server manually",
                14, p.text, true));
        s.urlLine = s.views.addressBox(card, true);
        TextView guide = s.views.text("Type this exactly, including :"
                + SmbServerModule.PORT + " — without the port the TV "
                + "looks on the standard SMB port and finds nothing. "
                + "Same address works in macOS Finder and Linux Files.",
                13, p.focus, true);
        guide.setPadding(0, s.dp(2), 0, 0);
        guide.setLineSpacing(0, 1.15f);
        card.addView(guide);

        s.views.divider(card);
        card.addView(s.views.text("Windows — Explorer cannot type a port, so run "
                + "this once in PowerShell (newer Windows):",
                13, p.secondary, false));
        s.winLine = s.views.addressBox(card, false);
        TextView tap = s.views.text("Tap an address to copy it. Sign in with the "
                + "username and password below.", 12, p.secondary, false);
        tap.setPadding(0, s.dp(2), 0, 0);
        card.addView(tap);
    }

    void buildFolderCard(LinearLayout col) {
        ModuleHost.Palette p = s.palette();
        LinearLayout card = s.views.card(col, "Shared folder");
        s.folderName = s.views.text("", 16, p.text, true);
        card.addView(s.folderName);
        s.folderPath = s.views.text("", 12, p.secondary, false);
        s.folderPath.setTypeface(Typeface.MONOSPACE);
        s.folderPath.setPadding(0, s.dp(2), 0, 0);
        card.addView(s.folderPath);
        TextView choose = s.views.pillButton("Choose folder");
        choose.setOnClickListener(v -> s.host.pickFolder(s.activity, SmbScreen.REQ_PICK_FOLDER));
        card.addView(choose);

        card.addView(s.views.label("Share name"));
        s.shareField = s.views.field(s.settings.shareName, false);
        s.shareField.setHint("Share");
        s.shareField.addTextChangedListener(s.simpleWatcher(() -> {
            s.fieldsDirty = true;
            s.refreshAddresses();
        }));
        card.addView(s.shareField);
        card.addView(s.views.helper("The last part of the address above."));
    }

    void buildAccessCard(LinearLayout col) {
        ModuleHost.Palette p = s.palette();
        LinearLayout card = s.views.card(col, "Access");

        card.addView(s.views.label("Username"));
        s.userField = s.views.field(s.settings.username, false);
        s.userField.setHint("e.g. neel");
        s.userField.addTextChangedListener(s.simpleWatcher(() -> s.fieldsDirty = true));
        card.addView(s.userField);

        // Password label + Saved badge on one line.
        LinearLayout passLabelRow = s.views.row(card);
        passLabelRow.setPadding(0, s.dp(14), 0, s.dp(4));
        TextView passLabel = s.views.text("PASSWORD", 12, p.secondary, true);
        passLabelRow.addView(passLabel);
        s.savedBadge = s.views.text("Saved", 11, p.focus, true);
        s.savedBadge.setPadding(s.dp(9), s.dp(3), s.dp(9), s.dp(3));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setColor(SmbScreenViews.alpha(p.accentSoft, 0xE6));
        badgeBg.setCornerRadius(s.dp(999));
        badgeBg.setStroke(Math.max(1, s.dp(1)), SmbScreenViews.alpha(p.accent, 0x80));
        s.savedBadge.setBackground(badgeBg);
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        badgeLp.leftMargin = s.dp(8);
        s.savedBadge.setLayoutParams(badgeLp);
        passLabelRow.addView(s.savedBadge);

        // Field with the drawn eye inside its right edge.
        FrameLayout passWrap = new FrameLayout(s.activity);
        s.passField = s.views.field("", true);
        s.passField.setPadding(s.dp(14), s.dp(13), s.dp(54), s.dp(13));
        passWrap.addView(s.passField, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        s.eyeView = new EyeView(s.activity, p.focus, s.d);
        s.eyeView.setContentDescription("Show password");
        s.eyeView.setOnClickListener(v -> s.togglePassword());
        FrameLayout.LayoutParams eyeLp = new FrameLayout.LayoutParams(s.dp(48), s.dp(48));
        eyeLp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        eyeLp.rightMargin = s.dp(4);
        passWrap.addView(s.eyeView, eyeLp);
        card.addView(passWrap);

        s.passHelper = s.views.helper("");
        card.addView(s.passHelper);

        s.views.divider(card);
        LinearLayout roRow = s.views.row(card);
        LinearLayout roText = s.views.vbox();
        roText.addView(s.views.text("Read-only", 16, p.text, true));
        roText.addView(s.views.text("Recommended. Off allows write, rename, delete.",
                12, p.secondary, false));
        roRow.addView(roText, s.views.weight());
        s.readOnlySwitch = s.views.themedSwitch();
        s.readOnlySwitch.setContentDescription("Read-only share");
        s.readOnlySwitch.setChecked(s.settings.readOnly);
        roRow.addView(s.readOnlySwitch);
    }

    void buildOptionsCard(LinearLayout col) {
        ModuleHost.Palette p = s.palette();
        LinearLayout card = s.views.card(col, "Options");
        LinearLayout autoRow = s.views.row(card);
        autoRow.setMinimumHeight(s.dp(52));
        autoRow.setClickable(true);
        autoRow.setFocusable(true);
        autoRow.setContentDescription("Auto-off timer");
        LinearLayout autoText = s.views.vbox();
        autoText.addView(s.views.text("Auto-off timer", 16, p.text, true));
        autoText.addView(s.views.text("Stop the server by itself",
                12, p.secondary, false));
        autoRow.addView(autoText, s.views.weight());
        s.autoOffValue = s.views.text("", 14, p.focus, true);
        autoRow.addView(s.autoOffValue);
        TextView chevron = s.views.text("›", 22, p.secondary, false);
        chevron.setPadding(s.dp(8), 0, s.dp(2), 0);
        autoRow.addView(chevron);
        autoRow.setOnClickListener(v -> s.pickAutoOff());
    }

    void buildSave(LinearLayout col) {
        ModuleHost.Palette p = s.palette();
        TextView save = s.views.text("Save & Apply", 17, p.onAccent, true);
        save.setGravity(Gravity.CENTER);
        save.setPadding(s.dp(20), s.dp(16), s.dp(20), s.dp(16));
        save.setMinimumHeight(s.dp(56));
        save.setClickable(true);
        save.setFocusable(true);
        GradientDrawable saveBg = new GradientDrawable();
        saveBg.setColor(p.focus);
        saveBg.setCornerRadius(s.dp(18));
        save.setBackground(saveBg);
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        saveLp.topMargin = s.dp(18);
        save.setLayoutParams(saveLp);
        save.setOnClickListener(v -> s.saveAndApply(SmbServerModule.isRunning()
                || s.enableSwitch.isChecked()));
        col.addView(save);
        TextView note = s.views.text("Changes apply when you save.",
                12, p.secondary, false);
        note.setGravity(Gravity.CENTER);
        note.setPadding(0, s.dp(8), 0, 0);
        col.addView(note);
    }
}
