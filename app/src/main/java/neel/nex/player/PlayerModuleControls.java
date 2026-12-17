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
    private final List<TrackActionSlots.Entry> trackEntries = new ArrayList<>();
    private int toolPadPx = -1;
    private final PlayerModuleSlots.FeatureCheck check;
    private final boolean tv;
    private VerticalSwipe swipe;
    private PlayerModuleSlots.Entry dragging;
    private int dragSide;

    PlayerModuleControls(PlayerActivity player) {
        this.player = player;
        this.tv = TvUtil.isTelevision(player);
        this.check = (moduleId, featureId) ->
                ModuleFeatureStore.enabled(player, moduleId, featureId);
        if (tv || !new Prefs(player).modulesTabShown()) return;
        for (ModuleLoader.Loaded l : ModuleLoader.installed(player)) {
            // Needs the "player-controls" disclosure on the manifest.
            if (!l.manifest.permissions.contains("player-controls")) continue;
            if (l.module instanceof NexModulePlayerControls)
                entries.add(new PlayerModuleSlots.Entry(l.manifest.id,
                        (NexModulePlayerControls) l.module));
            if (l.module instanceof neel.nex.player.modules.host.NexModuleTrackActions)
                trackEntries.add(new TrackActionSlots.Entry(l.manifest.id,
                        (neel.nex.player.modules.host.NexModuleTrackActions) l.module));
        }
    }

    /** Adds module rows (NexModuleTrackActions) to the subtitle column
     *  of the Audio & Subtitles panel; a tap closes it, then runs. */
    void addSubtitleRows(LinearLayout col, Runnable closePanel) {
        for (TrackActionSlots.Row r : TrackActionSlots.rows(trackEntries, check)) {
            player.addTrackRow(col, "\u2b07 " + r.action.label, false, () -> {
                closePanel.run();
                TrackActionSlots.run(r, player);
            });
        }
    }

    /** Gives every module button the player's horizontal tool padding
     *  (also those built later). */
    void applyToolPadding(int padPx) {
        toolPadPx = padPx;
        for (View v : addedButtons) padTool(v);
    }

    private void padTool(View v) {
        if (toolPadPx >= 0)
            v.setPadding(toolPadPx, v.getPaddingTop(), toolPadPx, v.getPaddingBottom());
    }

    /** (Re)builds the module buttons; call again on resume so a switch
     *  flipped meanwhile applies. A button that replaces a player
     *  button takes its exact place (and its icon unless it brings its
     *  own) while the player button is hidden; other module buttons go
     *  right after the player's own. {@code hostTools}: TOOL_* id to
     *  the player's button, in row order. */
    void refreshToolButtons(LinearLayout row, java.util.Map<String, TextView> hostTools) {
        for (View v : addedButtons) row.removeView(v);
        addedButtons.clear();
        // Also with no module entries: a phone shows no lock of its own.
        for (java.util.Map.Entry<String, TextView> h : hostTools.entrySet())
            h.getValue().setVisibility(PlayerModuleSlots.hostToolShown(h.getKey(), tv, false)
                    ? View.VISIBLE : View.GONE);
        if (entries.isEmpty()) return;
        float d = player.getResources().getDisplayMetrics().density;
        PlayerModuleSlots.ToolLayout layout = PlayerModuleSlots.arrange(
                PlayerModuleSlots.toolButtons(entries, check), hostTools.keySet());

        for (java.util.Map.Entry<String, PlayerModuleSlots.Button> r : layout.replacements.entrySet()) {
            TextView hv = hostTools.get(r.getKey());
            Drawable own = icon(r.getValue(), (int) (24 * d));
            Drawable[] hd = hv.getCompoundDrawablesRelative();
            Drawable ic = own != null ? own
                    : hd[0] == null || hd[0].getConstantState() == null ? null
                    : hd[0].getConstantState().newDrawable(player.getResources()).mutate();
            if (ic != null && own == null) ic.setBounds(hd[0].getBounds());
            TextView t = button(r.getValue(), ic,
                    new LinearLayout.LayoutParams((LinearLayout.LayoutParams) hv.getLayoutParams()), d);
            row.addView(t, row.indexOfChild(hv));
            hv.setVisibility(View.GONE);
            addedButtons.add(t);
            padTool(t);
        }

        // Extras after the last player tool (before the row's spacer).
        View last = null;
        for (TextView hv : hostTools.values()) last = hv;
        int index = last == null ? row.getChildCount() : row.indexOfChild(last) + 1;
        for (PlayerModuleSlots.Button b : layout.extras) {
            Drawable ic = icon(b, (int) (24 * d));
            if (ic == null) continue; // icon missing from the .nx
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, (int) (40 * d));
            lp.setMarginStart((int) (4 * d));
            TextView t = button(b, ic, lp, d);
            row.addView(t, index++);
            addedButtons.add(t);
            padTool(t);
        }
    }

    private TextView button(PlayerModuleSlots.Button b, Drawable icon,
                            LinearLayout.LayoutParams lp, float d) {
        TextView t = new TextView(player, null, 0, R.style.NexPlayerTool);
        t.setLayoutParams(lp);
        t.setMinWidth((int) (40 * d));
        t.setSingleLine(true);
        if (icon != null) {
            t.setCompoundDrawablesRelative(icon, null, null, null);
            TextViewCompat.setCompoundDrawableTintList(t, ColorStateList.valueOf(0xFFFFFFFF));
        } else {
            t.setText(b.button.label);
        }
        t.setContentDescription(b.button.label);
        if (android.os.Build.VERSION.SDK_INT >= 26) t.setTooltipText(b.button.label);
        t.setOnClickListener(v -> {
            PlayerModuleSlots.dispatchButton(b, player);
            player.pokeControls();
        });
        return t;
    }

    // ---- level bars (playerShowLevel) ----
    private LevelBar leftBar, rightBar;

    /** Shows the brightness (left edge) or volume (right edge) bar. */
    boolean showLevel(String kind, float level) {
        if (!PlayerModuleSlots.levelKind(kind)) return false;
        float v = PlayerModuleSlots.clampLevel(level);
        if (v < 0) return false;
        boolean brightness = "brightness".equals(kind);
        LevelBar bar = brightness ? leftBar : rightBar;
        if (bar == null) {
            android.view.ViewGroup root = player.findViewById(R.id.playerRoot);
            if (root == null) return false;
            bar = new LevelBar(player, brightness ? R.drawable.ic_brightness : R.drawable.ic_volume);
            float d = player.getResources().getDisplayMetrics().density;
            android.widget.RelativeLayout.LayoutParams lp = new android.widget.RelativeLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.addRule(android.widget.RelativeLayout.CENTER_VERTICAL);
            lp.addRule(brightness ? android.widget.RelativeLayout.ALIGN_PARENT_START
                    : android.widget.RelativeLayout.ALIGN_PARENT_END);
            lp.setMarginStart((int) (56 * d));
            lp.setMarginEnd((int) (56 * d));
            root.addView(bar, lp);
            if (brightness) leftBar = bar; else rightBar = bar;
        }
        bar.show(v);
        return true;
    }

    /** MX-style level indicator: icon, a thin bar filling from the
     *  bottom, and the percentage, on a dark pill. */
    static final class LevelBar extends LinearLayout {
        private final Fill fill;
        private final TextView pct;
        private final Runnable hide = () -> setVisibility(View.GONE);

        LevelBar(android.content.Context c, int iconRes) {
            super(c);
            float d = c.getResources().getDisplayMetrics().density;
            setOrientation(VERTICAL);
            setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            setPadding((int) (8 * d), (int) (10 * d), (int) (8 * d), (int) (10 * d));
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setColor(0x99000000);
            bg.setCornerRadius(18 * d);
            setBackground(bg);
            android.widget.ImageView icon = new android.widget.ImageView(c);
            icon.setImageResource(iconRes);
            icon.setColorFilter(0xFFFFFFFF);
            addView(icon, new LayoutParams((int) (20 * d), (int) (20 * d)));
            fill = new Fill(c);
            LayoutParams flp = new LayoutParams((int) (6 * d), (int) (110 * d));
            flp.topMargin = (int) (8 * d);
            flp.bottomMargin = (int) (8 * d);
            addView(fill, flp);
            pct = new TextView(c);
            pct.setTextColor(0xFFFFFFFF);
            pct.setTextSize(12);
            pct.setGravity(android.view.Gravity.CENTER);
            pct.setMinEms(2);
            addView(pct, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
            setVisibility(View.GONE);
        }

        void show(float level) {
            fill.level = level;
            fill.invalidate();
            pct.setText(String.valueOf(Math.round(level * 100)));
            setVisibility(View.VISIBLE);
            removeCallbacks(hide);
            postDelayed(hide, 900);
        }
    }

    /** The bar itself: rounded track, white fill from the bottom. */
    static final class Fill extends View {
        float level;
        private final android.graphics.Paint paint =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF r = new android.graphics.RectF();
        Fill(android.content.Context c) { super(c); }
        @Override protected void onDraw(android.graphics.Canvas canvas) {
            float w = getWidth(), h = getHeight(), rad = w / 2f;
            r.set(0, 0, w, h);
            paint.setColor(0x55FFFFFF);
            canvas.drawRoundRect(r, rad, rad, paint);
            r.set(0, h - h * level, w, h);
            paint.setColor(0xFFFFFFFF);
            canvas.drawRoundRect(r, rad, rad, paint);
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
