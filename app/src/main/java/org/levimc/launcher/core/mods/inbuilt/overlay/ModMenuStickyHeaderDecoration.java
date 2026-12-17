package org.levimc.launcher.core.mods.inbuilt.overlay;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

final class ModMenuStickyHeaderDecoration extends RecyclerView.ItemDecoration {

    private final ModMenuAdapter adapter;
    private final Paint background = new Paint(Paint.ANTI_ALIAS_FLAG);
    private ModMenuAdapter.GroupViewHolder headerHolder;
    private int boundPosition = RecyclerView.NO_POSITION;
    private int boundVersion = -1;

    ModMenuStickyHeaderDecoration(ModMenuAdapter adapter) {
        this.adapter = adapter;
    }

    @Override
    public void onDrawOver(@NonNull Canvas canvas, @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
        RecyclerView.LayoutManager manager = parent.getLayoutManager();
        if (!(manager instanceof LinearLayoutManager) || adapter.getItemCount() == 0) return;
        int first = ((LinearLayoutManager) manager).findFirstVisibleItemPosition();
        if (first == RecyclerView.NO_POSITION) return;
        int groupPosition = adapter.groupPositionFor(first);
        if (groupPosition == RecyclerView.NO_POSITION) return;

        int contentLeft = parent.getPaddingLeft();
        int contentWidth = parent.getWidth() - contentLeft - parent.getPaddingRight();
        if (contentWidth <= 0) return;
        int top = parent.getPaddingTop();
        View groupView = manager.findViewByPosition(groupPosition);
        if (groupView != null && groupView.getTop() >= top) return;

        if (headerHolder == null) headerHolder = adapter.createStickyGroupViewHolder(parent);
        int version = adapter.version();
        if (boundPosition != groupPosition || boundVersion != version) {
            adapter.bindStickyGroupHeader(headerHolder, groupPosition);
            boundPosition = groupPosition;
            boundVersion = version;
        }

        View header = headerHolder.itemView;
        int margin = Math.max(1, Math.round(4 * parent.getResources().getDisplayMetrics().density));
        int headerWidth = Math.max(1, contentWidth - margin * 2);
        header.measure(
                View.MeasureSpec.makeMeasureSpec(headerWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int headerHeight = header.getMeasuredHeight();
        if (headerHeight <= 0) return;

        float push = 0f;
        int nextPosition = adapter.nextGroupPosition(groupPosition);
        if (nextPosition != RecyclerView.NO_POSITION) {
            View nextView = manager.findViewByPosition(nextPosition);
            if (nextView != null) {
                int distance = nextView.getTop() - top;
                if (distance < headerHeight) push = distance - headerHeight;
            }
        }

        float drawTop = top + push;
        background.setColor(adapter.stickyHeaderBackground(parent.getContext()));
        int clipBottom = Math.max(top, parent.getHeight() - parent.getPaddingBottom());

        canvas.save();
        canvas.clipRect(0, top, parent.getWidth(), clipBottom);
        canvas.drawRect(contentLeft, drawTop, contentLeft + contentWidth, drawTop + headerHeight, background);
        canvas.translate(contentLeft + margin, drawTop);
        header.draw(canvas);
        canvas.restore();
    }
}
