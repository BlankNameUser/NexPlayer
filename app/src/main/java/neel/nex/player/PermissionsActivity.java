package neel.nex.player;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.View;
import android.widget.RadioButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

/**
 * Permissions screen — All / Standard / SMB User Mode / None.
 * SMB User Mode goes to the SMB setup scan; the others request the matching
 * storage permission and finish first-run setup.
 */
public class PermissionsActivity extends ThemedActivity {
    private static final int REQ_MEDIA = 1001;
    // 4.1: option cards (design §4.2) instead of a RadioGroup. The ids
    // R.id.optAll / optStandard / optSmb / optNone still name the choice.
    private static final int[] CARDS = {R.id.cardAll, R.id.cardStandard, R.id.cardSmb, R.id.cardNone};
    private static final int[] CHOICES = {R.id.optAll, R.id.optStandard, R.id.optSmb, R.id.optNone};
    private static final int[] TITLES = {R.string.perm_all, R.string.perm_standard, R.string.perm_smb, R.string.perm_none};
    private static final int[] SUBS = {R.string.perm_all_sub, R.string.perm_standard_sub, R.string.perm_smb_sub, R.string.perm_none_sub};
    private int checked = R.id.optAll;
    /** True only while we are waiting to come back from the system
     *  All-files-access screen — onResume must not auto-finish on a
     *  plain first show just because access was already granted
     *  (the user may still want SMB User Mode). */
    private boolean awaitingAllFilesReturn = false;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_permissions);
        // Rotation / process death: restore the option the user had
        // picked instead of silently resetting to All file access.
        if (savedInstanceState != null) {
            checked = savedInstanceState.getInt("checked", R.id.optAll);
            awaitingAllFilesReturn =
                    savedInstanceState.getBoolean("awaitingAllFiles", false);
        }
        for (int i = 0; i < CARDS.length; i++) {
            final View card = findViewById(CARDS[i]);
            final int choice = CHOICES[i];
            ((TextView) card.findViewById(R.id.optTitle)).setText(TITLES[i]);
            ((TextView) card.findViewById(R.id.optSub)).setText(SUBS[i]);
            // "Recommended" sits on All file access, the default.
            card.findViewById(R.id.optBadge).setVisibility(i == 0 ? View.VISIBLE : View.GONE);
            card.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { select(choice); }
            });
        }
        select(checked);
        findViewById(R.id.btnContinue).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onContinue(); }
        });
        findViewById(R.id.btnSkipPerm).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onSkip(); }
        });
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("checked", checked);
        outState.putBoolean("awaitingAllFiles", awaitingAllFilesReturn);
    }

    /**
     * Skip must not strand a first-run user on an empty Home with no
     * idea why. Explain where things live, then let them go Home
     * (Home's Add server card and Settings › Permissions & setup are
     * the clear paths back) — or stay and pick an option. Nothing is
     * forced either way.
     */
    private void onSkip() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.perm_skip_title)
                .setMessage(R.string.perm_skip_msg)
                .setNegativeButton(R.string.perm_skip_stay, null)
                .setPositiveButton(R.string.perm_skip_go_home,
                        (d, w) -> finishSetup())
                .show();
    }

    private void select(int choice) {
        checked = choice;
        for (int i = 0; i < CARDS.length; i++) {
            View card = findViewById(CARDS[i]);
            boolean on = CHOICES[i] == choice;
            card.setActivated(on);
            ((RadioButton) card.findViewById(R.id.optRadio)).setChecked(on);
            card.setContentDescription(on
                    ? getString(R.string.perm_selected, getString(TITLES[i]))
                    : getString(TITLES[i]));
        }
    }

    private void onContinue() {
        if (checked == R.id.optSmb) {
            startActivity(new Intent(this, SmbSetupActivity.class));
            return;
        }
        if (checked == R.id.optNone) {
            finishSetup();
            return;
        }
        if (checked == R.id.optAll) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                if (!Environment.isExternalStorageManager()) {
                    try {
                        Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                        i.setData(Uri.parse("package:" + getPackageName()));
                        startActivity(i);
                    } catch (Exception e) {
                        startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                    }
                    awaitingAllFilesReturn = true;
                    Toast.makeText(this, R.string.perm_all_files_hint,
                            Toast.LENGTH_LONG).show();
                    return;
                }
            }
            finishSetup();
            return;
        }
        // Standard media
        String[] perms;
        if (Build.VERSION.SDK_INT >= 33) {
            perms = new String[]{Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO};
        } else {
            perms = new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
        }
        boolean granted = true;
        for (String p : perms) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) granted = false;
        }
        if (granted) {
            finishSetup();
        } else {
            ActivityCompat.requestPermissions(this, perms, REQ_MEDIA);
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_MEDIA) finishSetup();
    }

    @Override protected void onResume() {
        super.onResume();
        // Coming back from the All-files-access Settings screen —
        // only then, not on every resume.
        if (awaitingAllFilesReturn && checked == R.id.optAll
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                && Environment.isExternalStorageManager()) {
            awaitingAllFilesReturn = false;
            finishSetup();
        }
    }

    private void finishSetup() {
        new Prefs(this).setFirstRunDone();
        Intent i = new Intent(this, HomeActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
        finish();
    }
}
