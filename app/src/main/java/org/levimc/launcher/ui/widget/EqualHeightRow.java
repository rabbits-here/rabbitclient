package org.levimc.launcher.ui.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.LinearLayout;

/**
 * Horizontal row whose children all get the height of the tallest child.
 *
 * Use it for side-by-side cards that must line up even when one card has more text.
 */
public final class EqualHeightRow extends LinearLayout {
    public EqualHeightRow(Context context) {
        super(context);
    }

    public EqualHeightRow(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public EqualHeightRow(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        int paddingY = getPaddingTop() + getPaddingBottom();
        int rowHeight = getMeasuredHeight() - paddingY;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            if (child.getMeasuredHeight() != rowHeight) {
                int childWidth = child.getMeasuredWidth();
                child.measure(MeasureSpec.makeMeasureSpec(childWidth, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(rowHeight, MeasureSpec.EXACTLY));
            }
        }
    }
}
