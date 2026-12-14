package neel.nex.player;

import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

/** Modules (Extras) screen — test variant, pre-built modules.
 *  Subtitle Downloader is installed: its management block (API
 *  key, how-to, downloaded list, clean) sits under its card.
 *  Other modules remain coming soon. Shown only when the Modules
 *  tab toggle is on; BottomNav sends this screen Home if hidden. */
public class ModulesActivity extends ThemedActivity {
    private View management;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_modules);
        SecUtil.guardSensitiveWindow(getWindow());
        BottomNav.attach(this, BottomNav.MODULES);
        buildManagement();
    }

    @Override protected void onResume() {
        super.onResume();
        BottomNav.attach(this, BottomNav.MODULES);
        buildManagement();
    }

    private void buildManagement() {
        LinearLayout list = findViewById(R.id.modulesList);
        View card = findViewById(R.id.moduleSubtitlesCard);
        if (list == null || card == null) return;
        if (management != null && management.getParent() == list)
            list.removeView(management);
        management = SubtitleModuleDialog.managementView(this, this::buildManagement);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (12 * getResources().getDisplayMetrics().density);
        management.setLayoutParams(lp);
        list.addView(management, list.indexOfChild(card) + 1);
    }
}
