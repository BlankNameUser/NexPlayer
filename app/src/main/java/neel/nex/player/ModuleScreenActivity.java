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
        // 5.4.13: Cast is host code; its .nx only enables.
        // The host renders the Cast page (status/guide/
        // diagnostics) instead of calling into the module.
        View screen = CastHostState.isEnabler(loaded)
                ? CastHostState.createScreen(this, loaded)
                : loaded.module.createScreen(this);
        container.addView(screen, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        // Inside a module page the bottom bar is hidden:
        // insets + instant GONE only (attachHidden), never the
        // full attach() — its content animation / lastShown /
        // stranded-hop are ghost sources over module UI.
        // Back exits the module and the Modules screen shows
        // the settled bar instantly. Nav state untouched.
        BottomNav.attachHidden(this);
    }

    /** singleTop: re-opening a module while its screen is on
     *  top reuses this activity instead of stacking a second
     *  copy (ghost overlap). A different module id recreates
     *  so the right screen is built. */
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String id = intent == null ? null
                : intent.getStringExtra(EXTRA_MODULE_ID);
        String current = getIntent() == null ? null
                : getIntent().getStringExtra(EXTRA_MODULE_ID);
        setIntent(intent);
        if (id != null && !id.equals(current)) recreate();
    }

    @Override protected void onResume() {
        super.onResume();
        // No re-attach: the bar stays hidden inside the module.
        if (loaded != null && CastHostState.isEnabler(loaded))
            CastHostState.screenResume();
        else if (loaded != null) loaded.module.onScreenResume();
    }

    @Override protected void onPause() {
        super.onPause();
        if (loaded != null && CastHostState.isEnabler(loaded))
            CastHostState.screenPause();
        else if (loaded != null) loaded.module.onScreenPause();
    }

    @Override public void onBackPressed() {
        if (loaded != null && loaded.module.onBackPressed()) return;
        super.onBackPressed();
    }

    @Override public void finish() {
        super.finish();
        // No window transition out either (ghost fix, see
        // ModuleRegistry.open): the close slide/fade drew this
        // module UI over the returning Modules screen — old +
        // new double-draw. One tree at a time, no motion.
        overridePendingTransition(0, 0);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (loaded != null) loaded.module.onActivityResult(req, res, data);
    }
}
