package dev.waview.app;

import android.content.Context;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.function.BooleanSupplier;

import static dev.waview.app.MediaDiagnostics.Outcome.*;
import static dev.waview.app.MediaDiagnostics.Source.NOTIFICATION;

final class NotificationCapture {
    static final int MAX_ATTACHMENTS = 8;
    private static final ExecutorService COPIES = Executors.newSingleThreadExecutor();
    // Hold slots until publication or cleanup, including while the storage queue is blocked.
    private static final Semaphore SLOTS = new Semaphore(MAX_ATTACHMENTS);
    private static boolean stagingReady;

    private NotificationCapture() {}

    static void enqueue(Context context, List<MessageStore.Preview> previews, BooleanSupplier current) {
        Context app = context.getApplicationContext();
        BooleanSupplier permit = CapturePrivacy.permit(app);
        if (!permit.getAsBoolean()) return;
        BooleanSupplier active = () -> permit.getAsBoolean() && current.getAsBoolean();
        long queuedAt = MediaDiagnostics.now();
        List<MessageStore.Preview> text = new ArrayList<>(previews.size());
        List<MessageStore.Preview> attachments = new ArrayList<>();
        for (MessageStore.Preview preview : previews) {
            if (preview.mediaPath != null) attachments.add(preview);
            text.add(preview.mediaPath == null ? preview : preview.withMedia(null,
                    preview.mediaMime == null ? "application/octet-stream" : preview.mediaMime));
        }
        CaptureService.STORAGE.execute(() -> saveText(app, text, active, queuedAt));
        attachments.sort(Comparator.comparingLong((MessageStore.Preview row) -> row.messageTime).reversed());
        for (MessageStore.Preview preview : attachments) {
            if (SLOTS.tryAcquire()) COPIES.execute(() -> stage(app, preview, active, queuedAt));
            else MediaDiagnostics.report(NOTIFICATION, QUEUE_FULL, queuedAt, MediaDiagnostics.now());
        }
    }

    private static void saveText(Context context, List<MessageStore.Preview> previews,
                                 BooleanSupplier current, long queuedAt) {
        long startedAt = MediaDiagnostics.now();
        try {
            if (!current.getAsBoolean()) return;
            MessageStore store = MessageStore.get(context);
            store.recoverMedia(false);
            if (current.getAsBoolean() && store.save(previews)) UiUpdates.changed();
        } catch (RuntimeException failure) {
            MediaDiagnostics.report(NOTIFICATION, STORAGE_ERROR, queuedAt, startedAt);
        }
    }

    private static void stage(Context context, MessageStore.Preview preview,
                              BooleanSupplier current, long queuedAt) {
        long startedAt = MediaDiagnostics.now();
        boolean handedOff = false;
        try {
            if (!current.getAsBoolean()) {
                MediaDiagnostics.report(NOTIFICATION, CANCELLED, queuedAt, startedAt);
                return;
            }
            File dir = new File(context.getCacheDir(), "notification-media");
            if (!stagingReady) {
                File[] leftovers = dir.listFiles();
                if (leftovers != null) for (File file : leftovers) file.delete();
                stagingReady = true;
            }
            MessageStore.Preview staged = CaptureService.copyAttachment(context.getContentResolver(),
                    dir, preview, queuedAt, current);
            if (staged.mediaPath == null) return;
            CaptureService.STORAGE.execute(() -> publish(context, staged, current, queuedAt));
            handedOff = true;
        } catch (RuntimeException failure) {
            MediaDiagnostics.report(NOTIFICATION, STORAGE_ERROR, queuedAt, startedAt);
        } finally {
            if (!handedOff) SLOTS.release();
        }
    }

    private static void publish(Context context, MessageStore.Preview staged,
                                BooleanSupplier current, long queuedAt) {
        long startedAt = MediaDiagnostics.now();
        File source = new File(staged.mediaPath);
        File target = null;
        try {
            if (!current.getAsBoolean()) {
                MediaDiagnostics.report(NOTIFICATION, CANCELLED, queuedAt, startedAt);
                return;
            }
            MessageStore store = MessageStore.get(context);
            if (store.hasSavedMedia(staged)) {
                MediaDiagnostics.report(NOTIFICATION, ALREADY_SAVED, queuedAt, startedAt);
                return;
            }
            File dir = new File(context.getFilesDir(), "media");
            if ((!dir.isDirectory() && !dir.mkdirs()) || !MessageStore.mediaExists(staged.mediaPath)) {
                MediaDiagnostics.report(NOTIFICATION, STORAGE_ERROR, queuedAt, startedAt);
                return;
            }
            File destination = new File(dir, source.getName());
            if (destination.exists() || !source.renameTo(destination)) {
                MediaDiagnostics.report(NOTIFICATION, STORAGE_ERROR, queuedAt, startedAt);
                return;
            }
            target = destination;
            if (!current.getAsBoolean()) {
                MediaDiagnostics.report(NOTIFICATION, CANCELLED, queuedAt, startedAt);
                return;
            }
            boolean changed = store.save(Collections.singletonList(
                    staged.withMedia(target.getAbsolutePath(), staged.mediaMime)));
            target = null;
            if (changed) UiUpdates.changed();
        } catch (RuntimeException failure) {
            MediaDiagnostics.report(NOTIFICATION, STORAGE_ERROR, queuedAt, startedAt);
        } finally {
            source.delete();
            if (target != null) target.delete();
            SLOTS.release();
        }
    }

}
