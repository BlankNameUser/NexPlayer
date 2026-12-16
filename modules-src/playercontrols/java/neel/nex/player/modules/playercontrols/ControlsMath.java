package neel.nex.player.modules.playercontrols;

/** Pure swipe maths, kept apart so it can be unit-tested. A swipe of
 *  one full video height moves the whole range; results always clamp,
 *  never wrap or throw. */
final class ControlsMath {
    private ControlsMath() {}

    /** New window brightness 0.01..1. {@code start < 0} (unknown or
     *  "follow system") begins at 0.5. */
    static float brightness(float start, float fraction) {
        float base = start < 0 ? 0.5f : start;
        return Math.max(0.01f, Math.min(1f, base + fraction));
    }

    /** New stream volume 0..max; 0 when the stream has no range. */
    static int volume(int start, int max, float fraction) {
        if (max <= 0) return 0;
        int v = Math.round(start + fraction * max);
        return Math.max(0, Math.min(max, v));
    }

    /** Volume as 0..1 for the level bar; 0 when max is 0. */
    static float volumeLevel(int vol, int max) {
        return max <= 0 ? 0f : vol / (float) max;
    }
}
