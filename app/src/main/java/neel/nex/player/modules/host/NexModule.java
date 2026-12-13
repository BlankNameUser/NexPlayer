package neel.nex.player.modules.host;

import android.app.Activity;
import android.content.Intent;
import android.view.View;

import java.io.File;

/** Entry-point contract every .nx module implements (contract v1).
 *  The host loader instantiates the manifest entry class through an
 *  isolated DexClassLoader whose parent is the app classloader, so
 *  this interface (and ModuleHost) are shared types while module
 *  classes stay out of the APK. Modules contact the main player
 *  only through ModuleHost; the host contacts modules only here. */
public interface NexModule {
    /** Called once after verified load. */
    void onLoad(ModuleHost host);

    /** Module screen, hosted by the host proxy activity which adds
     *  the bottom nav and forwards lifecycle below. */
    View createScreen(Activity activity);
    void onScreenResume();
    void onScreenPause();
    /** True if the module consumed Back (e.g. folder up). */
    boolean onBackPressed();
    void onActivityResult(int requestCode, int resultCode, Intent data);

    /** Item-menu slot label, or null for no menu entry. */
    String itemMenuLabel();
    void onItemMenu(Activity activity, File root, boolean isDirectory,
                    String displayName, Runnable onDone);

    /** Delete confirmation text, or null for the generic prompt.
     *  A module with user data must explain what happens to it. */
    String removalPrompt(Activity activity);
    /** Delete hook, run on a background thread before the .nx file
     *  is removed. Returns {ok, failed}; any failure keeps the
     *  module installed and its data untouched. */
    int[] onRemove(Activity activity, ModuleHost.Progress progress,
                   String[] errorOut);

    /** Lock any live session (host backgrounding / removal). */
    void lock();
}
