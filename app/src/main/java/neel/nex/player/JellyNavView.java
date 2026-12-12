package neel.nex.player;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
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
public class JellyNavView extends LinearLayout {
    /** Drag-release selection; BottomNav navigates (or settles). */
    public interface OnDragSelectListener {
        void onDragSelect(int tab, float fromPos, float fromVel);
    }

    private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint indicatorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF pillRect = new RectF();
    private final RectF indicatorRect = new RectF();
    private final Path pillPath = new Path();

    /** Indicator inset from the tab cell / pill edge, dp. */
    private static final float IND_INSET_DP = 4f;
    /** Pressed indicator scale, 78/56. */
    private static final float PRESSED_SCALE = 78f / 56f;
    /** Panel drift toward the target, dp. */
    private static final float PANEL_DRIFT_DP = 4f;
    // Spring constants (stiffness, damping ratio).
    private static final float POS_K = 260f, POS_Z = 0.70f;
    private static final float PRESS_K = 1000f, PRESS_Z = 1f;
    private static final float SCALE_X_K = 250f, SCALE_X_Z = 0.6f;
    private static final float SCALE_Y_K = 250f, SCALE_Y_Z = 0.7f;

    private int activeTab = 0;
    private int targetTab = 0;
    /** 4.1.4: logical tab -> selectable (false only for a hidden
     *  Videos tab). Sized lazily once children exist. */
    private boolean[] selectable;
    /** 4.1.4: tab weight (show/hide) animation, separate from the
     *  jelly spring animator so neither disturbs the other. */
    private ValueAnimator tabAnimator;
    private int tabAnimTab = -1;
    private float tabAnimTarget = -1f;
    /** Indicator position in tab units (0..childCount-1); -1 = unplaced. */
    private float pos = -1f;
    private float posVel = 0f;      // tabs / second
    private float press = 0f;       // 0..1 press progress
    private float pressVel = 0f;
    private float scaleX = 1f, scaleXVel = 0f;
    private float scaleY = 1f, scaleYVel = 0f;
    /** Slide waiting for first layout (fresh activity, width 0). */
    private float pendingFromPos = Float.NaN;
    private float pendingFromVel = 0f;
    private long pressHeldUntilMs = 0L;
    private ValueAnimator animator;
    private long lastPlayMs = -1L;

    // Drag state.
    private OnDragSelectListener dragListener;
    private final int touchSlop;
    private float downX, downY;
    private boolean dragging = false;
    private float dragPos = 0f;
    private float lastDragPos = 0f;
    private long lastDragMs = 0L;

    public JellyNavView(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
        setOrientation(HORIZONTAL);
        setWillNotDraw(false);
        pillPaint.setStyle(Paint.Style.FILL);
        indicatorPaint.setStyle(Paint.Style.FILL);
        // No shadow ever: the pill is flat and solid. Elevation and
        // translationZ are pinned to zero here as well as in the
        // layout so no shadow can bleed outside the silhouette.
        setElevation(0f);
        setTranslationZ(0f);
        setStateListAnimator(null);
        touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        // Clip children (tab ripples) to the pill silhouette.
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(),
                        view.getHeight() / 2f);
            }
        });
        setClipToOutline(true);
    }

    /** Solid theme colours, resolved by BottomNav from nex* attributes:
     *  pill = nexCard, indicator = nexAccentSoft. Both drawn opaque. */
    public void setPillColors(int pill, int indicator) {
        pillPaint.setColor(pill | 0xFF000000);
        indicatorPaint.setColor(indicator | 0xFF000000);
        invalidate();
    }

    public void setOnDragSelectListener(OnDragSelectListener l) { dragListener = l; }

    // ---- 4.1.4: hideable tab -------------------------------------------

    private boolean[] selectableTabs() {
        int n = Math.max(getChildCount(), 4);
        if (selectable == null || selectable.length < n) {
            boolean[] grown = new boolean[n];
            java.util.Arrays.fill(grown, true);
            if (selectable != null) {
                System.arraycopy(selectable, 0, grown, 0, selectable.length);
            }
            selectable = grown;
        }
        return selectable;
    }

    public boolean isTabSelectable(int tab) {
        return tab >= 0 && tab < selectableTabs().length && selectableTabs()[tab];
    }

    /** Mark a logical tab selectable or not (hidden Videos tab).
     *  A non-selectable cell drops out of clicks, focus, drag
     *  selection and accessibility immediately, even while its
     *  shrink animation is still running. */
    public void setTabSelectable(int tab, boolean canSelect) {
        if (tab < 0 || tab >= selectableTabs().length) return;
        selectableTabs()[tab] = canSelect;
        View child = getChildAt(tab);
        if (child == null) return;
        child.setClickable(canSelect);
        child.setFocusable(canSelect);
        child.setImportantForAccessibility(canSelect
                ? View.IMPORTANT_FOR_ACCESSIBILITY_YES
                : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        if (!canSelect && child.hasFocus()) child.clearFocus();
    }

    public float tabWeight(int tab) {
        View child = getChildAt(tab);
        if (child == null) return 0f;
        ViewGroup.LayoutParams lp = child.getLayoutParams();
        return lp instanceof LinearLayout.LayoutParams
                ? ((LinearLayout.LayoutParams) lp).weight : 1f;
    }

    /** Place a tab at an exact weight now (new screen / settled
     *  state): weight 1 = full cell, 0 = gone. Applied before first
     *  draw by BottomNav.attach(), so a recreated nav matches the
     *  screen it came from instead of replaying the toggle. */
    public void setTabWeight(int tab, float weight) {
        if (tabAnimator != null && tabAnimTab == tab) cancelTabAnimator();
        applyTabWeight(tab, weight);
    }

    /** Glide a tab's weight from {@code fromWeight} to
     *  {@code targetWeight} (1 shown, 0 hidden); the sibling cells
     *  and the indicator follow through normal layout + onDraw.
     *  Re-asking for the target already in flight is a no-op, so a
     *  re-attach mid-animation never restarts it. */
    public void animateTabWeight(final int tab, float fromWeight,
                                 final float targetWeight, long durationMs) {
        if (getChildAt(tab) == null) return;
        if (tabAnimator != null && tabAnimTab == tab
                && tabAnimTarget == targetWeight) return;
        cancelTabAnimator();
        if (durationMs <= 0 || Math.abs(fromWeight - targetWeight) < 0.001f) {
            applyTabWeight(tab, targetWeight);
            return;
        }
        applyTabWeight(tab, fromWeight);
        tabAnimTab = tab;
        tabAnimTarget = targetWeight;
        final ValueAnimator a = ValueAnimator.ofFloat(fromWeight, targetWeight);
        a.setDuration(durationMs);
        a.setInterpolator(new DecelerateInterpolator(1.4f));
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator anim) {
                applyTabWeight(tab, (Float) anim.getAnimatedValue());
            }
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (tabAnimator == a) {
                    tabAnimator = null;
                    tabAnimTab = -1;
                    tabAnimTarget = -1f;
                    applyTabWeight(tab, targetWeight);
                }
            }
            @Override public void onAnimationCancel(Animator animation) {
                if (tabAnimator == a) {
                    tabAnimator = null;
                    tabAnimTab = -1;
                    tabAnimTarget = -1f;
                }
            }
        });
        tabAnimator = a;
        a.start();
    }

    private void cancelTabAnimator() {
        if (tabAnimator != null) {
            ValueAnimator a = tabAnimator;
            tabAnimator = null;
            tabAnimTab = -1;
            tabAnimTarget = -1f;
            a.cancel();
        }
    }

    /** One weight step: cell width via layout weight, content fading
     *  out before the cell gets narrow enough to squeeze it (and
     *  back in only once there is room), a whisper of inner scale.
     *  Alpha is a pure function of weight, so reversing mid-flight
     *  retraces the same path with no pop. */
    private void applyTabWeight(int tab, float weight) {
        View child = getChildAt(tab);
        if (child == null) return;
        float w = clamp(weight, 0f, 1f);
        ViewGroup.LayoutParams lp = child.getLayoutParams();
        if (lp instanceof LinearLayout.LayoutParams) {
            ((LinearLayout.LayoutParams) lp).weight = w;
            child.setLayoutParams(lp);
        }
        if (w <= 0.001f) {
            child.setVisibility(View.GONE);
            child.setAlpha(0f);
        } else {
            child.setVisibility(View.VISIBLE);
            child.setAlpha(clamp((w - 0.12f) / 0.58f, 0f, 1f));
        }
        if (child instanceof ViewGroup) {
            float inner = 0.92f + 0.08f * w;
            ViewGroup group = (ViewGroup) child;
            for (int i = 0; i < group.getChildCount(); i++) {
                group.getChildAt(i).setScaleX(inner);
                group.getChildAt(i).setScaleY(inner);
            }
        }
        invalidate();
    }

    /** Nearest selectable logical tab to a position in tab units,
     *  judged by actual cell centres (a hidden tab's centre is the
     *  boundary between its neighbours, never a landing spot). */
    public int nearestSelectableTab(float pos) {
        float x = centerForPos(pos);
        int best = -1;
        float bestDist = Float.MAX_VALUE;
        for (int i = 0; i < getChildCount(); i++) {
            if (!isTabSelectable(i)) continue;
            float d = Math.abs(tabCenterX(i) - x);
            if (d < bestDist) { bestDist = d; best = i; }
        }
        return best >= 0 ? best : 0;
    }

    /** Show {@code tab} selected, jelly-sliding from {@code animateFrom}
     *  (another tab), or placed directly when it is -1 / the same tab. */
    public void setActiveTab(int tab, int animateFrom) {
        setActiveTab(tab, animateFrom < 0 ? Float.NaN : (float) animateFrom);
    }

    /** As above, from an exact position in tab units (drag release). */
    public void setActiveTab(int tab, float fromPos) {
        setActiveTab(tab, fromPos, 0f);
    }

    /** As above, also carrying the release velocity (tabs/second)
     *  so a drag fling keeps its momentum across the activity switch. */
    public void setActiveTab(final int tabIn, final float fromPos, final float fromVel) {
        // 4.1.4: a hidden tab can never be the landing spot, even if
        // a caller still asks for it (BottomNav maps it to Home
        // first; this is the belt-and-braces copy).
        final int tab = isTabSelectable(tabIn) ? tabIn : nearestSelectableTab(tabIn);
        activeTab = tab;
        targetTab = tab;
        if (Float.isNaN(fromPos) || Math.abs(fromPos - tab) < 0.001f) {
            pendingFromPos = Float.NaN;
            // Idempotent re-attach (Home attaches in onCreate AND
            // onResume): never cancel a slide already heading here.
            if (animator != null && pos >= 0f) return;
            cancelAnimator();
            post(new Runnable() {
                @Override public void run() { placeIndicator(tab); }
            });
            return;
        }
        if (getWidth() == 0 || getChildAt(tab) == null
                || getChildAt(tab).getWidth() == 0) {
            // Fresh destination activity: not laid out yet. Hold the
            // slide for first layout instead of dropping it (this
            // was the Home -> other jump), and park the indicator at
            // the from-tab so the first drawn frame already matches
            // the screen we came from.
            pendingFromPos = fromPos;
            pendingFromVel = fromVel;
            pos = fromPos;
            posVel = fromVel;
            press = 0f;
            pressVel = 0f;
            scaleX = scaleY = 1f;
            scaleXVel = scaleYVel = 0f;
            return;
        }
        startSlide(fromPos, fromVel);
    }

    /** Squash-and-settle bounce when the already-active tab is tapped:
     *  press progress pulses up and releases, and the underdamped
     *  scale springs wobble past round before settling. */
    public void pressBounce() {
        if (pos < 0f || getChildAt(activeTab) == null) return;
        pressHeldUntilMs = System.currentTimeMillis() + 150L;
        startAnimator();
    }

    private void startSlide(float fromPos, float fromVel) {
        boolean keepPress = animator != null; // e.g. settling after a drag
        pos = fromPos;
        posVel = fromVel;
        if (!keepPress) {
            press = 0f;
            pressVel = 0f;
            scaleX = scaleY = 1f;
            scaleXVel = scaleYVel = 0f;
        }
        startAnimator();
        invalidate();
    }

    // ---- spring physics -------------------------------------------------

    private void startAnimator() {
        if (animator != null) return;
        lastPlayMs = -1L;
        final ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(3000L); // safeguard cap; settling ends it sooner
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator anim) {
                long now = anim.getCurrentPlayTime();
                float dt = lastPlayMs < 0 ? 0.016f
                        : Math.min(0.05f, Math.max(0.001f, (now - lastPlayMs) / 1000f));
                lastPlayMs = now;
                stepPhysics(dt);
                applyTabScales();
                invalidate();
                if (now > 2500L || (!dragging && settled())) {
                    placeIndicator(targetTab);
                    anim.cancel();
                }
            }
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (animator == a) animator = null;
            }
            @Override public void onAnimationCancel(Animator animation) {
                if (animator == a) animator = null;
            }
        });
        animator = a;
        a.start();
    }

    private boolean settled() {
        return Math.abs(pos - targetTab) < 0.002f && Math.abs(posVel) < 0.02f
                && press < 0.01f && Math.abs(pressVel) < 0.05f
                && Math.abs(scaleX - 1f) < 0.005f && Math.abs(scaleXVel) < 0.05f
                && Math.abs(scaleY - 1f) < 0.005f && Math.abs(scaleYVel) < 0.05f
                && System.currentTimeMillis() >= pressHeldUntilMs;
    }

    // Spring scratch (no per-frame allocation).
    private float springX, springV;

    /** One spring integration step, sub-stepped for stiff springs.
     *  Result lands in springX / springV. */
    private void spring(float x, float v, float target,
                        float k, float zeta, float dt) {
        int n = Math.max(1, (int) Math.ceil(dt / 0.004f));
        float h = dt / n;
        float c = 2f * zeta * (float) Math.sqrt(k);
        for (int i = 0; i < n; i++) {
            v += (-k * (x - target) - c * v) * h;
            x += v * h;
        }
        springX = x;
        springV = v;
    }

    private void stepPhysics(float dt) {
        // Position.
        if (dragging) {
            pos = dragPos; // finger-driven; posVel tracked in touch
        } else {
            spring(pos, posVel, targetTab, POS_K, POS_Z, dt);
            pos = springX; posVel = springV;
        }
        // Press progress: up while travelling / dragged / held.
        boolean travelling = Math.abs(pos - targetTab) > 0.02f
                || Math.abs(posVel) > 0.3f;
        float pressTarget = (dragging || travelling
                || System.currentTimeMillis() < pressHeldUntilMs) ? 1f : 0f;
        spring(press, pressVel, pressTarget, PRESS_K, PRESS_Z, dt);
        press = clamp(springX, 0f, 1.15f); pressVel = springV;
        // Scale: pressed growth deformed by travel speed.
        float speed = Math.abs(posVel);
        float base = 1f + clamp(press, 0f, 1f) * (PRESSED_SCALE - 1f);
        float targetSX = base / (1f - clamp(speed / 10f * 0.75f, -0.2f, 0.2f));
        float targetSY = base * (1f - clamp(speed / 10f * 0.25f, -0.2f, 0.2f));
        spring(scaleX, scaleXVel, targetSX, SCALE_X_K, SCALE_X_Z, dt);
        scaleX = springX; scaleXVel = springV;
        spring(scaleY, scaleYVel, targetSY, SCALE_Y_K, SCALE_Y_Z, dt);
        scaleY = springX; scaleYVel = springV;
    }

    /** Target tab's icon+label grow to 1.2 with press progress. */
    private void applyTabScales() {
        int contentTab = dragging ? nearestSelectableTab(pos) : targetTab;
        float s = 1f + 0.2f * clamp(press, 0f, 1f);
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            float cs = i == contentTab ? s : 1f;
            if (child.getScaleX() != cs) {
                child.setScaleX(cs);
                child.setScaleY(cs);
            }
        }
    }

    private void resetTabScales() {
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).setScaleX(1f);
            getChildAt(i).setScaleY(1f);
        }
    }

    private void placeIndicator(int tab) {
        pos = tab;
        targetTab = tab;
        posVel = 0f;
        press = 0f;
        pressVel = 0f;
        scaleX = scaleY = 1f;
        scaleXVel = scaleYVel = 0f;
        resetTabScales();
        invalidate();
    }

    private void cancelAnimator() {
        if (animator != null) {
            ValueAnimator a = animator;
            animator = null;
            a.cancel();
        }
    }

    // ---- drag -----------------------------------------------------------

    @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getX();
                downY = ev.getY();
                dragging = false;
                break;
            case MotionEvent.ACTION_MOVE:
                if (!dragging && pos >= 0f && selectableCount() > 1
                        && Math.abs(ev.getX() - downX) > touchSlop
                        && Math.abs(ev.getX() - downX) > Math.abs(ev.getY() - downY)) {
                    dragging = true;
                    dragPos = posAtX(ev.getX());
                    lastDragPos = dragPos;
                    lastDragMs = ev.getEventTime();
                    posVel = 0f;
                    pressHeldUntilMs = 0L;
                    startAnimator();
                    return true;
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                break;
        }
        return false;
    }

    @Override public boolean onTouchEvent(MotionEvent ev) {
        if (!dragging) return super.onTouchEvent(ev);
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_MOVE: {
                float p = posAtX(ev.getX());
                long now = ev.getEventTime();
                if (now > lastDragMs) {
                    float v = (p - lastDragPos) / ((now - lastDragMs) / 1000f);
                    posVel += (v - posVel) * 0.5f;
                }
                dragPos = p;
                lastDragPos = p;
                lastDragMs = now;
                break;
            }
            case MotionEvent.ACTION_UP: {
                dragging = false;
                int nearest = nearestSelectableTab(dragPos);
                float from = dragPos;
                if (dragListener != null) {
                    dragListener.onDragSelect(nearest, from, posVel);
                } else {
                    setActiveTab(activeTab, from, posVel);
                }
                break;
            }
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                setActiveTab(activeTab, dragPos, 0f);
                break;
        }
        return true;
    }

    private int selectableCount() {
        int n = 0;
        for (int i = 0; i < getChildCount(); i++) if (isTabSelectable(i)) n++;
        return n;
    }

    /** Tab-unit position under an x coordinate (RTL-safe). Piecewise
     *  inverse of centerForPos(): with Videos hidden its segment is
     *  the Home/Network boundary, so the drag position crosses it
     *  smoothly and nearestSelectableTab() lands on a real tab. */
    private float posAtX(float x) {
        int n = getChildCount();
        if (n < 2) return activeTab;
        for (int i = 0; i < n - 1; i++) {
            float a = tabCenterX(i), b = tabCenterX(i + 1);
            if ((x - a) * (x - b) <= 0f && a != b) {
                return i + clamp((x - a) / (b - a), 0f, 1f);
            }
        }
        // Outside the end centres: clamp to the nearer end.
        return Math.abs(x - tabCenterX(0)) <= Math.abs(x - tabCenterX(n - 1))
                ? 0f : n - 1f;
    }

    /** Indicator centre for a position in logical tab units:
     *  piecewise-linear between the actual cell centres. With all
     *  four tabs shown this is exactly the old uniform geometry;
     *  with Videos hidden (weight 0, centre on the Home/Network
     *  boundary) Home/Network/Settings centres are still hit
     *  exactly, and mid-toggle the centre tracks the gliding cells. */
    private float centerForPos(float p) {
        int n = getChildCount();
        if (n == 0) return getWidth() / 2f;
        float clamped = clamp(p, 0f, n - 1f);
        int i = Math.min((int) Math.floor(clamped), n - 2);
        if (i < 0) return tabCenterX(0);
        float f = clamped - i;
        return tabCenterX(i) + (tabCenterX(i + 1) - tabCenterX(i)) * f;
    }

    // ---- geometry -------------------------------------------------------

    private float tabCenterX(int tab) {
        View child = getChildAt(tab);
        if (child == null) return getWidth() / 2f;
        return child.getLeft() + child.getWidth() / 2f;
    }

    /** Signed overall direction (negative in RTL); only its sign is
     *  used now (panel drift / lean), centres come from centerForPos. */
    private float tabStepX() {
        int n = getChildCount();
        if (n < 2) return 0f;
        return (tabCenterX(n - 1) - tabCenterX(0)) / (n - 1);
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        pillRect.set(0, 0, w, h);
        pillPath.reset();
        pillPath.addRoundRect(pillRect, h / 2f, h / 2f, Path.Direction.CW);
        if (w <= 0 || h <= 0) return;
        if (!Float.isNaN(pendingFromPos)) {
            // First layout of a fresh destination: run the held slide.
            final float from = pendingFromPos;
            final float vel = pendingFromVel;
            pendingFromPos = Float.NaN;
            pendingFromVel = 0f;
            post(new Runnable() {
                @Override public void run() { startSlide(from, vel); }
            });
        } else if (oldw != 0 && (w != oldw || h != oldh)) {
            // Rotation/resize: drop any mid-flight slide and glue the
            // indicator back onto the active tab at the new size.
            dragging = false;
            cancelAnimator();
            post(new Runnable() {
                @Override public void run() { placeIndicator(activeTab); }
            });
        }
    }

    @Override protected void onDetachedFromWindow() {
        dragging = false;
        cancelAnimator();
        cancelTabAnimator();
        resetTabScales();
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        // The one solid pill. Nothing else is drawn outside it.
        canvas.drawPath(pillPath, pillPaint);

        if (pos < 0f || getChildCount() == 0) {
            super.onDraw(canvas);
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        float inset = IND_INSET_DP * density;
        View cell = getChildAt(clampInt(targetTab, 0, getChildCount() - 1));
        float cellW = cell.getWidth();
        if (cellW <= 0f) {
            // Target cell not laid out (or hidden): fall back to the
            // average selectable cell so the indicator never vanishes.
            float sum = 0f;
            int count = 0;
            for (int i = 0; i < getChildCount(); i++) {
                if (isTabSelectable(i) && getChildAt(i).getWidth() > 0) {
                    sum += getChildAt(i).getWidth();
                    count++;
                }
            }
            cellW = count > 0 ? sum / count : w / Math.max(1, getChildCount());
        }
        float baseW = Math.max(0f, cellW - inset * 2f);
        float baseH = Math.max(0f, h - inset * 2f);
        float step = tabStepX();
        float centerX = centerForPos(pos);
        // Panel drift: up to 4dp toward the target, eased by the
        // normalised remaining offset, scaled by press progress so
        // it is zero on the first frame (no pill jump between
        // screens) and decays as the indicator arrives.
        float offset = clamp(targetTab - pos, -1f, 1f);
        float eased = offset * (2f - Math.abs(offset));
        centerX += clamp(press, 0f, 1f) * eased * PANEL_DRIFT_DP * density
                * Math.signum(step == 0f ? 1f : step);
        float indW = baseW * scaleX;
        // Growth is capped just inside the pill: squash against the
        // pill walls instead of poking outside the silhouette.
        float indH = Math.min(h - 4f * density, baseH * scaleY);
        float cy = h / 2f;
        // Compress against the pill ends rather than poking out:
        // clamp the edges, so an overshoot into the wall squashes.
        float left = Math.max(inset, centerX - indW / 2f);
        float right = Math.min(w - inset, centerX + indW / 2f);
        indicatorRect.set(left, cy - indH / 2f, right, cy + indH / 2f);
        float r = indH / 2f;
        canvas.save();
        canvas.clipPath(pillPath);
        // Lean into the travel: top lags behind the motion.
        float lean = 0.08f * clamp(posVel * Math.signum(step == 0f ? 1f : step)
                / 6f, -1f, 1f);
        if (lean != 0f) {
            canvas.translate(centerX, cy);
            canvas.skew(lean, 0f);
            canvas.translate(-centerX, -cy);
        }
        canvas.drawRoundRect(indicatorRect, r, r, indicatorPaint);
        canvas.restore();
        super.onDraw(canvas);
    }
}
