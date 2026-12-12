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
            verifyCanceledDrag(probe, activity);
            MediaSwipeProbe.swipe(probe, activity, false);
            awaitTab(probe, activity, "Chats");
            MediaSwipeProbe.swipe(probe, activity, true);
            awaitTab(probe, activity, "Media");
            MediaSwipeProbe.swipe(probe, activity, true);
            awaitTab(probe, activity, "Settings");
            MediaSwipeProbe.swipe(probe, activity, true);
            awaitTab(probe, activity, "Settings");
            MediaSwipeProbe.swipe(probe, activity, false);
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

            MediaSwipeProbe.swipe(probe, activity, false);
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

    private static void verifyCanceledDrag(Instrumentation probe, Activity activity) {
        AtomicBoolean moved = new AtomicBoolean();
        probe.runOnMainSync(() -> {
            HorizontalSwipeLayout layout = GalleryProbe.findView(activity.getWindow().getDecorView(),
                    HorizontalSwipeLayout.class);
            float x = layout.getWidth() / 2f;
            float y = layout.getHeight() / 2f;
            float distance = 40 * layout.getResources().getDisplayMetrics().density;
            long start = SystemClock.uptimeMillis();
            touch(layout, MotionEvent.ACTION_DOWN, start, start, x, y);
            touch(layout, MotionEvent.ACTION_MOVE, start, start + 50, x - distance, y);
            moved.set(layout.getChildAt(0).getTranslationX() < 0 || !ValueAnimator.areAnimatorsEnabled());
            touch(layout, MotionEvent.ACTION_CANCEL, start, start + 80, x - distance, y);
        });
        require(moved.get(), "Tab content did not follow the drag");
        GalleryProbe.await(() -> {
            AtomicBoolean settled = new AtomicBoolean();
            probe.runOnMainSync(() -> {
                HorizontalSwipeLayout layout = GalleryProbe.findView(activity.getWindow().getDecorView(),
                        HorizontalSwipeLayout.class);
                settled.set(layout.getChildAt(0).getTranslationX() == 0);
            });
            return settled.get();
        }, "Canceled tab drag did not settle");
        awaitTab(probe, activity, "Chats");
    }

    private static void touch(View view, int action, long start, long time, float x, float y) {
        MotionEvent event = MotionEvent.obtain(start, time, action, x, y, 0);
        try {
            view.dispatchTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    private static MessageStore.Preview row(String chat, String text, long time, String path) {
        return new MessageStore.Preview(APP + ":" + chat, APP, chat, "Fixture", text,
                time, time, path, path == null ? null : "image/jpeg", "notification");
    }

    private static void awaitTab(Instrumentation probe, Activity activity, String tab) {
        GalleryProbe.await(() -> {
            AtomicBoolean selected = new AtomicBoolean();
            probe.runOnMainSync(() -> selected.set(isSelected(activity.getWindow().getDecorView(), tab)));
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
