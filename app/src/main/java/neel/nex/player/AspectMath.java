package neel.nex.player;

/** Pure aspect-mode geometry, unit-tested.
 *
 *  Modes (cycle order in PlayerStateChunk.ASPECTS):
 *  0 Fit  — whole picture at source aspect, fitted inside screen.
 *  1 Fill — source aspect scaled to COVER screen (overflow cropped,
 *           returned size may exceed the screen on one axis).
 *  2 16:9 — picture forced to a 16:9 display aspect (VLC aspect
 *           override), fitted inside screen. Distinct from Fit and
 *           Fill whenever the source is not already 16:9. */
final class AspectMath {
    static final int MODE_FIT = 0;
    static final int MODE_FILL = 1;
    static final int MODE_16_9 = 2;
    static final float RATIO_16_9 = 16f / 9f;

    private AspectMath() {}

    /** Displayed picture size {width, height} for a screen of
     *  screenW x screenH and a source aspect width/height. */
    static float[] pictureSize(float screenW, float screenH,
                               float sourceAspect, int mode) {
        if (screenW <= 0 || screenH <= 0 || sourceAspect <= 0) {
            return new float[]{0f, 0f};
        }
        float aspect = mode == MODE_16_9 ? RATIO_16_9 : sourceAspect;
        float screenAspect = screenW / screenH;
        boolean widthLimited = mode == MODE_FILL
                ? aspect < screenAspect   // cover: height overflows
                : aspect > screenAspect;  // fit inside: bars top/bottom
        if (widthLimited) {
            return new float[]{screenW, screenW / aspect};
        }
        return new float[]{screenH * aspect, screenH};
    }
}
