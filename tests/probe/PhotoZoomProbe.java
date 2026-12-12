package dev.waview.app;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;

import java.io.File;
import java.io.FileOutputStream;

final class PhotoZoomProbe {
    private PhotoZoomProbe() {}

    static void run(Instrumentation instrumentation) throws Exception {
        Context context = instrumentation.getTargetContext();
        File media = new File(context.getFilesDir(), "media");
        if (!media.isDirectory() && !media.mkdirs()) throw new AssertionError("Could not create media fixture");
        File photo = new File(media, "media--" + System.currentTimeMillis() + ".bin");
        MediaViewerActivity viewer = null;
        Bitmap bitmap = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(bitmap);
            Paint paint = new Paint();
            for (int y = 0; y < bitmap.getHeight(); y += 100) {
                for (int x = 0; x < bitmap.getWidth(); x += 100) {
                    paint.setColor(((x / 100 + y / 100) & 1) == 0 ? 0xff008069 : 0xffd9fdd3);
                    canvas.drawRect(x, y, x + 100, y + 100, paint);
                }
            }
            try (FileOutputStream output = new FileOutputStream(photo)) {
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output)) {
                    throw new AssertionError("Could not encode synthetic photo");
                }
            }
            viewer = (MediaViewerActivity) instrumentation.startActivitySync(
                    new Intent(context, MediaViewerActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                            .putExtra("attachment_path", photo.getAbsolutePath())
                            .putExtra("attachment_mime", "image/jpeg"));
            MediaViewerActivity screen = viewer;
            GalleryProbe.await(() -> onMain(instrumentation, () -> {
                ZoomableImageView image = GalleryProbe.findView(screen.getWindow().getDecorView(),
                        ZoomableImageView.class);
                return image != null && image.getWidth() > 0 && image.getHeight() > 0 ? 1 : 0;
            }) == 1, "Synthetic photo did not load");

            onMain(instrumentation, () -> {
                ZoomableImageView image = GalleryProbe.findView(screen.getWindow().getDecorView(),
                        ZoomableImageView.class);
                float w = image.getWidth(), h = image.getHeight(), x = w / 2, y = h / 2;
                RectF fit = bounds(image);
                require(Math.abs(fit.centerX() - x) < 1 && Math.abs(fit.centerY() - y) < 1
                        && (Math.abs(fit.width() - w) < 1 || Math.abs(fit.height() - h) < 1)
                        && fit.width() <= w + 1 && fit.height() <= h + 1, "Photo did not fit");

                Touch touch = new Touch(image);
                float span = w * 0.9f;
                touch.pinch(x, y, span / 4, span);
                RectF enlarged = bounds(image);
                require(enlarged.width() > fit.width() * 1.1f, "Pinch did not zoom in");
                touch.doubleTap(x, y);
                require(fit.equals(bounds(image)), "Double-tap did not reset photo");
                touch.doubleTap(x, y);
                RectF zoomed = bounds(image);
                require(Math.abs(zoomed.width() / fit.width() - 2.5f) < 0.01f,
                        "Double-tap did not zoom photo");
                touch.send(MotionEvent.ACTION_DOWN, w / 4, h / 4);
                touch.send(MotionEvent.ACTION_MOVE, w * 0.55f, h * 0.55f);
                touch.send(MotionEvent.ACTION_MOVE, w * 0.95f, h * 0.95f);
                touch.send(MotionEvent.ACTION_UP, w * 0.95f, h * 0.95f);
                RectF panned = bounds(image);
                require(panned.centerX() > zoomed.centerX() + 1
                        || panned.centerY() > zoomed.centerY() + 1, "Drag did not pan photo");
                requireAxis(panned.left, panned.right, w);
                requireAxis(panned.top, panned.bottom, h);
                touch.doubleTap(x, y);
                require(fit.equals(bounds(image)), "Reset left the photo zoomed or offset");
                touch.pinch(x, y, span / 4, span);
                float beforeShrink = bounds(image).width();
                touch.pinch(x, y, span, span / 4);
                require(bounds(image).width() < beforeShrink, "Pinch did not zoom out");
                return null;
            });
        } finally {
            if (viewer != null) instrumentation.runOnMainSync(viewer::finish);
            instrumentation.waitForIdleSync();
            bitmap.recycle();
            if (!photo.delete() && photo.exists()) throw new AssertionError("Could not remove synthetic photo");
        }
    }

    private static RectF bounds(ZoomableImageView image) {
        RectF rect = new RectF(0, 0, image.getDrawable().getIntrinsicWidth(),
                image.getDrawable().getIntrinsicHeight());
        image.getImageMatrix().mapRect(rect);
        return rect;
    }

    private static void requireAxis(float start, float end, float viewport) {
        if (end - start > viewport) {
            require(start <= 1 && end >= viewport - 1, "Drag exposed space past the image edge");
        } else {
            require(Math.abs((start + end) / 2 - viewport / 2) < 1, "Image axis was not centered");
        }
    }

    private static final class Touch {
        private final ZoomableImageView image;
        private long time = SystemClock.uptimeMillis();
        private long down;

        Touch(ZoomableImageView image) { this.image = image; }

        void doubleTap(float x, float y) {
            time += 600;
            send(MotionEvent.ACTION_DOWN, x, y);
            send(MotionEvent.ACTION_UP, x, y);
            time += 50;
            send(MotionEvent.ACTION_DOWN, x, y);
            send(MotionEvent.ACTION_UP, x, y);
        }

        void pinch(float x, float y, float start, float end) {
            time += 600;
            send(MotionEvent.ACTION_DOWN, x - start / 2, y);
            sendPair(MotionEvent.ACTION_POINTER_DOWN, x, y, start);
            for (int step = 1; step <= 24; step++) {
                sendPair(MotionEvent.ACTION_MOVE, x, y, start + (end - start) * step / 24);
            }
            sendPair(MotionEvent.ACTION_POINTER_UP, x, y, end);
            send(MotionEvent.ACTION_UP, x - end / 2, y);
        }

        private void sendPair(int action, float x, float y, float span) {
            int index = action == MotionEvent.ACTION_MOVE ? 0 : 1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT;
            send(action | index, x - span / 2, y, x + span / 2);
        }

        void send(int action, float x, float y, float... otherX) {
            time += 25;
            if (action == MotionEvent.ACTION_DOWN) down = time;
            int count = 1 + otherX.length;
            MotionEvent.PointerProperties[] properties = new MotionEvent.PointerProperties[count];
            MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[count];
            for (int i = 0; i < count; i++) {
                properties[i] = new MotionEvent.PointerProperties();
                properties[i].id = i;
                properties[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
                coords[i] = new MotionEvent.PointerCoords();
                coords[i].x = i == 0 ? x : otherX[i - 1];
                coords[i].y = y;
                coords[i].pressure = 1;
                coords[i].size = 1;
            }
            MotionEvent event = MotionEvent.obtain(down, time, action, count, properties, coords,
                    0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
            try {
                image.dispatchTouchEvent(event);
            } finally {
                event.recycle();
            }
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private interface MainAction<T> { T run(); }

    private static <T> T onMain(Instrumentation instrumentation, MainAction<T> action) {
        final Object[] result = new Object[1];
        final AssertionError[] failure = new AssertionError[1];
        instrumentation.runOnMainSync(() -> {
            try {
                result[0] = action.run();
            } catch (AssertionError error) {
                failure[0] = error;
            }
        });
        if (failure[0] != null) throw failure[0];
        @SuppressWarnings("unchecked") T value = (T) result[0];
        return value;
    }
}
