package com.termux.app;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

/** Reusable wrapping action row: keeps compact button visuals while wrapping long RU/EN labels. */
final class FluxFlowLayout extends LinearLayout {
    private final Context context;

    FluxFlowLayout(Context context) {
        super(context);
        this.context = context;
        setOrientation(HORIZONTAL);
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private int rowHeight(int rowStart, int rowEnd) {
        int h = 0;
        for (int i = rowStart; i < rowEnd; i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            MarginLayoutParams lp = (MarginLayoutParams) child.getLayoutParams();
            h = Math.max(h, child.getMeasuredHeight() + lp.topMargin + lp.bottomMargin);
        }
        return h;
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int widthMode = MeasureSpec.getMode(widthMeasureSpec);
        int widthSize = MeasureSpec.getSize(widthMeasureSpec);
        if (widthMode == MeasureSpec.UNSPECIFIED) widthSize = Integer.MAX_VALUE / 4;
        int maxWidth = Math.max(0, widthSize - getPaddingLeft() - getPaddingRight());
        int x = 0, y = 0, rowStart = 0, rowW = 0, rowH = 0, maxRow = 0;
        int count = getChildCount();
        for (int i = 0; i < count; i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            MarginLayoutParams lp = (MarginLayoutParams) child.getLayoutParams();
            int available = Math.max(0, maxWidth - lp.leftMargin - lp.rightMargin);
            int childWidthSpec = lp.width > 0
                    ? MeasureSpec.makeMeasureSpec(lp.width, MeasureSpec.EXACTLY)
                    : MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST);
            child.measure(childWidthSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            int cw = child.getMeasuredWidth() + lp.leftMargin + lp.rightMargin;
            int ch = child.getMeasuredHeight() + lp.topMargin + lp.bottomMargin;
            if (rowW > 0 && rowW + cw > maxWidth) {
                maxRow = Math.max(maxRow, rowH);
                y += rowH;
                rowStart = i;
                rowW = 0;
                rowH = 0;
            }
            rowW += cw;
            rowH = Math.max(rowH, ch);
        }
        maxRow = Math.max(maxRow, rowH);
        int height = getPaddingTop() + getPaddingBottom() + y + maxRow;
        setMeasuredDimension(resolveSize(widthMode == MeasureSpec.UNSPECIFIED ? maxRow : widthSize, widthMeasureSpec), resolveSize(height, heightMeasureSpec));
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int maxWidth = Math.max(0, r - l - getPaddingLeft() - getPaddingRight());
        int x = 0, y = getPaddingTop(), rowW = 0, rowH = 0;
        int count = getChildCount();
        for (int i = 0; i < count; i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            MarginLayoutParams lp = (MarginLayoutParams) child.getLayoutParams();
            int cw = child.getMeasuredWidth() + lp.leftMargin + lp.rightMargin;
            int ch = child.getMeasuredHeight() + lp.topMargin + lp.bottomMargin;
            if (rowW > 0 && rowW + cw > maxWidth) {
                x = 0;
                y += rowH;
                rowW = 0;
                rowH = 0;
            }
            int left = getPaddingLeft() + x + lp.leftMargin;
            child.layout(left, y + lp.topMargin, left + child.getMeasuredWidth(), y + lp.topMargin + child.getMeasuredHeight());
            x += cw;
            rowW += cw;
            rowH = Math.max(rowH, ch);
        }
    }
}
