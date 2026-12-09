package com.brouken.player;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

public class ControlsLayout extends ViewGroup {

    public interface OnRowsChangedListener {
        void onRowsChanged(int rows);
    }

    @Nullable
    private View reservedView;
    @Nullable
    private OnRowsChangedListener onRowsChangedListener;
    private int rows;
    private int count;
    private int firstRowCount;
    private int perRow;
    private int cellWidth;
    private int cellHeight;

    public ControlsLayout(Context context) {
        this(context, null);
    }

    public ControlsLayout(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    public void setReservedView(@Nullable View reservedView) {
        this.reservedView = reservedView;
    }

    public void setOnRowsChangedListener(@Nullable OnRowsChangedListener onRowsChangedListener) {
        this.onRowsChangedListener = onRowsChangedListener;
    }

    public int getCellHeight() {
        return cellHeight;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        count = 0;
        cellWidth = 0;
        cellHeight = 0;
        for (int i = 0; i < getChildCount(); i++) {
            final View child = getChildAt(i);
            if (child.getVisibility() == GONE) {
                continue;
            }
            child.measure(unspecified, unspecified);
            cellWidth = Math.max(cellWidth, child.getMeasuredWidth());
            cellHeight = Math.max(cellHeight, child.getMeasuredHeight());
            count++;
        }

        final int available = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
                ? Integer.MAX_VALUE : MeasureSpec.getSize(widthMeasureSpec);
        final int singleRowWidth = getPaddingLeft() + count * cellWidth + getPaddingRight();
        int reserved = 0;
        if (reservedView != null && reservedView.getVisibility() != GONE) {
            reserved = reservedView.getMeasuredWidth();
        }

        final int newRows;
        if (count == 0 || cellWidth == 0 || singleRowWidth + reserved <= available) {
            firstRowCount = count;
            perRow = Math.max(1, count);
            newRows = count > 0 ? 1 : 0;
            setMeasuredDimension(singleRowWidth, newRows * cellHeight);
        } else {
            final int firstRowCapacity = Math.max(1, (available - reserved - getPaddingLeft()) / cellWidth);
            newRows = (count + firstRowCapacity - 1) / firstRowCapacity;
            perRow = (count + newRows - 1) / newRows;
            firstRowCount = perRow;
            setMeasuredDimension(available, newRows * cellHeight);
        }

        if (newRows != rows) {
            rows = newRows;
            if (onRowsChangedListener != null) {
                final int notifyRows = rows;
                post(() -> onRowsChangedListener.onRowsChanged(notifyRows));
            }
        }
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        final int width = r - l;
        int index = 0;
        for (int i = 0; i < getChildCount(); i++) {
            final View child = getChildAt(i);
            if (child.getVisibility() == GONE) {
                continue;
            }
            final int row;
            final int column;
            final int rowCount;
            if (index < firstRowCount) {
                row = 0;
                column = index;
                rowCount = firstRowCount;
            } else {
                final int rest = index - firstRowCount;
                row = 1 + rest / perRow;
                column = rest % perRow;
                rowCount = Math.min(perRow, count - firstRowCount - (row - 1) * perRow);
            }
            final int rowStart = width - getPaddingRight() - rowCount * cellWidth;
            final int left = Math.max(0, rowStart) + column * cellWidth + (cellWidth - child.getMeasuredWidth()) / 2;
            final int top = row * cellHeight + (cellHeight - child.getMeasuredHeight()) / 2;
            child.layout(left, top, left + child.getMeasuredWidth(), top + child.getMeasuredHeight());
            index++;
        }
    }
}
