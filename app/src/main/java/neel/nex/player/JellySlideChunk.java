package neel.nex.player;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.util.AttributeSet;
import android.view.View;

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
 *    1-JellyTouchChunk.clamp(speed/10*0.75, -0.2, 0.2), scaleY multiplied by
 *    1-JellyTouchChunk.clamp(speed/10*0.25, -0.2, 0.2) — stretch wider and squash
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
abstract class JellySlideChunk extends JellyStateChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract boolean isTabSelectable(int tab);
    protected abstract int nearestSelectableTab(int tab);
    protected abstract int nearestSelectableTabForU(float u);
    protected JellySlideChunk(Context ctx, AttributeSet attrs) { super(ctx, attrs); }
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
            // Idempotent re-attach (Home/Modules/Settings attach
            // in onCreate AND onResume, before first layout):
            // NEVER kill a slide already heading here — neither
            // a running one nor the pending first-layout one.
            // 6.0.3 root cause: the onResume re-attach cleared
            // pendingFromPos, so those tabs teleported while
            // Network (attach once, in Browser onCreate) slid.
            if (animator != null && pos >= 0f) return;
            if (!Float.isNaN(pendingFromPos)) return;
            cancelAnimator();
            post(new Runnable() {
                @Override public void run() {
                    // A real slide may have started meanwhile.
                    if (animator == null
                            && Float.isNaN(pendingFromPos))
                        placeIndicator(tab);
                }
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
            pos = NavSlotMath.uForLogical(tabWeights(), fromPos);
            posVel = fromVel * NavSlotMath.velocityScale(
                    tabWeights(), fromPos);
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

    /** fromPos/fromVel are LOGICAL tab units (handover);
     *  converted to slot units here, once, so every tab
     *  pair — hidden tabs included — travels the same
     *  visual distance at the same speed. */
    protected void startSlide(float fromPos, float fromVel) {
        boolean keepPress = animator != null; // e.g. settling after a drag
        float[] w = tabWeights();
        pos = NavSlotMath.uForLogical(w, fromPos);
        posVel = fromVel * NavSlotMath.velocityScale(w, fromPos);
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

    protected void startAnimator() {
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

    protected boolean settled() {
        return Math.abs(pos - targetU()) < 0.002f && Math.abs(posVel) < 0.02f
                && press < 0.01f && Math.abs(pressVel) < 0.05f
                && Math.abs(scaleX - 1f) < 0.005f && Math.abs(scaleXVel) < 0.05f
                && Math.abs(scaleY - 1f) < 0.005f && Math.abs(scaleYVel) < 0.05f
                && System.currentTimeMillis() >= pressHeldUntilMs;
    }

    // Spring scratch (no per-frame allocation).
    protected float springX, springV;

    /** One spring integration step, sub-stepped for stiff springs.
     *  Result lands in springX / springV. */
    protected void spring(float x, float v, float target,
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

    protected void stepPhysics(float dt) {
        // Position.
        if (dragging) {
            pos = dragPos; // finger-driven; posVel tracked in touch
        } else {
            spring(pos, posVel, targetU(), POS_K, POS_Z, dt);
            pos = springX; posVel = springV;
        }
        // Press progress: up while travelling / dragged / held.
        boolean travelling = Math.abs(pos - targetU()) > 0.02f
                || Math.abs(posVel) > 0.3f;
        float pressTarget = (dragging || travelling
                || System.currentTimeMillis() < pressHeldUntilMs) ? 1f : 0f;
        spring(press, pressVel, pressTarget, PRESS_K, PRESS_Z, dt);
        press = JellyTouchChunk.clamp(springX, 0f, 1.15f); pressVel = springV;
        // Scale: pressed growth deformed by travel speed.
        float speed = Math.abs(posVel);
        float base = 1f + JellyTouchChunk.clamp(press, 0f, 1f) * (PRESSED_SCALE - 1f);
        float targetSX = base / (1f - JellyTouchChunk.clamp(speed / 10f * 0.75f, -0.2f, 0.2f));
        float targetSY = base * (1f - JellyTouchChunk.clamp(speed / 10f * 0.25f, -0.2f, 0.2f));
        spring(scaleX, scaleXVel, targetSX, SCALE_X_K, SCALE_X_Z, dt);
        scaleX = springX; scaleXVel = springV;
        spring(scaleY, scaleYVel, targetSY, SCALE_Y_K, SCALE_Y_Z, dt);
        scaleY = springX; scaleYVel = springV;
    }

    /** Icon+label emphasis (to 1.2) follows the indicator:
     *  each tab grows by press x proximity to the travelling
     *  indicator, so emphasis hands over smoothly instead of
     *  teleporting to the target tab on the first frame. */
    protected void applyTabScales() {
        float[] w = tabWeights();
        float p = JellyTouchChunk.clamp(press, 0f, 1f);
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            float proximity = JellyTouchChunk.clamp(
                    1f - Math.abs(pos - NavSlotMath.uForTab(w, i)),
                    0f, 1f);
            float cs = 1f + 0.2f * p * proximity;
            if (child.getScaleX() != cs) {
                child.setScaleX(cs);
                child.setScaleY(cs);
            }
        }
    }

    protected void resetTabScales() {
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).setScaleX(1f);
            getChildAt(i).setScaleY(1f);
        }
    }

    protected void placeIndicator(int tab) {
        pos = NavSlotMath.uForTab(tabWeights(), tab);
        targetTab = tab;
        posVel = 0f;
        press = 0f;
        pressVel = 0f;
        scaleX = scaleY = 1f;
        scaleXVel = scaleYVel = 0f;
        resetTabScales();
        invalidate();
    }

    protected void cancelAnimator() {
        if (animator != null) {
            ValueAnimator a = animator;
            animator = null;
            a.cancel();
        }
    }

    // ---- drag -----------------------------------------------------------
}
