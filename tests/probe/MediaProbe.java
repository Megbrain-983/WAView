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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

public final class MediaProbe extends Instrumentation {
    private static final String BURST = "Synthetic burst";
    private static final String CANCELLED = "Synthetic cancelled";
    private boolean restart;
    private String benchmark;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        restart = "true".equals(arguments.getString("restart"));
        benchmark = arguments.getString("benchmark");
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            require("dev.waview.probe".equals(getTargetContext().getPackageName()), "Isolated probe required");
            if (benchmark != null) {
                result.putString("stream", PerformanceProbe.run(this, Integer.parseInt(benchmark)));
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (restart) {
                PrivacyProbe.verifyRestart(getTargetContext());
                checkRestart();
                MediaRecoveryProbe.verifyRestart(getTargetContext());
                DatabaseProbe.run(getTargetContext());
                RetentionProbe.run(getTargetContext());
                BackupProbe.run(getTargetContext());
                PrivacyProbe.run(this);
                GalleryProbe.run(this);
                PlaybackProbe.run(this);
                PhotoZoomProbe.run(this);
                MediaSwipeProbe.run(this);
                DeleteAndTabsProbe.run(this);
                result.putString("stream", "Media probe restart passed. Recovery preserved referenced files, "
                        + "removed orphans and retried a blocked clear. Database upgrades, paging, "
                        + "storage retention, encrypted backup, privacy controls, gallery filters, themes, recreation, "
                        + "video playback, photo zoom, scoped media swipes, tab swipes, and deletion passed.\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            PrivacyProbe.setPaused(getTargetContext(), false);
            MessageStore.get(getTargetContext()).clear();
            ProbeProvider.expired = false;
            checkCopy("readable", true);
            checkCopy("denied", false);
            checkCopy("missing", false);
            checkCopy("empty", false);
            checkCopy("temporary", true);
            MessageStore.Preview text = preview(null);
            require(text.mediaPath == null && "Synthetic preview".equals(text.body), "Omitted URI");
            checkBackgroundStatus();
            checkQueuedBurst();
            checkCancellation();
            MediaRecoveryProbe.prepare(getTargetContext());
            Files.write(new File(stagingDir(), "interrupted.part").toPath(), new byte[]{1});
            PrivacyProbe.setPaused(getTargetContext(), true);
            require(getTargetContext().getSharedPreferences("app_lock", android.content.Context.MODE_PRIVATE).edit()
                    .putBoolean("enabled", true).commit(), "Could not seed legacy app lock preference");
            result.putString("stream", "Media probe passed: readable bytes, omitted URI, provider denial, "
                    + "missing file, empty stream, bounded burst, replay, cancellation, ZIP rollback and repair, "
                    + "archive row repair, and background-status filtering.\n");
            finish(Activity.RESULT_OK, result);
        } catch (Exception | AssertionError failure) {
            result.putString("stream", "Media probe failed: " + android.util.Log.getStackTraceString(failure) + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void checkQueuedBurst() throws Exception {
        List<MessageStore.Preview> previews = new ArrayList<>();
        for (int index = 0; index <= NotificationCapture.MAX_ATTACHMENTS; index++) {
            previews.add(fixture("temporary", BURST, index + 1));
        }
        previews.add(previews.get(0).withMedia(null, null));
        withBlockedStorage(() -> {
            ProbeProvider.reads = new CountDownLatch(NotificationCapture.MAX_ATTACHMENTS);
            NotificationCapture.enqueue(getTargetContext(), previews, () -> true);
            require(ProbeProvider.reads.await(8, TimeUnit.SECONDS), "Copies waited for bulk work");
            ProbeProvider.expired = true;
        });
        await(() -> countMedia(BURST) == NotificationCapture.MAX_ATTACHMENTS, "Burst media did not save");
        List<MessageStore.Preview> saved = MessageStore.get(getTargetContext()).find(BURST, 0);
        require(saved.size() == NotificationCapture.MAX_ATTACHMENTS + 1,
                "Exact replay or distinct timestamps handled incorrectly");
        require(saved.stream().anyMatch(row -> row.messageTime == 1
                && row.mediaPath == null), "Overflow lost the text preview");
        ProbeProvider.expired = false;
        withBlockedStorage(() -> {
            ProbeProvider.reads = new CountDownLatch(1);
            NotificationCapture.enqueue(getTargetContext(), Collections.singletonList(previews.get(1)), () -> true);
            require(ProbeProvider.reads.await(8, TimeUnit.SECONDS), "Replay copy did not run");
            await(() -> stagingDir().list().length > 0, "Replay did not stage");
        });
        await(() -> stagingDir().list().length == 0, "Duplicate staging file was retained");
        require(MessageStore.get(getTargetContext()).find(BURST, 0).size() == saved.size(),
                "Attachment replay added a row");
    }

    private void checkCancellation() throws Exception {
        AtomicBoolean current = new AtomicBoolean(true);
        withBlockedStorage(() -> {
            ProbeProvider.reads = new CountDownLatch(1);
            NotificationCapture.enqueue(getTargetContext(),
                    Collections.singletonList(fixture("readable", CANCELLED, 100)), current::get);
            require(ProbeProvider.reads.await(8, TimeUnit.SECONDS), "Cancelled fixture did not open");
            await(() -> stagingDir().list().length == 1, "Cancelled fixture did not stage");
            current.set(false);
        });
        await(() -> stagingDir().list().length == 0, "Cancelled capture left staging behind");
        require(MessageStore.get(getTargetContext()).find(CANCELLED, 0).isEmpty(),
                "Invalidated capture wrote to storage");
        NotificationCapture.enqueue(getTargetContext(),
                Collections.singletonList(fixture("readable", "Synthetic new session", 101)), () -> true);
        await(() -> countMedia("Synthetic new session") == 1, "New capture session did not recover");
    }

    private void checkRestart() throws Exception {
        require(countMedia(BURST) == NotificationCapture.MAX_ATTACHMENTS, "Committed media lost after restart");
        File interrupted = new File(stagingDir(), "interrupted.part");
        require(interrupted.isFile(), "Interrupted staging fixture is missing");
        NotificationCapture.enqueue(getTargetContext(),
                Collections.singletonList(fixture("readable", "Synthetic restart", 120)), () -> true);
        await(() -> countMedia("Synthetic restart") == 1, "Capture did not resume");
        require(!interrupted.exists(), "Restart retained interrupted staging");
    }

    private int countMedia(String text) {
        return (int) MessageStore.get(getTargetContext()).find(text, 0).stream()
                .filter(row -> row.mediaPath != null).count();
    }

    private File stagingDir() {
        return new File(getTargetContext().getCacheDir(), "notification-media");
    }

    private interface Fixture {
        void run() throws Exception;
    }

    private void withBlockedStorage(Fixture fixture) throws Exception {
        CountDownLatch bulkStarted = new CountDownLatch(1);
        CountDownLatch releaseBulk = new CountDownLatch(1);
        Future<?> bulk = CaptureService.STORAGE.submit(() -> {
            bulkStarted.countDown();
            require(releaseBulk.await(10, TimeUnit.SECONDS), "Bulk fixture timeout");
            return null;
        });
        try {
            require(bulkStarted.await(10, TimeUnit.SECONDS), "Bulk fixture did not start");
            fixture.run();
            releaseBulk.countDown();
            bulk.get(10, TimeUnit.SECONDS);
        } finally {
            releaseBulk.countDown();
            ProbeProvider.reads = null;
        }
    }

    private void checkCopy(String fixture, boolean available) throws Exception {
        checkCopy(fixture, available, MediaDiagnostics.now());
    }

    private void checkCopy(String fixture, boolean available, long queuedAt) throws Exception {
        Uri uri = Uri.parse("content://dev.waview.probe.media/" + fixture);
        MessageStore.Preview input = preview(uri);
        require(uri.toString().equals(input.mediaPath), "Notification URI was lost");
        MessageStore.Preview output = CaptureService.copyAttachment(getTargetContext().getContentResolver(),
                new File(getTargetContext().getCacheDir(), "direct-probe"), input, queuedAt, () -> true);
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

    private MessageStore.Preview fixture(String route, String text, long time) {
        MessageStore.Preview input = preview(Uri.parse("content://dev.waview.probe.media/" + route));
        return new MessageStore.Preview(input.notificationKey, input.packageName, input.chat, input.sender,
                text, time, input.capturedAt, input.mediaPath, input.mediaMime, input.source);
    }

    private static void await(BooleanSupplier condition, String message) {
        long deadline = SystemClock.elapsedRealtime() + 5000;
        while (!condition.getAsBoolean() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(10);
        require(condition.getAsBoolean(), message);
    }

    private MessageStore.Preview preview(Uri uri) {
        Person sender = new Person.Builder().setName("Synthetic sender").build();
        Notification.MessagingStyle.Message message =
                new Notification.MessagingStyle.Message("Synthetic preview", 1, sender);
        if (uri != null) message.setData("application/octet-stream", uri);
        Notification notification = new Notification.Builder(getTargetContext(), "probe")
                .setStyle(new Notification.MessagingStyle("Synthetic recipient").addMessage(message))
                .build();
        return CaptureService.extract(posted(notification)).get(0);
    }

    private void checkBackgroundStatus() {
        String status = "Checking for new messages";
        Notification.Builder builder = new Notification.Builder(getTargetContext(), "probe")
                .setContentTitle("Synthetic chat").setContentText(status);
        Notification service = builder.setCategory(Notification.CATEGORY_SERVICE).build();
        require(CaptureService.extract(posted(service)).isEmpty(), "Service notice saved as a preview");

        Notification ongoing = builder.setCategory(null).setOngoing(true).build();
        require(CaptureService.extract(posted(ongoing)).isEmpty(), "Ongoing status saved as a preview");

        Notification message = builder.setCategory(Notification.CATEGORY_MESSAGE).build();
        List<MessageStore.Preview> rows = CaptureService.extract(posted(message));
        require(rows.size() == 1 && status.equals(rows.get(0).body), "Real message with status text was lost");
    }

    private StatusBarNotification posted(Notification notification) {
        String pkg = getTargetContext().getPackageName();
        StatusBarNotification posted = new StatusBarNotification(pkg, pkg, 1, "probe",
                android.os.Process.myUid(), 0, 0, notification, android.os.Process.myUserHandle(), 1);
        return posted;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
