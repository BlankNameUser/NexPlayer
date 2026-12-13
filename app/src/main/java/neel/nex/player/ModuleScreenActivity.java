package neel.nex.player;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Toast;

/** Host proxy screen for a loaded .nx module: adds the bottom
 *  nav, hosts the module's own view, forwards lifecycle / Back /
 *  activity-result into the module. This is how a module gets a
 *  screen without its activity class being in the APK manifest. */
public class ModuleScreenActivity extends ThemedActivity {
    public static final String EXTRA_MODULE_ID = "nex_module_id";
    private ModuleLoader.Loaded loaded;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String id = getIntent().getStringExtra(EXTRA_MODULE_ID);
        loaded = id == null ? null : ModuleLoader.byId(this, id);
        if (loaded == null) {
            Toast.makeText(this, "Module is not installed", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        setContentView(R.layout.activity_module_screen);
        FrameLayout container = findViewById(R.id.moduleScreenContainer);
        View screen = loaded.module.createScreen(this);
        container.addView(screen, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        BottomNav.attach(this, BottomNav.MODULES);
        // Inside a module page the bottom bar hides (sleek slide);
        // Back exits the module and the Modules screen slides it
        // back in. Nav state/session/scroll are untouched.
        BottomNav.hideBarAnimated(this);
    }

    @Override protected void onResume() {
        super.onResume();
        // No re-attach: the bar stays hidden inside the module.
        if (loaded != null) loaded.module.onScreenResume();
    }

    @Override protected void onPause() {
        super.onPause();
        if (loaded != null) loaded.module.onScreenPause();
    }

    @Override public void onBackPressed() {
        if (loaded != null && loaded.module.onBackPressed()) return;
        super.onBackPressed();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (loaded != null) loaded.module.onActivityResult(req, res, data);
    }
}
