package neel.nex.player;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.util.List;

/**
 * v2.0: Permissions & setup wizard — reached from Settings. Neel's
 * situation: he set the app up as SMB User Mode and afterwards could
 * not grant permission to internal storage or OTG, and had no way to
 * move to another setup. This wizard lets him change any of it later,
 * step by step, without losing the existing setup:
 *
 *   Step 1 — Storage: internal-storage access (all-files access,
 *            the same flow PermissionsActivity uses) + media access.
 *   Step 2 — SMB User Mode: the existing SmbSetupActivity (change
 *            the SMB user / credentials; the saved login is replaced
 *            only after he saves it there).
 *   Step 3 — USB / OTG: which USB devices are attached, which
 *            volumes are mounted, and what to do if a drive is not
 *            detected. USB access follows from the Step 1 storage
 *            permission — there is no separate USB permission.
 *
 * Reuses the existing screens and flows — nothing is rebuilt here.
 * Exiting (Back / Done) never wipes or resets anything; a step only
 * changes when the user explicitly acts on it. D-pad usable: the
 * steps are plain Buttons, and the primary button of the shown step
 * takes focus when the step appears.
 */
public class SetupWizardActivity extends ThemedActivity {

    private static final int REQ_MEDIA = 2001;

    private int step = 0; // 0 storage, 1 SMB, 2 USB
    private View stepStorage;
    private View stepSmb;
    private View stepUsb;
    private TextView tvStepTitle;
    private Button btnBack;
    private Button btnNext;
    private Button btnDone;
    private BroadcastReceiver usbReceiver;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_setup_wizard);

        stepStorage = findViewById(R.id.wizardStepStorage);
        stepSmb = findViewById(R.id.wizardStepSmb);
        stepUsb = findViewById(R.id.wizardStepUsb);
        tvStepTitle = findViewById(R.id.wizardStepTitle);
        btnBack = findViewById(R.id.wizardBack);
        btnNext = findViewById(R.id.wizardNext);
        btnDone = findViewById(R.id.wizardDone);

        // --- Step 1: storage ---
        findViewById(R.id.wizardGrantAllFiles).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { grantAllFilesAccess(); }
        });
        findViewById(R.id.wizardGrantMedia).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { requestMediaPermission(); }
        });

        // --- Step 2: SMB ---
        findViewById(R.id.wizardSmbSetup).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                // The existing SMB setup screen. Back returns here;
                // its CONTINUE goes Home, as it always has.
                startActivity(new Intent(SetupWizardActivity.this, SmbSetupActivity.class));
            }
        });

        // --- Step 3: USB ---
        findViewById(R.id.wizardUsbRefresh).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { refreshStates(); }
        });
        findViewById(R.id.wizardUsbSettings).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_SETTINGS));
                } catch (Exception e) {
                    Toast.makeText(SetupWizardActivity.this,
                            R.string.wizard_open_settings_failed,
                            Toast.LENGTH_SHORT).show();
                }
            }
        });

        btnBack.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (step > 0) showStep(step - 1);
                else finish();
            }
        });
        btnNext.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (step < 2) showStep(step + 1);
            }
        });
        btnDone.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });

        // Rotation / process death: stay on the step the user was on.
        showStep(savedInstanceState == null
                ? 0 : savedInstanceState.getInt("step", 0));
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("step", step);
    }

    @Override protected void onStart() {
        super.onStart();
        // Live USB state while the wizard is open (VLC ExternalMonitor
        // pattern: register on start, unregister on stop).
        usbReceiver = UsbStorageMonitor.register(this, new UsbStorageMonitor.Listener() {
            @Override public void onVolumesChanged(List<UsbStorageMonitor.UsbVolume> volumes) {
                refreshStates();
            }
        });
    }

    @Override protected void onStop() {
        super.onStop();
        UsbStorageMonitor.unregister(this, usbReceiver);
        usbReceiver = null;
    }

    @Override protected void onResume() {
        super.onResume();
        // Coming back from a system Settings screen or the SMB setup.
        refreshStates();
    }

    @Override public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                                    @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_MEDIA) refreshStates();
    }

    private void showStep(int next) {
        step = next;
        stepStorage.setVisibility(step == 0 ? View.VISIBLE : View.GONE);
        stepSmb.setVisibility(step == 1 ? View.VISIBLE : View.GONE);
        stepUsb.setVisibility(step == 2 ? View.VISIBLE : View.GONE);
        int[] titles = {R.string.wizard_step_storage,
                R.string.wizard_step_smb, R.string.wizard_step_usb};
        tvStepTitle.setText(getString(R.string.wizard_step_of,
                step + 1, getString(titles[step])));
        btnBack.setText(step == 0 ? R.string.wizard_close : R.string.wizard_back);
        btnNext.setVisibility(step < 2 ? View.VISIBLE : View.GONE);
        btnDone.setVisibility(step == 2 ? View.VISIBLE : View.GONE);
        refreshStates();
        // D-pad lands on the step's primary action straight away.
        final View focusTarget;
        if (step == 0) focusTarget = findViewById(R.id.wizardGrantAllFiles);
        else if (step == 1) focusTarget = findViewById(R.id.wizardSmbSetup);
        else focusTarget = findViewById(R.id.wizardUsbRefresh);
        if (focusTarget != null) {
            focusTarget.post(new Runnable() {
                @Override public void run() { focusTarget.requestFocus(); }
            });
        }
    }

    /** Refresh every step's state text from the live device state. */
    private void refreshStates() {
        refreshStorageState();
        refreshSmbState();
        refreshUsbState();
    }

    private void refreshStorageState() {
        TextView state = findViewById(R.id.wizardStorageState);
        if (state == null) return;
        boolean allFiles;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            allFiles = Environment.isExternalStorageManager();
        } else {
            allFiles = ContextCompat.checkSelfPermission(this,
                    Manifest.permission.READ_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED;
        }
        boolean media = mediaPermissionGranted();
        state.setText(getString(R.string.wizard_all_files_state,
                        getString(allFiles ? R.string.wizard_granted
                                : R.string.wizard_not_granted))
                + "\n" + getString(R.string.wizard_media_state,
                        getString(media ? R.string.wizard_granted
                                : R.string.wizard_not_granted))
                + "\n\n" + getString(R.string.wizard_storage_covers));
    }

    private boolean mediaPermissionGranted() {
        if (Build.VERSION.SDK_INT >= 33) {
            return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void refreshSmbState() {
        TextView state = findViewById(R.id.wizardSmbState);
        if (state == null) return;
        StringBuilder b = new StringBuilder();
        try {
            for (Prefs.SavedServer s : new Prefs(this).savedServers()) {
                if (b.length() > 0) b.append('\n');
                b.append(s.host).append(" — user ")
                        .append(s.user.isEmpty()
                                ? getString(R.string.wizard_smb_guest_user) : s.user);
            }
        } catch (Exception ignored) {}
        if (b.length() == 0) {
            state.setText(R.string.wizard_smb_not_setup);
        } else {
            state.setText(getString(R.string.wizard_smb_saved, b.toString()));
        }
    }

    private void refreshUsbState() {
        TextView state = findViewById(R.id.wizardUsbState);
        if (state == null) return;
        List<String> devices = UsbStorageMonitor.attachedUsbDevices(this);
        List<UsbStorageMonitor.UsbVolume> vols = UsbStorageMonitor.listVolumes(this);
        StringBuilder deviceList = new StringBuilder();
        if (devices.isEmpty()) deviceList.append(getString(R.string.wizard_none));
        else {
            for (int i = 0; i < devices.size(); i++) {
                if (i > 0) deviceList.append(", ");
                deviceList.append(devices.get(i));
            }
        }
        StringBuilder volList = new StringBuilder();
        if (vols.isEmpty()) volList.append(getString(R.string.wizard_none));
        else {
            for (int i = 0; i < vols.size(); i++) {
                if (i > 0) volList.append(", ");
                volList.append(vols.get(i).label)
                        .append(" (").append(vols.get(i).path).append(")");
            }
        }
        StringBuilder b = new StringBuilder();
        b.append(getString(R.string.wizard_usb_attached, deviceList.toString()));
        b.append("\n").append(getString(R.string.wizard_usb_mounted, volList.toString()));
        if (!devices.isEmpty() && vols.isEmpty()) {
            b.append("\n\n").append(getString(R.string.wizard_usb_unmounted_note));
        }
        state.setText(b.toString());
    }

    /** All-files access — the same system screen PermissionsActivity uses. */
    private void grantAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager()) {
                Toast.makeText(this, R.string.wizard_all_files_already,
                        Toast.LENGTH_SHORT).show();
                refreshStates();
                return;
            }
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                i.setData(Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            }
            Toast.makeText(this, R.string.wizard_all_files_come_back,
                    Toast.LENGTH_LONG).show();
        } else {
            requestMediaPermission();
        }
    }

    private void requestMediaPermission() {
        String[] perms;
        if (Build.VERSION.SDK_INT >= 33) {
            perms = new String[]{Manifest.permission.READ_MEDIA_VIDEO,
                    Manifest.permission.READ_MEDIA_AUDIO};
        } else {
            perms = new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
        }
        boolean granted = true;
        for (String p : perms) {
            if (ContextCompat.checkSelfPermission(this, p)
                    != PackageManager.PERMISSION_GRANTED) granted = false;
        }
        if (granted) {
            Toast.makeText(this, R.string.wizard_media_already, Toast.LENGTH_SHORT).show();
            refreshStates();
        } else {
            ActivityCompat.requestPermissions(this, perms, REQ_MEDIA);
        }
    }
}
