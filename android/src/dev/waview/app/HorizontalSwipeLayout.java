package dev.waview.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

/** Recognizes a horizontal swipe without interfering with vertical or multi-finger gestures. */
final class HorizontalSwipeLayout extends FrameLayout {
    private final float threshold;
    private final float touchSlop;
    private final BooleanSupplier canSwipe;
    private final IntConsumer move;
    private boolean tracking, dragging;
    private Predicate<View> followsFinger = page -> false;
    private float startX, startY;

    HorizontalSwipeLayout(Context context, float threshold, BooleanSupplier canSwipe, IntConsumer move) {
        super(context);
        this.threshold = threshold;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        this.canSwipe = canSwipe;
        this.move = move;
        setClipChildren(true);
    }

    void followFinger(Predicate<View> followsFinger) {
        this.followsFinger = followsFinger;
    }

    void revealPage(int direction) {
        revealPage(getChildAt(0), direction);
    }

    void revealPage(View page, int direction) {
        if (page == null || !ValueAnimator.areAnimatorsEnabled()) return;
        page.setTranslationX(direction * threshold * 0.55f);
        page.setAlpha(0.92f);
        settle(page, 220);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            dragging = false;
            tracking = canSwipe.getAsBoolean();
            startX = event.getX();
            startY = event.getY();
        } else if (action == MotionEvent.ACTION_CANCEL || event.getPointerCount() > 1) {
            tracking = false;
        }
        float dx = event.getX() - startX;
        float dy = Math.abs(event.getY() - startY);
        boolean horizontal = Math.abs(dx) > dy * 1.5f;
        if (!dragging && dy > touchSlop && !horizontal) tracking = false;
        if (action == MotionEvent.ACTION_MOVE && tracking && horizontal
                && Math.abs(dx) > touchSlop && canSwipe.getAsBoolean()) {
            View page = getChildAt(0);
            if (page != null && followsFinger.test(page) && ValueAnimator.areAnimatorsEnabled()) {
                if (!dragging) {
                    cancelChildTouch(event);
                    page.animate().cancel();
                    page.setAlpha(1f);
                    dragging = true;
                }
                float limit = threshold * 0.65f;
                page.setTranslationX(Math.max(-limit, Math.min(limit, dx * 0.35f)));
            }
        }
        if (action == MotionEvent.ACTION_UP && tracking) {
            tracking = false;
            if (canSwipe.getAsBoolean() && Math.abs(dx) >= threshold && horizontal) {
                if (dragging) finishDrag();
                else cancelChildTouch(event);
                move.accept(dx < 0 ? 1 : -1);
                return true;
            }
        }
        if (dragging) {
            if (!tracking) finishDrag();
            return true;
        }
        return super.dispatchTouchEvent(event) || tracking;
    }

    private void cancelChildTouch(MotionEvent event) {
        MotionEvent cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
    }

    private void finishDrag() {
        dragging = false;
        View page = getChildAt(0);
        if (page != null) settle(page, 160);
    }

    private static void settle(View page, long duration) {
        page.animate().translationX(0).alpha(1f).setDuration(duration)
                .setInterpolator(new DecelerateInterpolator()).start();
    }
}
