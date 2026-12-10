package dev.waview.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.Notification;
import android.app.Person;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

public final class MediaProbe extends Instrumentation {
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            ProbeProvider.expired = false;
            checkCopy("readable", true);
            checkCopy("denied", false);
            checkCopy("missing", false);
            checkCopy("empty", false);
            checkCopy("temporary", true);
            MessageStore.Preview text = preview(null);
            require(text.mediaPath == null && "Synthetic preview".equals(text.body), "Omitted URI");
            long wait = checkQueuedBurst();
            result.putString("stream", "Media probe passed: readable bytes, omitted URI, provider denial, "
                    + "missing file, empty stream and expired burst. Last queued wait: " + wait + " ms.\n");
            finish(Activity.RESULT_OK, result);
        } catch (Exception | AssertionError failure) {
            result.putString("stream", "Media probe failed: " + failure + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private long checkQueuedBurst() throws Exception {
        CountDownLatch bulkStarted = new CountDownLatch(1);
        CountDownLatch releaseBulk = new CountDownLatch(1);
        Future<?> bulk = CaptureService.STORAGE.submit(() -> {
            bulkStarted.countDown();
            require(releaseBulk.await(10, TimeUnit.SECONDS), "Bulk fixture timeout");
            return null;
        });
        try {
            require(bulkStarted.await(10, TimeUnit.SECONDS), "Bulk fixture did not start");
            long queued = MediaDiagnostics.now();
            Future<Long> last = null;
            for (int index = 0; index < 8; index++) {
                last = CaptureService.STORAGE.submit(() -> {
                    long wait = MediaDiagnostics.now() - queued;
                    checkCopy("temporary", false, queued);
                    return wait;
                });
            }
            SystemClock.sleep(150);
            require(!last.isDone(), "Copies bypassed the existing bulk queue");
            ProbeProvider.expired = true;
            releaseBulk.countDown();
            bulk.get(10, TimeUnit.SECONDS);
            return last.get(10, TimeUnit.SECONDS);
        } finally {
            releaseBulk.countDown();
        }
    }

    private void checkCopy(String fixture, boolean available) throws Exception {
        checkCopy(fixture, available, MediaDiagnostics.now());
    }

    private void checkCopy(String fixture, boolean available, long queuedAt) throws Exception {
        Uri uri = Uri.parse("content://dev.waview.probe.media/" + fixture);
        MessageStore.Preview input = preview(uri);
        require(uri.toString().equals(input.mediaPath), "Notification URI was lost");
        MessageStore.Preview output = CaptureService.copyAttachment(getTargetContext(), input,
                queuedAt);
        require((output.mediaPath != null) == available, "Unexpected availability for " + fixture);
        if (output.mediaPath != null) {
            File file = new File(output.mediaPath);
            try {
                require(Arrays.equals(Files.readAllBytes(file.toPath()), ProbeProvider.SAMPLE),
                        "Saved bytes differ");
            } finally {
                file.delete();
            }
        }
    }

    private MessageStore.Preview preview(Uri uri) {
        Person sender = new Person.Builder().setName("Synthetic sender").build();
        Notification.MessagingStyle.Message message =
                new Notification.MessagingStyle.Message("Synthetic preview", 1, sender);
        if (uri != null) message.setData("application/octet-stream", uri);
        Notification notification = new Notification.Builder(getTargetContext(), "probe")
                .setStyle(new Notification.MessagingStyle("Synthetic recipient").addMessage(message))
                .build();
        String pkg = getTargetContext().getPackageName();
        StatusBarNotification posted = new StatusBarNotification(pkg, pkg, 1, "probe",
                android.os.Process.myUid(), 0, 0, notification, android.os.Process.myUserHandle(), 1);
        return CaptureService.extract(posted).get(0);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
