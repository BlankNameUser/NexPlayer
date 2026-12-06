package neel.nex.player;

import android.content.pm.PackageInfo;
import android.os.Bundle;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

/** About screen — version is set DYNAMICALLY at runtime (v11 fix 6).
 *  v10's About still said "v1.0-v8" because strings.xml hardcoded it;
 *  the hardcoded version is removed from the strings and this activity
 *  builds the text from BuildConfig.VERSION_NAME (PackageManager as a
 *  fallback), so About can never go stale again. */
public class AboutActivity extends AppCompatActivity {
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_about);
        String version = BuildConfig.VERSION_NAME;
        if (version == null || version.isEmpty()) {
            try {
                PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
                version = info.versionName;
            } catch (Exception ignored) {}
        }
        if (version == null || version.isEmpty()) version = "unknown";
        TextView tv = findViewById(R.id.tvAboutText);
        if (tv != null) {
            tv.setText("NexPlayer " + version + " (phone test build)\n\n"
                    + getString(R.string.about_text));
        }
    }
}
