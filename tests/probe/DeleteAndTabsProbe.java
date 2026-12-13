package dev.waview.app;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;

final class DeleteAndTabsProbe {
    private static final String APP = "com.whatsapp";
    private static final String CHAT = "Synthetic delete chat";
    private static final String OTHER_CHAT = "Synthetic keep chat";

    private DeleteAndTabsProbe() {}

    static void run(Instrumentation probe) throws Exception {
        Context context = probe.getTargetContext();
        MessageStore store = MessageStore.get(context);
        store.clear(); // Isolated probe database, after all tests that rely on previous fixtures.
        File shared = new File(context.getFilesDir(), "media/media-920001.bin");
        Files.createDirectories(shared.getParentFile().toPath());
        Files.write(shared.toPath(), ProbeProvider.SAMPLE);
        MessageStore.Preview delete = row(CHAT, "Delete this text", 100, shared.getPath());
        MessageStore.Preview keep = row(OTHER_CHAT, "Keep this text", 90, shared.getPath());
        store.save(Arrays.asList(delete, keep));

        Activity activity = probe.startActivitySync(new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK));
        UiAutomation automation = probe.getUiAutomation();
        try {
            awaitTab(probe, activity, "Chats");
            TabSwipeLayout pager = GalleryProbe.findView(activity.getWindow().getDecorView(), TabSwipeLayout.class);
            verifyTabTracking(probe, activity, pager);
            swipe(probe, pager, false);
            awaitTab(probe, activity, "Chats");
            swipe(probe, pager, true);
            awaitTab(probe, activity, "Media");
            swipe(probe, pager, true);
            awaitTab(probe, activity, "Settings");
            swipe(probe, pager, true);
            awaitTab(probe, activity, "Settings");
            swipe(probe, pager, false);
            awaitTab(probe, activity, "Media");

            GalleryProbe.press(automation, "Attachment actions");
            GalleryProbe.press(automation, "Delete attachment");
            GalleryProbe.pressDialog(automation, "Cancel");
            require(store.find("Delete this text", 0).get(0).mediaPath != null, "Cancel changed the attachment");
            GalleryProbe.press(automation, "Attachment actions");
            GalleryProbe.press(automation, "Delete attachment");
            GalleryProbe.pressDialog(automation, "Delete");
            GalleryProbe.await(() -> store.find("Delete this text", 0).get(0).mediaPath == null,
                    "Attachment deletion did not keep chat text");
            require(shared.exists() && store.find("Keep this text", 0).get(0).mediaPath != null,
                    "Attachment deletion removed a shared file");

            swipe(probe, pager, false);
            awaitTab(probe, activity, "Chats");
            GalleryProbe.press(automation, "Actions for " + CHAT);
            GalleryProbe.press(automation, "Delete saved conversation");
            GalleryProbe.pressDialog(automation, "Delete");
            GalleryProbe.await(() -> store.find("Delete this text", 0).isEmpty(), "Chat deletion did not remove the preview");
            require(store.find("Keep this text", 0).size() == 1, "Chat deletion removed an unrelated chat");
        } finally {
            probe.runOnMainSync(activity::finish);
        }

        require(!store.save(Collections.singletonList(delete.withMedia(null, null))), "Deleted preview replayed");
        MessageStore.Preview kept = store.find("Keep this text", 0).get(0);
        require(store.deletePreview(kept, false) && !shared.exists(), "Deleting last preview left its file");
        MessageStore.Preview newer = row(OTHER_CHAT, "New preview", 200, null);
        require(store.save(Collections.singletonList(newer)), "New messages in a deleted chat were blocked");

        File archived = new File(store.archiveDir, "backup-920001.bin");
        Files.createDirectories(archived.getParentFile().toPath());
        Files.write(archived.toPath(), ProbeProvider.SAMPLE);
        store.saveArchive(new MessageStore.Preview("archive:delete", APP, "Fixture archive", "", "Archive fixture",
                300, 300, archived.getPath(), "image/jpeg", "archive"));
        MessageStore.Preview archive = store.find("Archive fixture", 0).get(0);
        require(store.deletePreview(archive, true) && !archived.exists()
                && store.isArchiveBaseline("archive:delete"), "Deleted archive file could be captured again");
    }

    private static MessageStore.Preview row(String chat, String text, long time, String path) {
        return new MessageStore.Preview(APP + ":" + chat, APP, chat, "Fixture", text,
                time, time, path, path == null ? null : "image/jpeg", "notification");
    }

    private static void verifyTabTracking(Instrumentation probe, Activity activity, TabSwipeLayout pager) {
        View[] original = new View[3];
        probe.runOnMainSync(() -> {
            float x = pager.getWidth() * 0.7f, y = pager.getHeight() * 0.5f;
            float distance = pager.getWidth() * 0.24f;
            for (int i = 0; i < original.length; i++) original[i] = pager.getChildAt(i);
            long time = SystemClock.uptimeMillis();
            touch(pager, MotionEvent.ACTION_DOWN, time, 0, x, y);
            touch(pager, MotionEvent.ACTION_MOVE, time, 100, x - distance, y);
            require(Math.abs(original[0].getTranslationX() + distance) < 1, "Chats must follow the finger");
            require(Math.abs(original[1].getTranslationX() - (pager.getWidth() - distance)) < 1,
                    "Media must enter in the same frame");
            touch(pager, MotionEvent.ACTION_MOVE, time, 170, x - distance * 0.5f, y);
            require(Math.abs(original[0].getTranslationX() + distance * 0.5f) < 1, "Reversal must follow the finger");
            touch(pager, MotionEvent.ACTION_CANCEL, time, 180, x - distance * 0.5f, y);
        });
        awaitTab(probe, activity, "Chats");
        if (ValueAnimator.areAnimatorsEnabled()) {
            probe.runOnMainSync(() -> {
                float width = pager.getWidth(), x = width * 0.75f, y = pager.getHeight() * 0.5f;
                long time = SystemClock.uptimeMillis();
                touch(pager, MotionEvent.ACTION_DOWN, time, 0, x, y);
                touch(pager, MotionEvent.ACTION_MOVE, time, 110, x - width * 0.56f, y);
                require(isSelected(activity.getWindow().getDecorView(), "Media"), "Nav did not follow swipe progress");
                touch(pager, MotionEvent.ACTION_UP, time, 160, x - width * 0.56f, y);
                require(pager.isMoving(), "Expected unfinished settle");

                float previous = original[0].getTranslationX();
                long next = time + 180;
                touch(pager, MotionEvent.ACTION_DOWN, next, 0, width * 0.4f, y);
                require(original[0].getTranslationX() == previous, "Touch interrupted settle with a jump");
                touch(pager, MotionEvent.ACTION_MOVE, next, 180, width * 0.72f, y);
                require(Math.abs(original[0].getTranslationX() - previous - width * 0.32f) < 1,
                        "Interrupted settle must follow the new finger movement");
                touch(pager, MotionEvent.ACTION_UP, next, 300, width * 0.72f, y);
            });
            awaitTab(probe, activity, "Chats");
        }
        probe.runOnMainSync(() -> {
            float x = pager.getWidth() * 0.65f, y = pager.getHeight() * 0.5f;
            float distance = pager.getWidth() * 0.22f;
            long time = SystemClock.uptimeMillis();
            touch(pager, MotionEvent.ACTION_DOWN, time, 0, x, y);
            touch(pager, MotionEvent.ACTION_MOVE, time, 32, x - distance * 0.75f, y);
            touch(pager, MotionEvent.ACTION_UP, time, 45, x - distance, y);
            require(pager.isMoving() || !ValueAnimator.areAnimatorsEnabled(), "Expected fling to settle");
        });
        awaitTab(probe, activity, "Media");
        probe.runOnMainSync(() -> {
            require(pager.selectedPage() == original[1], "Media view was rebuilt during fling");
            float x = pager.getWidth() * 0.5f, y = pager.getHeight() * 0.5f;
            long time = SystemClock.uptimeMillis();
            touch(pager, MotionEvent.ACTION_DOWN, time, 0, x, y);
            touch(pager, MotionEvent.ACTION_MOVE, time, 90, x, y - 120);
            touch(pager, MotionEvent.ACTION_MOVE, time, 180, x + 150, y - 140);
            require(original[1].getTranslationX() == 0, "Vertical gesture switched to paging");
            touch(pager, MotionEvent.ACTION_CANCEL, time, 190, x + 150, y - 140);
        });
        swipe(probe, pager, false);
        awaitTab(probe, activity, "Chats");
        probe.runOnMainSync(() -> require(pager.selectedPage() == original[0], "Chats view was rebuilt"));
    }

    private static void swipe(Instrumentation probe, TabSwipeLayout pager, boolean left) {
        probe.runOnMainSync(() -> {
            float width = pager.getWidth();
            float start = width * (left ? 0.8f : 0.2f);
            float y = pager.getHeight() * 0.5f;
            long time = SystemClock.uptimeMillis();
            touch(pager, MotionEvent.ACTION_DOWN, time, 0, start, y);
            touch(pager, MotionEvent.ACTION_MOVE, time, 60, width * 0.5f, y);
            touch(pager, MotionEvent.ACTION_UP, time, 120, width - start, y);
        });
    }

    private static void touch(View view, int action, long time, long interval, float x, float y) {
        MotionEvent event = MotionEvent.obtain(time, time + interval, action, x, y, 0);
        try {
            view.dispatchTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    private static void awaitTab(Instrumentation probe, Activity activity, String tab) {
        GalleryProbe.await(() -> {
            AtomicBoolean selected = new AtomicBoolean();
            probe.runOnMainSync(() -> {
                View root = activity.getWindow().getDecorView();
                TabSwipeLayout pager = GalleryProbe.findView(root, TabSwipeLayout.class);
                selected.set(pager != null && !pager.isMoving() && isSelected(root, tab));
            });
            return selected.get();
        }, "Tab did not select " + tab);
        probe.waitForIdleSync();
    }

    private static boolean isSelected(View view, String tab) {
        if (view instanceof Button && tab.contentEquals(((Button) view).getText())) return view.isSelected();
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (isSelected(group.getChildAt(i), tab)) return true;
            }
        }
        return false;
    }

    private static void require(boolean valid, String reason) {
        if (!valid) throw new AssertionError(reason);
    }
}
