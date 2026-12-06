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
import android.widget.RadioGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

/**
 * Permissions screen — All / Standard / SMB User Mode / None.
 * SMB User Mode goes to the SMB setup scan; the others request the matching
 * storage permission and finish first-run setup.
 */
public class PermissionsActivity extends AppCompatActivity {
    private static final int REQ_MEDIA = 1001;
    private RadioGroup group;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_permissions);
        group = findViewById(R.id.permGroup);
        findViewById(R.id.btnContinue).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onContinue(); }
        });
    }

    private void onContinue() {
        int checked = group.getCheckedRadioButtonId();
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
                    Toast.makeText(this, "Allow all file access, then come back and press Continue", Toast.LENGTH_LONG).show();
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
        // Coming back from the All-files-access Settings screen.
        if (group != null && group.getCheckedRadioButtonId() == R.id.optAll
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                && Environment.isExternalStorageManager()) {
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
