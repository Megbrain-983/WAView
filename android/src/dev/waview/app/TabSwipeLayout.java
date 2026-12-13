package dev.waview.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import java.util.function.BooleanSupplier;

/** Translates pre-laid-out dashboard pages on the display's animation clock. */
final class TabSwipeLayout extends FrameLayout {
    interface Listener {
        void progress(float tab);
        void settled(int tab);
    }

    private final BooleanSupplier canSwipe;
    private final Listener listener;
    private final int touchSlop, minVelocity, maxVelocity;
    private final float flingDistance;
    private VelocityTracker velocity;
    private ValueAnimator animator;
    private int selected, target;
    private float position, downX, downY, downPosition;
    private boolean tracking, dragging, ownsTouch, moving;

    TabSwipeLayout(Context context, BooleanSupplier canSwipe, Listener listener) {
        super(context);
        this.canSwipe = canSwipe;
        this.listener = listener;
        ViewConfiguration configuration = ViewConfiguration.get(context);
        float density = getResources().getDisplayMetrics().density;
        touchSlop = configuration.getScaledTouchSlop();
        minVelocity = Math.max(configuration.getScaledMinimumFlingVelocity(), Math.round(350 * density));
        maxVelocity = configuration.getScaledMaximumFlingVelocity();
        flingDistance = Math.max(2 * touchSlop, 20 * density);
        setClipChildren(true);
    }

    boolean isMoving() { return moving; }

    View selectedPage() { return getChildAt(selected); }

    void showImmediately(int tab) {
        stopAnimator();
        releaseVelocity();
        ownsTouch = false;
        moving = false;
        selected = target = tab;
        updatePosition(tab);
        updateAccessibility();
    }

    void moveTo(int tab) {
        releaseVelocity();
        settle(tab, 0);
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        updatePosition(position);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            releaseVelocity();
            ownsTouch = false;
            tracking = canSwipe.getAsBoolean() && getWidth() > 0;
            if (tracking) {
                ownsTouch = animator != null;
                stopAnimator();
                downPosition = position;
                downX = event.getX();
                downY = event.getY();
                velocity = VelocityTracker.obtain();
                velocity.addMovement(event);
                if (ownsTouch) return true;
            }
            return super.dispatchTouchEvent(event) || tracking;
        }

        if ((action == MotionEvent.ACTION_CANCEL || event.getPointerCount() != 1 || !canSwipe.getAsBoolean())
                && (tracking || ownsTouch)) {
            boolean handled = ownsTouch;
            if (tracking && handled) settle(dragging ? selected : target, 0);
            releaseVelocity();
            if (action == MotionEvent.ACTION_CANCEL) ownsTouch = false;
            return handled || super.dispatchTouchEvent(event);
        }

        if (tracking) {
            velocity.addMovement(event);
            float dx = event.getX() - downX;
            if (action == MotionEvent.ACTION_MOVE) {
                if (!dragging) {
                    float dy = Math.abs(event.getY() - downY);
                    if (Math.abs(dx) > touchSlop && Math.abs(dx) > dy * 1.25f) {
                        if (!ownsTouch) {
                            MotionEvent cancel = MotionEvent.obtain(event);
                            cancel.setAction(MotionEvent.ACTION_CANCEL);
                            super.dispatchTouchEvent(cancel);
                            cancel.recycle();
                        }
                        ownsTouch = dragging = moving = true;
                        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    } else if (dy > touchSlop) {
                        if (ownsTouch) settle(target, 0);
                        releaseVelocity();
                    }
                }
                if (dragging) updatePosition(dragPosition(dx));
            } else if (action == MotionEvent.ACTION_UP) {
                if (dragging) {
                    updatePosition(dragPosition(dx));
                    velocity.computeCurrentVelocity(1000, maxVelocity);
                    float speed = -velocity.getXVelocity() * direction();
                    int next = Math.round(position);
                    if (Math.abs(dx) >= flingDistance && Math.abs(speed) >= minVelocity) {
                        next = speed > 0 ? (int) Math.floor(position + 0.001f) + 1
                                : (int) Math.ceil(position - 0.001f) - 1;
                    }
                    settle(Math.max(firstReachable(), Math.min(lastReachable(), next)), speed);
                } else if (ownsTouch) {
                    settle(target, 0);
                }
                releaseVelocity();
            }
        }

        if (ownsTouch) {
            if (action == MotionEvent.ACTION_UP) ownsTouch = false;
            return true;
        }
        return super.dispatchTouchEvent(event);
    }

    private int firstReachable() {
        return Math.max(0, Math.min(selected - 1, (int) Math.floor(downPosition)));
    }

    private int lastReachable() {
        return Math.min(getChildCount() - 1, Math.max(selected + 1, (int) Math.ceil(downPosition)));
    }

    private float dragPosition(float dx) {
        float next = downPosition - dx * direction() / getWidth();
        return Math.max(firstReachable(), Math.min(lastReachable(), next));
    }

    private int direction() { return getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -1 : 1; }

    private void updatePosition(float next) {
        position = next;
        int step = getWidth() * direction();
        for (int i = 0; i < getChildCount(); i++) {
            // An entirely clipped page can stay parked just outside the viewport.
            float offset = Math.max(-1, Math.min(1, i - next));
            getChildAt(i).setTranslationX(offset * step);
        }
        listener.progress(next);
    }

    private void updateAccessibility() {
        for (int i = 0; i < getChildCount(); i++) {
            ViewGroup child = (ViewGroup) getChildAt(i);
            boolean current = i == selected;
            child.setImportantForAccessibility(current ? IMPORTANT_FOR_ACCESSIBILITY_AUTO
                    : IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            child.setDescendantFocusability(current ? FOCUS_AFTER_DESCENDANTS : FOCUS_BLOCK_DESCENDANTS);
        }
    }

    private void settle(int tab, float pixelsPerSecond) {
        stopAnimator();
        target = tab;
        float distance = (tab - position) * getWidth();
        if (Math.abs(distance) < 1 || !ValueAnimator.areAnimatorsEnabled()) {
            finishSettle(tab);
            return;
        }
        moving = true;
        float speedTowardTarget = Math.max(0, Math.signum(distance) * pixelsPerSecond);
        long duration = speedTowardTarget > minVelocity
                ? Math.round(1150 * Math.abs(distance) / speedTowardTarget)
                : Math.round(120 + 95 * Math.min(1, Math.abs(tab - position)));
        duration = Math.max(85, Math.min(225, duration));
        // Match release velocity when possible, with a zero terminal slope.
        float slope = speedTowardTarget > minVelocity
                ? Math.max(1.2f, Math.min(3, speedTowardTarget * duration / (1000 * Math.abs(distance))))
                : 2.4f;
        animator = ValueAnimator.ofFloat(position, tab);
        animator.setDuration(duration);
        animator.setInterpolator(t -> t * (slope + t * ((3 - 2 * slope) + t * (slope - 2))));
        animator.addUpdateListener(value -> updatePosition((float) value.getAnimatedValue()));
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (animator != animation) return;
                animator = null;
                finishSettle(tab);
            }
        });
        animator.start();
    }

    private void finishSettle(int tab) {
        moving = false;
        selected = tab;
        updatePosition(tab);
        updateAccessibility();
        listener.settled(tab);
    }

    private void stopAnimator() {
        if (animator == null) return;
        ValueAnimator running = animator;
        animator = null;
        running.cancel();
    }

    private void releaseVelocity() {
        tracking = dragging = false;
        if (velocity != null) {
            velocity.recycle();
            velocity = null;
        }
    }

    @Override protected void onDetachedFromWindow() {
        stopAnimator();
        releaseVelocity();
        super.onDetachedFromWindow();
    }

}
