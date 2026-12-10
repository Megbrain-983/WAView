package dev.waview.app;

import android.app.job.JobScheduler;
import android.content.Context;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

final class RetentionProbe {
    private RetentionProbe() {}

    static void run(Context context) throws Exception {
        CaptureService.STORAGE.submit(() -> {
            MessageStore store = MessageStore.get(context);
            File dir = new File(context.getFilesDir(), "media");
            Files.createDirectories(dir.toPath());
            File shared = new File(dir, "media-90101.bin");
            File expired = new File(dir, "media-90102.bin");
            File cached = new File(context.getCacheDir(), "retention-probe.bin");
            File archive = new File(store.archiveDir,
                    MediaArchive.key("synthetic", "retention").substring("archive:".length()) + ".bin");
            Files.createDirectories(store.archiveDir.toPath());
            for (File file : new File[]{shared, expired, cached, archive}) {
                Files.write(file.toPath(), ProbeProvider.SAMPLE);
            }
            try {
                long now = TimeUnit.DAYS.toMillis(1000);
                long cutoff = StorageRetention.cutoff(30, now);
                store.save(Arrays.asList(row("old shared", shared, cutoff - 1, "notification"),
                        row("boundary shared", shared, cutoff, "notification"),
                        row("expired file", expired, cutoff - 1, "notification"),
                        row("outside owned files", cached, cutoff - 1, "notification")));
                MessageStore.Preview oldArchive = row("expired archive", archive, cutoff - 1, "archive");
                store.saveArchive(oldArchive);
                MessageStore.StorageBreakdown usage = store.storageBreakdown();
                require(usage.databaseBytes > 0 && usage.cacheBytes >= cached.length()
                        && usage.summary.attachmentBytes == 3L * ProbeProvider.SAMPLE.length,
                        "Storage breakdown did not count the real files");

                require(StorageRetention.days(context) == 0, "Default retention must keep forever");
                StorageRetention.runIfDue(context, now);
                require(store.find("", 0).size() == 5, "Default retention removed history");
                MessageStore.RetentionPreview preview = store.previewRetention(cutoff);
                require(preview.previews == 3 && preview.archiveEntries == 1 && preview.files == 2
                        && preview.attachmentBytes == 2L * ProbeProvider.SAMPLE.length,
                        "Retention preview did not exclude shared or unmanaged files");
                require(shared.isFile() && expired.isFile() && store.find("", 0).size() == 5,
                        "Preview changed files or rows");

                StorageRetention.setPolicy(context, 30);
                StorageRetention.ensureJob(context);
                JobScheduler scheduler = context.getSystemService(JobScheduler.class);
                require(scheduler.getPendingJob(StorageRetention.JOB_ID) != null, "Daily job not scheduled");
                StorageRetention.prune(context, cutoff, now);
                require(!expired.exists() && !archive.exists() && shared.isFile() && cached.isFile(),
                        "Cleanup removed a shared or unmanaged file, or missed expired files");
                require(store.find("", 0).size() == 1 && store.find("", 0).get(0).body.equals("boundary shared"),
                        "Cleanup changed a preview on the age boundary");
                require(store.isArchiveBaseline(oldArchive.notificationKey), "Archive could recopy removed media");
                StorageRetention.runIfDue(context, now + TimeUnit.DAYS.toMillis(2));
                require(store.find("", 0).isEmpty() && !shared.exists(), "Daily cleanup did not expire the last reference");
                StorageRetention.setPolicy(context, 0);
                StorageRetention.ensureJob(context);
                require(scheduler.getPendingJob(StorageRetention.JOB_ID) == null, "Keep forever left a job scheduled");
            } finally {
                StorageRetention.setPolicy(context, 0);
                StorageRetention.ensureJob(context);
                store.clear();
                Files.deleteIfExists(cached.toPath());
            }
            return null;
        }).get(15, TimeUnit.SECONDS);
    }

    private static MessageStore.Preview row(String label, File file, long captured, String source) {
        return new MessageStore.Preview("retention:" + label, "com.whatsapp", "Synthetic retention",
                "Fixture", label, 1, captured, file.getAbsolutePath(), "image/jpeg", source);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
