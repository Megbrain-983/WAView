package dev.waview.app;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.VideoView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

final class MediaSwipeProbe {
    private static final String CHAT = "Synthetic swipe";
    private static final String KEY = "swipe";
    private static final String APP = "com.whatsapp";

    private MediaSwipeProbe() {}

    static void run(Instrumentation probe) throws Exception {
        Context context = probe.getTargetContext();
        MessageStore store = MessageStore.get(context);
        File dir = new File(context.getFilesDir(), "media");
        Files.createDirectories(dir.toPath());
        File red = photo(dir, 910001, 0xffff0000);
        File blue = photo(dir, 910002, 0xff0000ff);
        File video = new File(dir, "media-910003.bin");
        File saved = new File(context.getCacheDir(), "swipe-export.bin");
        try (InputStream in = context.getAssets().open("playback.mp4")) {
            Files.copy(in, video.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        List<MessageStore.Preview> rows = new ArrayList<>();
        for (int i = 0; i < 105; i++) {
            rows.add(row("swipe-gallery", APP, "grid " + i, 1000 + i, red, "image/jpeg"));
        }
        rows.add(row(KEY, APP, "include blue", 904, blue, "image/jpeg"));
        rows.add(row(KEY, APP, "include video", 904, video, "video/mp4"));
        rows.add(row(KEY, APP, "filtered out", 903, blue, "image/jpeg"));
        rows.add(row(KEY, APP, "include missing", 902, new File(dir, "media-910004.bin"), "image/jpeg"));
        rows.add(row(KEY, APP, "include unsupported", 902, red, "application/pdf"));
        rows.add(row(KEY, "com.whatsapp.w4b", "include other app", 901, blue, "image/jpeg"));
        rows.add(row(KEY, APP, "include red", 900, red, "image/jpeg"));
        store.save(rows);

        MediaSequence gallery = MediaSequence.gallery(MessageStore.AttachmentType.PHOTO,
                MessageStore.Availability.SAVED);
        List<MessageStore.Preview> first = store.attachments(gallery.type, gallery.availability, null, 100);
        MessageStore.Preview boundary = first.get(99);
        MessageStore.Preview older = store.neighboringMedia(gallery, boundary.pageKey, true);
        require(older.messageTime == boundary.messageTime - 1, "Gallery swipe stopped at a loaded page");
        require(store.neighboringMedia(gallery, older.pageKey, false).pageKey.id == boundary.pageKey.id,
                "Previous gallery item was out of order");
        MessageStore.Preview blueRow = store.find("include blue", 0).get(0);
        MediaSequence history = MediaSequence.history("notification", APP, KEY, CHAT, "include");
        MessageStore.Preview redRow = store.neighboringMedia(history, blueRow.pageKey, true);
        require(redRow != null && redRow.messageTime == 900, "Chat neighbor escaped search, scope or availability");
        require(store.neighboringMedia(gallery, blueRow.pageKey, false).messageTime >= 1000,
                "Gallery photo filter included a video at a tied timestamp");

        Instrumentation.ActivityMonitor viewerMonitor = probe.addMonitor(
                MediaViewerActivity.class.getName(), null, false);
        Activity initial = probe.startActivitySync(MediaViewerActivity.intent(context, blueRow, history)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK));
        IntentFilter createDocument = new IntentFilter(Intent.ACTION_CREATE_DOCUMENT);
        createDocument.addCategory(Intent.CATEGORY_OPENABLE);
        createDocument.addDataType("*/*");
        Instrumentation.ActivityMonitor picker = probe.addMonitor(createDocument,
                new Instrumentation.ActivityResult(Activity.RESULT_OK, new Intent().setData(
                        Uri.parse("content://dev.waview.probe.media/swipe-export.bin"))), true);
        try {
            awaitNavigation(probe, initial, true, true);
            View photo = onMain(probe, () -> view(initial, ZoomableImageView.class));
            require(photo != null, "Initial photo was not displayed");
            verifyCanceledDrag(probe, initial);
            onMain(probe, () -> photo.performClick());
            swipe(probe, initial, true);
            require(onMain(probe, () -> view(initial, ZoomableImageView.class)) == photo,
                    "Zoomed photo drag changed items");
            onMain(probe, () -> photo.performClick());

            swipe(probe, initial, true);
            awaitNavigation(probe, initial, true, false);
            View last = onMain(probe, () -> view(initial, ZoomableImageView.class));
            require(last != null && last != photo, "Left swipe did not open the next photo");
            swipe(probe, initial, true);
            require(onMain(probe, () -> view(initial, ZoomableImageView.class)) == last,
                    "Last photo looped");

            onMain(probe, () -> { initial.recreate(); return null; });
            GalleryProbe.await(() -> onMain(probe, () -> initial.isDestroyed()
                    && viewerMonitor.getLastActivity() != initial
                    && viewerMonitor.getLastActivity() != null), "Viewer did not recreate");
            Activity recreated = viewerMonitor.getLastActivity();
            awaitNavigation(probe, recreated, true, false);
            onMain(probe, () -> view(recreated, "Save media").performClick());
            require(picker.getHits() == 1, "Save media did not request a destination");
            GalleryProbe.await(() -> saved.length() == red.length(), "Synthetic export was not delivered");
            require(Arrays.equals(Files.readAllBytes(saved.toPath()), Files.readAllBytes(red.toPath())),
                    "Save media did not export the selected photo after recreation");

            swipe(probe, recreated, false);
            awaitNavigation(probe, recreated, true, true);
            swipe(probe, recreated, false);
            awaitNavigation(probe, recreated, false, true);
            GalleryProbe.await(() -> onMain(probe, () -> {
                SeekBar seek = view(recreated, SeekBar.class);
                return seek != null && seek.isEnabled();
            }), "Video did not prepare");
            VideoView player = onMain(probe, () -> view(recreated, VideoView.class));
            onMain(probe, () -> view(recreated, SeekBar.class).onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT,
                    new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT)));
            require(onMain(probe, () -> view(recreated, SeekBar.class).getProgress()) > 0,
                    "Video seek did not change position");
            swipe(probe, recreated, false);
            require(onMain(probe, () -> view(recreated, VideoView.class)) == player, "First video looped");
            onMain(probe, () -> view(recreated, "Next media").performClick());
            awaitNavigation(probe, recreated, true, true);
            require(onMain(probe, () -> view(recreated, VideoView.class)) == null, "Previous video remained attached");
        } finally {
            probe.removeMonitor(picker);
            Activity current = viewerMonitor.getLastActivity();
            probe.removeMonitor(viewerMonitor);
            probe.runOnMainSync((current == null ? initial : current)::finish);
            Files.deleteIfExists(saved.toPath());
        }
    }

    private static File photo(File dir, int id, int color) throws Exception {
        File file = new File(dir, "media-" + id + ".bin");
        Bitmap bitmap = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(color);
        try (FileOutputStream output = new FileOutputStream(file)) {
            require(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output), "Photo fixture encoding failed");
        } finally {
            bitmap.recycle();
        }
        return file;
    }

    private static MessageStore.Preview row(String key, String app, String body, long time, File file, String mime) {
        return new MessageStore.Preview(key, app, CHAT, "Fixture", body, time, time,
                file.getPath(), mime, "notification");
    }

    private static void awaitNavigation(Instrumentation probe, Activity activity, boolean previous, boolean next) {
        GalleryProbe.await(() -> onMain(probe, () -> {
            Button before = view(activity, "Previous media");
            Button after = view(activity, "Next media");
            Button save = view(activity, "Save media");
            return before != null && after != null && save != null && save.isEnabled()
                    && before.isEnabled() == previous && after.isEnabled() == next;
        }), "Unexpected media navigation state");
    }

    static void verifyCanceledDrag(Instrumentation probe, Activity activity) {
        AtomicBoolean moved = new AtomicBoolean();
        probe.runOnMainSync(() -> {
            HorizontalSwipeLayout layout = GalleryProbe.findView(activity.getWindow().getDecorView(),
                    HorizontalSwipeLayout.class);
            float x = layout.getWidth() / 2f;
            float distance = 40 * layout.getResources().getDisplayMetrics().density;
            long start = SystemClock.uptimeMillis();
            touch(layout, MotionEvent.ACTION_DOWN, start, start, x);
            touch(layout, MotionEvent.ACTION_MOVE, start, start + 50, x - distance);
            moved.set(layout.getChildAt(0).getTranslationX() < 0 || !ValueAnimator.areAnimatorsEnabled());
            touch(layout, MotionEvent.ACTION_CANCEL, start, start + 80, x - distance);
        });
        require(moved.get(), "Page content did not follow the drag");
        GalleryProbe.await(() -> {
            AtomicBoolean settled = new AtomicBoolean();
            probe.runOnMainSync(() -> {
                HorizontalSwipeLayout layout = GalleryProbe.findView(activity.getWindow().getDecorView(),
                        HorizontalSwipeLayout.class);
                settled.set(layout.getChildAt(0).getTranslationX() == 0);
            });
            return settled.get();
        }, "Canceled drag did not settle");
    }

    static void swipe(Instrumentation probe, Activity activity, boolean left) {
        onMain(probe, () -> {
            View stage = view(activity, HorizontalSwipeLayout.class);
            float start = stage.getWidth() * (left ? 0.8f : 0.2f);
            float end = stage.getWidth() - start;
            long time = SystemClock.uptimeMillis();
            touch(stage, MotionEvent.ACTION_DOWN, time, time, start);
            touch(stage, MotionEvent.ACTION_MOVE, time, time + 60, (start + end) / 2);
            touch(stage, MotionEvent.ACTION_UP, time, time + 120, end);
            return null;
        });
    }

    private static void touch(View stage, int action, long down, long at, float x) {
        MotionEvent event = MotionEvent.obtain(down, at, action, x, stage.getHeight() / 2f, 0);
        try {
            stage.dispatchTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    private static <T extends View> T view(Activity activity, Class<T> type) {
        return GalleryProbe.findView(activity.getWindow().getDecorView(), type);
    }

    private static Button view(Activity activity, String label) {
        return button(activity.getWindow().getDecorView(), label);
    }

    private static Button button(View view, String label) {
        if (view instanceof Button && (label.contentEquals(((Button) view).getText())
                || label.equals(view.getContentDescription()))) return (Button) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                Button result = button(group.getChildAt(i), label);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static <T> T onMain(Instrumentation probe, Supplier<T> read) {
        AtomicReference<T> result = new AtomicReference<>();
        probe.runOnMainSync(() -> result.set(read.get()));
        return result.get();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
