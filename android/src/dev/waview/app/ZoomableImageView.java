package dev.waview.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.drawable.Drawable;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.ImageView;

/** Lightweight photo zoom and pan for the saved-media viewer. */
final class ZoomableImageView extends ImageView {
    private static final float MIN_ZOOM = 1f;
    private static final float DOUBLE_TAP_ZOOM = 2.5f;
    private static final float MAX_ZOOM = 5f;

    private final Matrix matrix = new Matrix();
    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector gestureDetector;
    private float zoom = MIN_ZOOM;
    private float panX;
    private float panY;
    private boolean multiTouch;

    boolean isAtFit() {
        return zoom == MIN_ZOOM;
    }

    ZoomableImageView(Context context, Bitmap bitmap) {
        super(context);
        setScaleType(ScaleType.MATRIX);
        setImageBitmap(bitmap);
        setContentDescription("Saved photo. Pinch to zoom, double-tap to zoom or reset, and drag to pan.");
        setOnClickListener(view -> toggleZoomAt(getWidth() / 2f, getHeight() / 2f));
        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector detector) {
                zoomBy(detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                return true;
            }
        });
        scaleDetector.setQuickScaleEnabled(false);
        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent event) { return true; }

            @Override public boolean onScroll(MotionEvent start, MotionEvent current,
                                              float distanceX, float distanceY) {
                if (multiTouch || zoom <= MIN_ZOOM) return false;
                panBy(-distanceX, -distanceY);
                return true;
            }

            @Override public boolean onDoubleTap(MotionEvent event) {
                if (!multiTouch) toggleZoomAt(event.getX(), event.getY());
                return true;
            }
        });
        gestureDetector.setIsLongpressEnabled(false);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) multiTouch = false;
        if (event.getPointerCount() > 1) multiTouch = true;
        scaleDetector.onTouchEvent(event);
        gestureDetector.onTouchEvent(event);
        return true;
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        updateMatrix();
    }

    private void resetZoom() {
        zoom = MIN_ZOOM;
        panX = 0;
        panY = 0;
        updateMatrix();
    }

    private void zoomBy(float factor, float focusX, float focusY) {
        if (!Float.isFinite(factor) || factor <= 0 || getDrawable() == null) return;
        zoomTo(zoom * factor, focusX, focusY);
    }

    private void zoomTo(float requested, float focusX, float focusY) {
        float next = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, requested));
        if (next == MIN_ZOOM) {
            resetZoom();
            return;
        }
        if (next == zoom) return;
        float ratio = next / zoom;
        panX = (focusX - getWidth() / 2f - panX) * (1f - ratio) + panX;
        panY = (focusY - getHeight() / 2f - panY) * (1f - ratio) + panY;
        zoom = next;
        updateMatrix();
    }

    private void panBy(float dx, float dy) {
        if (zoom <= MIN_ZOOM) return;
        panX += dx;
        panY += dy;
        updateMatrix();
    }

    private void toggleZoomAt(float x, float y) {
        if (zoom <= MIN_ZOOM) zoomTo(DOUBLE_TAP_ZOOM, x, y);
        else resetZoom();
    }

    private float fitScale(Drawable drawable) {
        if (getWidth() <= 0 || getHeight() <= 0 || drawable.getIntrinsicWidth() <= 0
                || drawable.getIntrinsicHeight() <= 0) return 0;
        return Math.min(getWidth() / (float) drawable.getIntrinsicWidth(),
                getHeight() / (float) drawable.getIntrinsicHeight());
    }

    private void updateMatrix() {
        Drawable drawable = getDrawable();
        if (drawable == null || getWidth() <= 0 || getHeight() <= 0) return;
        float fit = fitScale(drawable);
        if (fit <= 0) return;
        float scale = fit * zoom;
        float width = drawable.getIntrinsicWidth() * scale;
        float height = drawable.getIntrinsicHeight() * scale;
        panX = clamp(panX, Math.max(0, (width - getWidth()) / 2f));
        panY = clamp(panY, Math.max(0, (height - getHeight()) / 2f));
        float left = (getWidth() - width) / 2f + panX;
        float top = (getHeight() - height) / 2f + panY;
        matrix.setScale(scale, scale);
        matrix.postTranslate(left, top);
        setImageMatrix(matrix);
    }

    private static float clamp(float value, float limit) {
        return Math.max(-limit, Math.min(limit, value));
    }
}
