package neel.nex.player;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.FrameLayout;

/** 4.1: a FrameLayout that is always 16:9 of its width — the grid
 *  tile thumbnail (design §4.7). */
public class AspectFrameLayout extends FrameLayout {
    public AspectFrameLayout(Context c) { super(c); }
    public AspectFrameLayout(Context c, AttributeSet a) { super(c, a); }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int w = View.MeasureSpec.getSize(widthSpec);
        super.onMeasure(widthSpec, View.MeasureSpec.makeMeasureSpec(w * 9 / 16, View.MeasureSpec.EXACTLY));
    }
}
