package neel.nex.player;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Paint;
import android.util.AttributeSet;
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
public class JellyNavView extends JellyTouchChunk {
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

    protected boolean[] selectableTabs() {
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
        cancelTabAnimator(tab);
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
        if (tab < tabAnimators.length && tabAnimators[tab] != null
                && tabAnimTargets[tab] == targetWeight) return;
        cancelTabAnimator(tab);
        if (durationMs <= 0 || Math.abs(fromWeight - targetWeight) < 0.001f) {
            applyTabWeight(tab, targetWeight);
            return;
        }
        applyTabWeight(tab, fromWeight);
        if (tab < tabAnimTargets.length) tabAnimTargets[tab] = targetWeight;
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
                if (tab < tabAnimators.length && tabAnimators[tab] == a) {
                    tabAnimators[tab] = null;
                    tabAnimTargets[tab] = -1f;
                    applyTabWeight(tab, targetWeight);
                }
            }
            @Override public void onAnimationCancel(Animator animation) {
                if (tab < tabAnimators.length && tabAnimators[tab] == a) {
                    tabAnimators[tab] = null;
                    tabAnimTargets[tab] = -1f;
                }
            }
        });
        if (tab < tabAnimators.length) tabAnimators[tab] = a;
        a.start();
    }

    protected void cancelTabAnimator(int tab) {
        if (tab < 0 || tab >= tabAnimators.length) return;
        ValueAnimator a = tabAnimators[tab];
        if (a != null) {
            tabAnimators[tab] = null;
            tabAnimTargets[tab] = -1f;
            a.cancel();
        }
    }

    protected void cancelTabAnimators() {
        for (int i = 0; i < tabAnimators.length; i++) cancelTabAnimator(i);
    }

    /** One weight step: cell width via layout weight, content fading
     *  out before the cell gets narrow enough to squeeze it (and
     *  back in only once there is room), a whisper of inner scale.
     *  Alpha is a pure function of weight, so reversing mid-flight
     *  retraces the same path with no pop. */
    protected void applyTabWeight(int tab, float weight) {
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
        // Settled indicator stays glued to the active tab
        // while cells glide (its slot centre moves with the
        // weights); a travelling one retargets via targetU().
        if (animator == null && !dragging
                && Float.isNaN(pendingFromPos) && pos >= 0f) {
            pos = NavSlotMath.uForTab(tabWeights(), activeTab);
        }
        invalidate();
    }

    /** Nearest selectable tab to a logical tab id (a hidden
     *  landing request snaps to its closest visible neighbour). */
    @Override protected int nearestSelectableTab(int tab) {
        int best = -1;
        int bestDist = Integer.MAX_VALUE;
        for (int i = 0; i < getChildCount(); i++) {
            if (!isTabSelectable(i)) continue;
            int d = Math.abs(i - tab);
            if (d < bestDist) { bestDist = d; best = i; }
        }
        return best >= 0 ? best : 0;
    }

    /** Nearest selectable tab to a slot position (drag
     *  release): judged in slot units, so a hidden tab's
     *  boundary is never a landing spot and both neighbours
     *  are exactly half a slot away. */
    @Override protected int nearestSelectableTabForU(float u) {
        float[] w = tabWeights();
        int best = -1;
        float bestDist = Float.MAX_VALUE;
        for (int i = 0; i < getChildCount(); i++) {
            if (!isTabSelectable(i)) continue;
            float d = Math.abs(NavSlotMath.uForTab(w, i) - u);
            if (d < bestDist) { bestDist = d; best = i; }
        }
        return best >= 0 ? best : 0;
    }

    /** Show {@code tab} selected, jelly-sliding from {@code animateFrom}
     *  (another tab), or placed directly when it is -1 / the same tab. */
}
