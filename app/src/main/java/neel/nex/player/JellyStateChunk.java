package neel.nex.player;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.widget.LinearLayout;

/**
 * Bottom tab bar (own implementation): ONE straight, solid, compact
 * pill with a selection indicator that morphs like jelly.
 *
 * The pill is a single opaque theme-coloured silhouette — no
 * elevation, no shadow, no stroke, no highlight, no translucent
 * glass layer — and everything drawn here (plus the tab ripples, via
 * clipToOutline) is clipped to that silhouette, so nothing can bleed
 * or leave corner artifacts outside it. The area around the pill is
 * the host's own background showing through the transparent outer
 * container, so it is seamless with the page in every theme.
 *
 * 4.1.3 jelly: real spring physics, integrated per frame (own code,
 * technique values studied from modern spring tab bars):
 *  - indicator position (in tab units) on a spring; adapted to
 *    stiffness 260 / damping 0.70 so a cross-activity hop is visibly
 *    travelling (~0.35 s with a small overshoot) instead of the
 *    ~0.13 s critically-damped dart a stiffness-1000 spring gives,
 *    which read as a jump on a fresh activity's first frames;
 *  - press progress on a spring (damping 1, stiffness 1000): it
 *    rises while the indicator travels / is dragged / is pressed
 *    and releases on arrival;
 *  - scaleX / scaleY on springs (damping 0.6 / 0.7, stiffness 250)
 *    toward a pressed scale of 78/56 = 1.393 (grown by press
 *    progress), deformed by travel speed: scaleX divided by
 *    1-clamp(speed/10*0.75, -0.2, 0.2), scaleY multiplied by
 *    1-clamp(speed/10*0.25, -0.2, 0.2) — stretch wider and squash
 *    flatter at peak speed, then wobble past round as the scale
 *    springs settle after arrival. Height is capped just inside
 *    the 56dp pill so growth never pokes out of the silhouette;
 *  - a panel drift of up to 4dp toward the target, eased by the
 *    normalised remaining offset and press progress (applied to
 *    the indicator, so the pill itself never shifts between
 *    screens);
 *  - the target tab's icon+label scale up to 1.2 with press
 *    progress.
 * The indicator can also be dragged horizontally: a horizontal
 * swipe past touch slop intercepts from the tab cells, the
 * indicator follows the finger grown/deformed, and releasing
 * selects the nearest tab via {@link OnDragSelectListener}. Plain
 * taps and accessibility clicks on the cells are untouched.
 *
 * Cross-activity continuity: BottomNav hands over the tab (or exact
 * drag position) the indicator left from; setActiveTab() starts the
 * slide from there even when this view has not been laid out yet
 * (the 4.1.2 bug: a fresh destination activity has width 0 in
 * onCreate, the slide was discarded and the indicator jumped,
 * while returning to the retained Home activity slid). A pending
 * slide is held until first layout instead of being dropped.
 *
 * All jelly animation is one ValueAnimator driving onDraw geometry
 * and child scale only: no layout passes, no allocations per frame.
 *
 * 4.1.4: the Videos tab can be hidden (Settings toggle). Tab ids stay
 * logical (0..3) in every caller; this view maps them onto whatever
 * cells are currently laid out. Hiding/showing animates that cell's
 * layout weight 1 <-> 0 (the one deliberate layout animation, ~340 ms,
 * only on toggle), so the other cells glide to their refined 3- or
 * 4-tab positions and the indicator — whose centre is interpolated
 * piecewise between the actual cell centres — stays glued under the
 * active tab and grows/shrinks with its cell. No jump either way,
 * and the spring physics above is untouched. A hidden tab is not
 * selectable: drag-release and drag scaling skip it, so Network /
 * Settings keep their logical ids while their slots shift.
 */
/** Chunk of JellyNavView — split for size only; behavior identical to the
 *  original single file. See JellyNavView for the assembled class. */
abstract class JellyStateChunk extends LinearLayout {
    protected JellyStateChunk(Context ctx, AttributeSet attrs) { super(ctx, attrs); }
    /** Drag-release selection; BottomNav navigates (or settles). */
    public interface OnDragSelectListener {
        void onDragSelect(int tab, float fromPos, float fromVel);
    }

    protected final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    protected final Paint indicatorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    protected final RectF pillRect = new RectF();
    protected final RectF indicatorRect = new RectF();
    protected final Path pillPath = new Path();

    /** Indicator inset from the tab cell / pill edge, dp. */
    protected static final float IND_INSET_DP = 4f;
    /** Pressed indicator scale, 78/56. */
    protected static final float PRESSED_SCALE = 78f / 56f;
    /** Panel drift toward the target, dp. */
    protected static final float PANEL_DRIFT_DP = 4f;
    // Spring constants (stiffness, damping ratio).
    protected static final float POS_K = 260f, POS_Z = 0.70f;
    protected static final float PRESS_K = 1000f, PRESS_Z = 1f;
    protected static final float SCALE_X_K = 250f, SCALE_X_Z = 0.6f;
    protected static final float SCALE_Y_K = 250f, SCALE_Y_Z = 0.7f;

    protected int activeTab = 0;
    protected int targetTab = 0;
    /** 4.1.4: logical tab -> selectable (false only for a hidden
     *  Videos tab). Sized lazily once children exist. */
    protected boolean[] selectable;
    /** 4.1.4: tab weight (show/hide) animation, separate from the
     *  jelly spring animator so neither disturbs the other. */
    // Per-tab, so Videos and Modules can glide at the same time
    // (rapid double toggle / screen switch mid-flight).
    protected final ValueAnimator[] tabAnimators = new ValueAnimator[8];
    protected final float[] tabAnimTargets = {-1f,-1f,-1f,-1f,-1f,-1f,-1f,-1f};
    /** Indicator position in VISUAL SLOT units (NavSlotMath:
     *  adjacent visible tabs are 1u apart, hidden or not);
     *  -1 = unplaced. Logical tab units exist only at the
     *  BottomNav handover / drag-release edge. */
    protected float pos = -1f;
    protected float posVel = 0f;      // slot units / second
    protected float press = 0f;       // 0..1 press progress
    protected float pressVel = 0f;
    protected float scaleX = 1f, scaleXVel = 0f;
    protected float scaleY = 1f, scaleYVel = 0f;
    /** Slide waiting for first layout (fresh activity, width 0). */
    protected float pendingFromPos = Float.NaN;
    protected float pendingFromVel = 0f;
    protected long pressHeldUntilMs = 0L;
    protected ValueAnimator animator;
    protected long lastPlayMs = -1L;

    // Drag state.
    protected OnDragSelectListener dragListener;
    protected int touchSlop;
    protected float downX, downY;
    protected boolean dragging = false;
    protected float dragPos = 0f;
    protected float lastDragPos = 0f;
    protected long lastDragMs = 0L;

    // Cross-chunk declaration (implemented in JellyNavView).
    protected abstract float tabWeight(int tab);

    /** Current tab weights (1 shown, 0 hidden, fractional
     *  mid-toggle) for NavSlotMath. */
    protected float[] tabWeights() {
        float[] w = new float[Math.max(1, getChildCount())];
        for (int i = 0; i < w.length; i++) w[i] = tabWeight(i);
        return w;
    }

    /** Slot centre the spring is heading for. Recomputed
     *  live, so a show/hide toggle mid-slide retargets
     *  smoothly instead of stranding the indicator. */
    protected float targetU() {
        return NavSlotMath.uForTab(tabWeights(), targetTab);
    }
}
