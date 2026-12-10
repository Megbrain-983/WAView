package dev.waview.app;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

final class PrivacyProbe {
    private PrivacyProbe() {}

    static void setPaused(Context context, boolean paused) throws Exception {
        require(CaptureService.STORAGE.submit(() -> CapturePrivacy.setPaused(context, paused))
                .get(10, TimeUnit.SECONDS), "Pause preference could not be saved");
    }

    static void verifyRestart(Context context) throws Exception {
        require(CapturePrivacy.paused(context), "Pause did not survive the process restart");
        setPaused(context, false);
    }

    static void run(Instrumentation instrumentation) throws Exception {
        Context context = instrumentation.getTargetContext();
        MessageStore store = MessageStore.get(context);
        BooleanSupplier beforePause = CapturePrivacy.permit(context);
        CountDownLatch workerStarted = new CountDownLatch(1);
        CountDownLatch pauseNow = new CountDownLatch(1);
        checkPause(context, store, beforePause, workerStarted, pauseNow);
        checkInternalUpdates(instrumentation, context);
    }

    private static void checkPause(Context context, MessageStore store, BooleanSupplier beforePause,
                                   CountDownLatch workerStarted, CountDownLatch pauseNow) throws Exception {
        Future<Boolean> pause = CaptureService.STORAGE.submit(() -> {
            workerStarted.countDown();
            require(pauseNow.await(8, TimeUnit.SECONDS), "Pause fixture did not release the writer");
            return CapturePrivacy.setPaused(context, true);
        });
        try {
            require(workerStarted.await(8, TimeUnit.SECONDS), "Privacy fixture storage did not start");
            ProbeProvider.reads = new CountDownLatch(1);
            NotificationCapture.enqueue(context, Collections.singletonList(row("queued before pause", true)), () -> true);
            require(ProbeProvider.reads.await(8, TimeUnit.SECONDS), "Fixture attachment did not start");
            pauseNow.countDown();
            require(pause.get(8, TimeUnit.SECONDS), "Could not pause capture");
            require(!beforePause.getAsBoolean(), "Archive permit remained valid after pause");
            NotificationCapture.enqueue(context, Collections.singletonList(row("posted during pause", false)), () -> true);

            MediaArchive.settings(context).edit().putString("tree", "content://dev.waview.probe.media/tree/synthetic")
                    .putString("session", "paused-fixture").commit();
            CountDownLatch archiveDone = new CountDownLatch(1);
            MediaArchive.request(context, 0, archiveDone::countDown);
            require(archiveDone.await(8, TimeUnit.SECONDS), "Paused archive did not complete its request");
            require(!MediaArchive.settings(context).getBoolean("access_lost", false),
                    "Paused archive tried to use the synthetic folder");
            require(CaptureService.STORAGE.submit(() -> store.find("", 0).isEmpty()).get(8, TimeUnit.SECONDS),
                    "Paused work published a preview");

            setPaused(context, false);
            require(!beforePause.getAsBoolean(), "Resume revalidated a stale archive permit");
            NotificationCapture.enqueue(context, Collections.singletonList(row("posted after resume", false)), () -> true);
            require(CaptureService.STORAGE.submit(() -> {
                List<MessageStore.Preview> rows = store.find("", 0);
                return rows.size() == 1 && rows.get(0).body.equals("posted after resume");
            }).get(8, TimeUnit.SECONDS), "Resume did not save only the new preview");
            long deadline = SystemClock.elapsedRealtime() + 5000;
            File staging = new File(context.getCacheDir(), "notification-media");
            while (!empty(staging) && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(20);
            require(empty(staging), "Paused attachment left staged files");
        } finally {
            pauseNow.countDown();
            ProbeProvider.reads = null;
            CaptureService.STORAGE.submit(() -> {
                MediaArchive.settings(context).edit().clear().commit();
                CapturePrivacy.setPaused(context, false);
                store.clear();
            }).get(8, TimeUnit.SECONDS);
        }
    }

    private static boolean empty(File directory) {
        String[] files = directory.list();
        return files == null || files.length == 0;
    }

    private static void checkInternalUpdates(Instrumentation instrumentation, Context context) throws Exception {
        instrumentation.waitForIdleSync();
        CountDownLatch updated = new CountDownLatch(1);
        Runnable listener = updated::countDown;
        instrumentation.runOnMainSync(() -> UiUpdates.subscribe(listener));
        try {
            context.sendBroadcast(new Intent("dev.waview.app.PREVIEWS_CHANGED").setPackage(context.getPackageName()));
            require(!updated.await(250, TimeUnit.MILLISECONDS), "A legacy public intent triggered a UI update");
            UiUpdates.changed();
            require(updated.await(5, TimeUnit.SECONDS), "Internal refresh did not reach the UI");
        } finally {
            instrumentation.runOnMainSync(() -> UiUpdates.unsubscribe(listener));
        }
    }

    private static MessageStore.Preview row(String body, boolean attachment) {
        return new MessageStore.Preview("privacy:" + body, "com.whatsapp", "Synthetic privacy", "Fixture",
                body, 1, 2, attachment ? "content://dev.waview.probe.media/readable" : null,
                attachment ? "application/octet-stream" : null, "notification");
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
