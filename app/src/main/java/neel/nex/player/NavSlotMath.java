package neel.nex.player;

/**
 * Bottom-pill visual-slot coordinates (6.0.3). The jelly
 * indicator used to travel in LOGICAL tab units, so with
 * a tab hidden (Videos/Modules) one visual step was two
 * logical units: the same spring then moved at half the
 * pixel speed and eased differently than between shown
 * tabs — Network felt right, Home/Modules/hidden combos
 * felt glitchy or teleported.
 *
 * Slot coordinate u: tab i sits at
 *   u_i = (sum of weights before i) + weight_i / 2
 * with weight 1 shown / 0 hidden (fractional mid-toggle).
 * Adjacent VISIBLE tabs are always exactly 1u apart,
 * hidden or not, so one spring gives one identical
 * animation for every tab pair. Pure and tested; the
 * view only converts at its edges (handover/drag stay in
 * logical units for BottomNav).
 */
final class NavSlotMath {
    private NavSlotMath() {}

    static float total(float[] weights) {
        float t = 0f;
        if (weights != null) for (float w : weights) t += clampW(w);
        return t;
    }

    /** Slot centre of one logical tab. A hidden tab sits
     *  on the boundary between its visible neighbours. */
    static float uForTab(float[] weights, int tab) {
        if (weights == null || weights.length == 0) return 0f;
        int t = Math.max(0, Math.min(tab, weights.length - 1));
        float u = 0f;
        for (int i = 0; i < t; i++) u += clampW(weights[i]);
        return u + clampW(weights[t]) / 2f;
    }

    /** Logical position (tab units, fractional from a drag
     *  or handover) -> slot coordinate, piecewise-linear
     *  between tab centres. */
    static float uForLogical(float[] weights, float logical) {
        if (weights == null || weights.length == 0) return 0f;
        float p = Math.max(0f,
                Math.min(logical, weights.length - 1f));
        int i = Math.min((int) Math.floor(p),
                weights.length - 2);
        if (i < 0) return uForTab(weights, 0);
        float f = p - i;
        float a = uForTab(weights, i);
        return a + (uForTab(weights, i + 1) - a) * f;
    }

    /** Slot coordinate -> logical position (inverse of
     *  uForLogical). A u exactly on a hidden tab's
     *  boundary maps to that hidden tab; callers snap to
     *  the nearest selectable tab. */
    static float logicalForU(float[] weights, float u) {
        if (weights == null || weights.length == 0) return 0f;
        float lo = uForTab(weights, 0);
        float hi = uForTab(weights, weights.length - 1);
        float c = Math.max(lo, Math.min(u, hi));
        for (int i = 0; i < weights.length - 1; i++) {
            float a = uForTab(weights, i);
            float b = uForTab(weights, i + 1);
            if (c >= a && c <= b) {
                if (b - a < 0.0001f) return i + 0.5f;
                return i + (c - a) / (b - a);
            }
        }
        return weights.length - 1f;
    }

    /** du/dlogical at a logical position: converts a
     *  velocity between logical units/second (handover)
     *  and slot units/second (spring/drag). */
    static float velocityScale(float[] weights, float logical) {
        if (weights == null || weights.length < 2) return 1f;
        float p = Math.max(0f,
                Math.min(logical, weights.length - 1.001f));
        int i = (int) Math.floor(p);
        float d = uForTab(weights, i + 1) - uForTab(weights, i);
        return d < 0.0001f ? 0.5f : d;
    }

    private static float clampW(float w) {
        return Math.max(0f, Math.min(1f, w));
    }
}
