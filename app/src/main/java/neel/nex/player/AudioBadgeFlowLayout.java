package neel.nex.player;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayList;
import java.util.List;

/**
 * 4.1.4: the quality-badge grid. Badges flow left-to-right and wrap
 * like words, then every row is stretched so its cells share the
 * leftover width equally and the row ends flush with the panel's
 * right edge. That is the whole point: the old left-aligned,
 * sideways-scrolling row left a dead void on the right whenever the
 * badges were short (the common case) and clipped them when they
 * were long. Here short badges become a balanced grid filling the
 * width, long ones wrap to a second full-width row, and nothing
 * ever scrolls or clips. Cell text is centred by the caller.
 */
public class AudioBadgeFlowLayout extends ViewGroup {

    public AudioBadgeFlowLayout(Context context) {
        super(context);
    }

    public AudioBadgeFlowLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    private static class Row {
        final List<View> views = new ArrayList<>();
        int naturalWidth; // cells + the gaps between them
        int height;       // tallest cell, bottom margin included
    }

    private List<Row> buildRows(int availableWidth) {
        List<Row> rows = new ArrayList<>();
        Row row = new Row();
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            MarginLayoutParams lp = (MarginLayoutParams) child.getLayoutParams();
            int cellW = child.getMeasuredWidth();
            int gap = row.views.isEmpty() ? 0 : lp.getMarginStart();
            if (!row.views.isEmpty()
                    && row.naturalWidth + gap + cellW > availableWidth) {
                rows.add(row);
                row = new Row();
                gap = 0;
            }
            row.views.add(child);
            row.naturalWidth += gap + cellW;
            row.height = Math.max(row.height,
                    child.getMeasuredHeight() + lp.bottomMargin);
        }
        if (!row.views.isEmpty()) rows.add(row);
        return rows;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int available = MeasureSpec.getSize(widthMeasureSpec)
                - getPaddingLeft() - getPaddingRight();
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            MarginLayoutParams lp = (MarginLayoutParams) child.getLayoutParams();
            // Natural width first (wrap decisions), capped at the
            // full row so one huge badge ellipsises instead of
            // overflowing the panel.
            child.measure(
                    MeasureSpec.makeMeasureSpec(
                            Math.max(0, available), MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            // Stretched cells share one height per row; measuring
            // height now keeps onLayout a pure placement pass.
            if (lp.height > 0) {
                child.measure(
                        MeasureSpec.makeMeasureSpec(
                                child.getMeasuredWidth(), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(lp.height, MeasureSpec.EXACTLY));
            }
        }
        List<Row> rows = buildRows(available);
        int height = getPaddingTop() + getPaddingBottom();
        for (Row row : rows) height += row.height;
        if (!rows.isEmpty()) {
            // The last row's bottom margin is spacing to a row that
            // does not exist — don't reserve it.
            View last = rows.get(rows.size() - 1).views.get(
                    rows.get(rows.size() - 1).views.size() - 1);
            height -= ((MarginLayoutParams) last.getLayoutParams()).bottomMargin;
        }
        setMeasuredDimension(
                resolveSize(MeasureSpec.getSize(widthMeasureSpec), widthMeasureSpec),
                resolveSize(height, heightMeasureSpec));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int available = (r - l) - getPaddingLeft() - getPaddingRight();
        List<Row> rows = buildRows(available);
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        int y = getPaddingTop();
        for (Row row : rows) {
            int extra = Math.max(0, available - row.naturalWidth);
            int perCell = row.views.isEmpty() ? 0 : extra / row.views.size();
            int remainder = row.views.isEmpty() ? 0 : extra % row.views.size();
            int x = rtl ? (r - l) - getPaddingRight() : getPaddingLeft();
            for (int i = 0; i < row.views.size(); i++) {
                View child = row.views.get(i);
                MarginLayoutParams lp = (MarginLayoutParams) child.getLayoutParams();
                int gap = i == 0 ? 0 : lp.getMarginStart();
                int w = child.getMeasuredWidth() + perCell
                        + (i == row.views.size() - 1 ? remainder : 0);
                int h = child.getMeasuredHeight();
                // Re-measure at the stretched width so centred text
                // and the cell background fill the cell exactly.
                child.measure(
                        MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
                int left = rtl ? x - gap - w : x + gap;
                child.layout(left, y, left + w, y + h);
                x = rtl ? left : left + w;
            }
            y += row.height;
        }
    }

    @Override
    protected LayoutParams generateDefaultLayoutParams() {
        return new MarginLayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
    }

    @Override
    public LayoutParams generateLayoutParams(AttributeSet attrs) {
        return new MarginLayoutParams(getContext(), attrs);
    }

    @Override
    protected LayoutParams generateLayoutParams(LayoutParams p) {
        return new MarginLayoutParams(p);
    }

    @Override
    protected boolean checkLayoutParams(LayoutParams p) {
        return p instanceof MarginLayoutParams;
    }
}
