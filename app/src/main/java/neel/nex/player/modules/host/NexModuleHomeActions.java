package neel.nex.player.modules.host;

import android.app.Activity;

import java.util.List;

/** 5.4.9 (contract v1, additive; declare "minHost"): optional
 *  interface for a module's entry class that adds ONE action
 *  icon to the Home header, beside the Refresh icon. Existing
 *  modules don't implement it and are unaffected. The manifest
 *  must declare the "home-actions" permission, or the host
 *  ignores the interface.
 *
 *  The slot is generic: the host knows no module by name. At
 *  most one action shows (the first installed module with a
 *  switched-on feature wins), so Home never gains clutter.
 *  Every action is tied to one of the module's manifest
 *  "features": the host shows/calls it only while the user
 *  has that feature switched on. All calls come on the main
 *  thread; a module that throws is skipped, never crashes
 *  Home. */
public interface NexModuleHomeActions extends NexModule {
    /** One Home header action. */
    final class HomeAction {
        public final String id, label, iconAsset, featureId;
        /** @param id        [a-z0-9_-]{1,32}, unique in the module
         *  @param label     shown to TalkBack and as a tooltip
         *  @param iconAsset a signed assets/ PNG in the .nx (white
         *                   glyph; the host tints it like its own)
         *  @param featureId manifest feature that switches it on/off */
        public HomeAction(String id, String label,
                          String iconAsset, String featureId) {
            this.id = id; this.label = label;
            this.iconAsset = iconAsset; this.featureId = featureId;
        }
    }

    /** Actions offered for the Home header (may be empty; the
     *  host shows at most the first valid, switched-on one). */
    List<HomeAction> homeActions();

    /** The Home header action was tapped. */
    void onHomeAction(Activity activity, String actionId);
}
