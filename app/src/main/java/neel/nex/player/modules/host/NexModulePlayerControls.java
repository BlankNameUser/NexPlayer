package neel.nex.player.modules.host;

import android.app.Activity;

import java.util.List;

/** 5.1 (contract v1, additive; declare "minHost"): optional interface
 *  for a module's entry class that adds controls to the video player.
 *  Existing modules don't implement it and are unaffected. The
 *  manifest must declare the "player-controls" permission, or the
 *  host ignores the interface.
 *
 *  Every slot is tied to one of the module's manifest "features": the
 *  host calls a slot only while the user has that feature switched on,
 *  so a module can't bypass the switch. All calls come on the main
 *  thread; a module that throws is skipped, never crashes playback. */
public interface NexModulePlayerControls extends NexModule {
    int SIDE_LEFT = 0, SIDE_RIGHT = 1;
    int PHASE_START = 0, PHASE_MOVE = 1, PHASE_END = 2;

    /** Feature id that gates one-finger vertical swipes on this half
     *  of the video, or null if the module doesn't handle that side. */
    String playerDragFeature(int side);

    /** A vertical swipe on a side this module handles. {@code fraction}
     *  is the upward travel since the finger went down, in video
     *  heights (-1..1). Swipes start more than 48 dp from the screen
     *  edges and never while the player is locked. */
    void onPlayerDrag(Activity player, int side, int phase, float fraction);

    /** One button on the player's tool row. */
    final class ToolButton {
        public final String id, label, iconAsset, featureId;
        /** @param id        [a-z0-9_-]{1,32}, unique in the module
         *  @param label     shown to TalkBack and as a tooltip
         *  @param iconAsset a signed assets/ PNG in the .nx (white
         *                   glyph; the host tints it like its own)
         *  @param featureId manifest feature that switches it on/off */
        public ToolButton(String id, String label, String iconAsset, String featureId) {
            this.id = id; this.label = label;
            this.iconAsset = iconAsset; this.featureId = featureId;
        }
    }

    /** Buttons to add to the player's tool row (may be empty). */
    List<ToolButton> playerToolButtons();

    /** One of this module's tool buttons was tapped. */
    void onToolButton(Activity player, String buttonId);
}
