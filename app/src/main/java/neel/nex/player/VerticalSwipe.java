package neel.nex.player;

/** 5.1: recognises a one-finger vertical swipe on the video for
 *  module player controls (brightness/volume). Pure geometry, so the
 *  rules are unit-tested:
 *  - a swipe can't start within {@code edge} of any side of the
 *    video, so the system back and notification gestures win;
 *  - once the finger passes the touch slop, the drag is a swipe only
 *    if it is more vertical than horizontal; otherwise it is refused
 *    for the rest of that gesture;
 *  - the side is the half where the finger went down;
 *  - fraction is the upward travel since touch-down in video heights,
 *    clamped to -1..1. */
final class VerticalSwipe {
    static final int NONE = 0, STARTED = 1, MOVED = 2;
    static final int LEFT = 0, RIGHT = 1;

    private final float width, height, edge, slop;
    private float downX, downY, lastY;
    private boolean eligible, active, refused;

    VerticalSwipe(float width, float height, float edge, float slop) {
        this.width = width;
        this.height = Math.max(1f, height);
        this.edge = edge;
        this.slop = slop;
    }

    void down(float x, float y) {
        downX = x;
        downY = lastY = y;
        active = refused = false;
        eligible = x >= edge && x <= width - edge && y >= edge && y <= height - edge;
    }

    int move(float x, float y) {
        lastY = y;
        if (active) return MOVED;
        if (!eligible || refused) return NONE;
        float dx = Math.abs(x - downX), dy = Math.abs(y - downY);
        if (Math.hypot(dx, dy) < slop) return NONE;
        if (dy <= dx) { refused = true; return NONE; }
        active = true;
        return STARTED;
    }

    boolean active() { return active; }

    int side() { return downX < width / 2f ? LEFT : RIGHT; }

    float fraction() {
        float f = (downY - lastY) / height;
        return Math.max(-1f, Math.min(1f, f));
    }
}
