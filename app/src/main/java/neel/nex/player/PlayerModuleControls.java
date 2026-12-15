package neel.nex.player;

import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.widget.TextViewCompat;

import java.util.ArrayList;
import java.util.List;

import neel.nex.player.modules.host.NexModulePlayerControls;

/** 5.1: the player's module slots. Loads modules implementing
 *  NexModulePlayerControls (only while Modules are switched on in
 *  Settings), adds their tool buttons to the player's tool row and
 *  hands one-finger vertical swipes to them. All feature gating and
 *  crash isolation is in {@link PlayerModuleSlots}. */
final class PlayerModuleControls {
    private final PlayerActivity player;
    private final List<PlayerModuleSlots.Entry> entries = new ArrayList<>();
    private final List<View> addedButtons = new ArrayList<>();
    private final PlayerModuleSlots.FeatureCheck check;
    private VerticalSwipe swipe;
    private PlayerModuleSlots.Entry dragging;
    private int dragSide;

    PlayerModuleControls(PlayerActivity player) {
        this.player = player;
        this.check = (moduleId, featureId) ->
                ModuleFeatureStore.enabled(player, moduleId, featureId);
        if (TvUtil.isTelevision(player) || !new Prefs(player).modulesTabShown()) return;
        for (ModuleLoader.Loaded l : ModuleLoader.installed(player)) {
            // Needs the "player-controls" disclosure on the manifest.
            if (l.module instanceof NexModulePlayerControls
                    && l.manifest.permissions.contains("player-controls"))
                entries.add(new PlayerModuleSlots.Entry(l.manifest.id,
                        (NexModulePlayerControls) l.module));
        }
    }

    /** (Re)builds the module buttons at the start of the tool row;
     *  call again on resume so a switch flipped meanwhile applies. */
    void refreshToolButtons(LinearLayout row) {
        for (View v : addedButtons) row.removeView(v);
        addedButtons.clear();
        if (entries.isEmpty()) return;
        float d = player.getResources().getDisplayMetrics().density;
        int index = 0;
        for (PlayerModuleSlots.Button b : PlayerModuleSlots.toolButtons(entries, check)) {
            TextView t = new TextView(player, null, 0, R.style.NexPlayerTool);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, (int) (40 * d));
            if (index > 0) lp.setMarginStart((int) (4 * d));
            t.setLayoutParams(lp);
            t.setMinWidth((int) (40 * d));
            Drawable icon = icon(b, (int) (24 * d));
            if (icon != null) {
                t.setCompoundDrawablesRelative(icon, null, null, null);
                TextViewCompat.setCompoundDrawableTintList(t,
                        ColorStateList.valueOf(0xFFFFFFFF));
            } else {
                t.setText(b.button.label);
            }
            t.setContentDescription(b.button.label);
            if (android.os.Build.VERSION.SDK_INT >= 26) t.setTooltipText(b.button.label);
            t.setOnClickListener(v -> {
                PlayerModuleSlots.dispatchButton(b, player);
                player.pokeControls();
            });
            row.addView(t, index++);
            addedButtons.add(t);
        }
        // Keep the host's own first tool spaced from the module buttons.
        if (index > 0 && row.getChildCount() > index) {
            View next = row.getChildAt(index);
            if (next.getLayoutParams() instanceof LinearLayout.LayoutParams)
                ((LinearLayout.LayoutParams) next.getLayoutParams()).setMarginStart((int) (4 * d));
        }
    }

    private Drawable icon(PlayerModuleSlots.Button b, int size) {
        if (b.button.iconAsset == null) return null;
        byte[] png = ModuleLoader.asset(b.entry.moduleId, b.button.iconAsset);
        if (png == null) return null;
        try {
            Bitmap bm = BitmapFactory.decodeByteArray(png, 0, png.length);
            if (bm == null) return null;
            BitmapDrawable dr = new BitmapDrawable(player.getResources(), bm);
            dr.setBounds(0, 0, size, size);
            return dr;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Feed every touch on the video overlay. Never consumes: the
     *  host's own drag guard already keeps a swipe from tapping or
     *  seeking. */
    void onTouch(MotionEvent ev, View overlay, boolean locked, boolean pinching) {
        if (entries.isEmpty()) return;
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                float d = player.getResources().getDisplayMetrics().density;
                swipe = new VerticalSwipe(overlay.getWidth(), overlay.getHeight(), 48 * d,
                        android.view.ViewConfiguration.get(player).getScaledTouchSlop());
                swipe.down(ev.getX(), ev.getY());
                dragging = null;
                break;
            }
            case MotionEvent.ACTION_MOVE:
                if (swipe == null) break;
                if (dragging != null) {
                    if (ev.getPointerCount() > 1 || locked || pinching) { end(); break; }
                    swipe.move(ev.getX(), ev.getY());
                    PlayerModuleSlots.dispatchDrag(dragging, player, dragSide,
                            NexModulePlayerControls.PHASE_MOVE, swipe.fraction());
                } else if (ev.getPointerCount() == 1 && !locked && !pinching
                        && swipe.move(ev.getX(), ev.getY()) == VerticalSwipe.STARTED) {
                    dragSide = swipe.side() == VerticalSwipe.LEFT
                            ? NexModulePlayerControls.SIDE_LEFT : NexModulePlayerControls.SIDE_RIGHT;
                    dragging = PlayerModuleSlots.dragHandler(entries, dragSide, check);
                    if (dragging != null)
                        PlayerModuleSlots.dispatchDrag(dragging, player, dragSide,
                                NexModulePlayerControls.PHASE_START, swipe.fraction());
                }
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (dragging != null) end();
                swipe = null;
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragging != null) end();
                swipe = null;
                break;
            default:
                break;
        }
    }

    private void end() {
        PlayerModuleSlots.dispatchDrag(dragging, player, dragSide,
                NexModulePlayerControls.PHASE_END, swipe == null ? 0f : swipe.fraction());
        dragging = null;
    }
}
