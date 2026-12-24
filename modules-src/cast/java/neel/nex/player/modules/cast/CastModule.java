package neel.nex.player.modules.cast;

import android.app.Activity;
import android.content.Intent;
import android.view.View;
import android.widget.FrameLayout;

import java.io.File;
import java.util.Collections;
import java.util.List;

import neel.nex.player.modules.host.ModuleHost;
import neel.nex.player.modules.host.NexModuleHomeActions;

/** Cast 2.4.4 — thin enabler only (host 5.4.18).
 *
 *  ALL Cast code lives in the host APK: discovery, the
 *  Displays dialog, the module page, the portrait cast screen,
 *  routing and the libVLC renderer engine. This package
 *  only turns that host code on. It declares the "cast" +
 *  "home-actions" permissions and the "cast-home" feature
 *  in its manifest, carries the cast icon inside the signed
 *  .nx (cast.png, drawn by make_art.py), and offers the
 *  Home header action so the host slot beside Refresh can
 *  show that icon while the feature is on. The host
 *  intercepts the tap and renders the Cast page itself;
 *  with this module absent or the feature off, host Cast
 *  is dormant (no icon, no Displays, no routing).
 *
 *  No discovery, UI, state or playback logic lives here —
 *  on purpose. minHost 100 refuses older hosts: the filled
 *  connected icon, portrait cast screen, media notification
 *  and Send to TV are host 5.4.17 features this enabler
 *  turns on. */
public final class CastModule implements NexModuleHomeActions {

    private ModuleHost host;

    @Override public void onLoad(ModuleHost h) { host = h; }

    @Override public List<HomeAction> homeActions() {
        return Collections.singletonList(new HomeAction(
                "cast", "Cast to TV", "cast.png", "cast-home"));
    }

    /** Host-dispatched on 5.4.17+ (the host opens its own
     *  Displays dialog); never called there. Kept as the
     *  contract requires it. */
    @Override public void onHomeAction(Activity a,
                                       String actionId) {}

    /** Host-rendered on 5.4.17+; this empty view is only a
     *  contract placeholder and is never shown there. */
    @Override public View createScreen(Activity a) {
        return new FrameLayout(a);
    }

    @Override public void onScreenResume() {}
    @Override public void onScreenPause() {}
    @Override public boolean onBackPressed() { return false; }

    @Override public void onActivityResult(int requestCode,
            int resultCode, Intent data) {}

    @Override public String itemMenuLabel() { return null; }

    @Override public void onItemMenu(Activity a, File root,
            boolean isDirectory, String displayName,
            Runnable onDone) {}

    @Override public String removalPrompt(Activity a) {
        return "Casting stops and playback ends on the TV. "
                + "Nothing is saved in Cast.";
    }

    /** Removal stops the host cast session through the
     *  contract (the host also stops it from its delete
     *  path). Nothing is stored by this module. */
    @Override public int[] onRemove(Activity a,
            ModuleHost.Progress progress, String[] errorOut) {
        if (host != null && a != null) {
            host.castStop(a.getApplicationContext());
            host.castRegisterListener(
                    a.getApplicationContext(), null);
        }
        return new int[]{0, 0};
    }

    /** Backgrounding must not kill a cast. */
    @Override public void lock() {}
}
