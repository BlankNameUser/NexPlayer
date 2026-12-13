package neel.nex.player;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.MotionEvent;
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
abstract class JellyTouchChunk extends JellySlideChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void cancelTabAnimators();
    protected abstract boolean isTabSelectable(int tab);
    protected JellyTouchChunk(Context ctx, AttributeSet attrs) { super(ctx, attrs); }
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

    protected int selectableCount() {
        int n = 0;
        for (int i = 0; i < getChildCount(); i++) if (isTabSelectable(i)) n++;
        return n;
    }

    /** Tab-unit position under an x coordinate (RTL-safe). Piecewise
     *  inverse of centerForPos(): with Videos hidden its segment is
     *  the Home/Network boundary, so the drag position crosses it
     *  smoothly and nearestSelectableTab() lands on a real tab. */
    protected float posAtX(float x) {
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
    protected float centerForPos(float p) {
        int n = getChildCount();
        if (n == 0) return getWidth() / 2f;
        float clamped = clamp(p, 0f, n - 1f);
        int i = Math.min((int) Math.floor(clamped), n - 2);
        if (i < 0) return tabCenterX(0);
        float f = clamped - i;
        return tabCenterX(i) + (tabCenterX(i + 1) - tabCenterX(i)) * f;
    }

    // ---- geometry -------------------------------------------------------

    protected float tabCenterX(int tab) {
        View child = getChildAt(tab);
        if (child == null) return getWidth() / 2f;
        return child.getLeft() + child.getWidth() / 2f;
    }

    /** Signed overall direction (negative in RTL); only its sign is
     *  used now (panel drift / lean), centres come from centerForPos. */
    protected float tabStepX() {
        int n = getChildCount();
        if (n < 2) return 0f;
        return (tabCenterX(n - 1) - tabCenterX(0)) / (n - 1);
    }

    protected static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    protected static int clampInt(int v, int lo, int hi) {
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
        cancelTabAnimators();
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
