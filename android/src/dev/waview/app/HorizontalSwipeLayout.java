package dev.waview.app;

import android.content.Context;
import android.view.MotionEvent;
import android.widget.FrameLayout;

import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** Recognizes a horizontal swipe without interfering with vertical or multi-finger gestures. */
final class HorizontalSwipeLayout extends FrameLayout {
    private final float threshold;
    private final BooleanSupplier canSwipe;
    private final IntConsumer move;
    private boolean tracking;
    private float startX, startY;

    HorizontalSwipeLayout(Context context, float threshold, BooleanSupplier canSwipe, IntConsumer move) {
        super(context);
        this.threshold = threshold;
        this.canSwipe = canSwipe;
        this.move = move;
        setClipChildren(true);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            tracking = canSwipe.getAsBoolean();
            startX = event.getX();
            startY = event.getY();
        } else if (action == MotionEvent.ACTION_CANCEL || event.getPointerCount() > 1) {
            tracking = false;
        }
        float dy = Math.abs(event.getY() - startY);
        if (dy > threshold) tracking = false;
        if (action == MotionEvent.ACTION_UP && tracking) {
            tracking = false;
            float dx = event.getX() - startX;
            if (canSwipe.getAsBoolean() && Math.abs(dx) >= threshold && Math.abs(dx) > dy * 1.5f) {
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
                move.accept(dx < 0 ? 1 : -1);
                return true;
            }
        }
        return super.dispatchTouchEvent(event) || tracking;
    }
}
