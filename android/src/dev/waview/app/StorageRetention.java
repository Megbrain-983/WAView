package dev.waview.app;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

final class StorageRetention {
    static final int[] DAYS = {0, 30, 90, 365};
    static final int JOB_ID = 341;
    private static final long DAY = TimeUnit.DAYS.toMillis(1);

    private StorageRetention() {}

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("storage_retention", Context.MODE_PRIVATE);
    }

    static int days(Context context) {
        int value = preferences(context).getInt("days", 0);
        for (int allowed : DAYS) if (value == allowed) return value;
        return 0;
    }

    static String label(int days) {
        return days == 0 ? "Keep forever" : "Keep for " + days + " days";
    }

    static long cutoff(int days, long now) {
        return now - TimeUnit.DAYS.toMillis(days);
    }

    // Called on the storage executor after an explicit choice.
    static void setPolicy(Context context, int days) throws IOException {
        if (!preferences(context).edit().putInt("days", days).remove("last_run").commit()) {
            throw new IOException("Could not save retention policy");
        }
    }

    static void ensureJob(Context context) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (days(context) == 0) {
            if (scheduler.getPendingJob(JOB_ID) != null) scheduler.cancel(JOB_ID);
            return;
        }
        if (scheduler.getPendingJob(JOB_ID) != null) return;
        try {
            JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(context, StorageRetentionJob.class))
                    .setPeriodic(DAY)
                    .setPersisted(true)
                    .build();
            if (scheduler.schedule(job) != JobScheduler.RESULT_SUCCESS) {
                CaptureService.diagnostic("retention job could not be scheduled");
            }
        } catch (RuntimeException failure) {
            CaptureService.diagnostic("retention job could not be scheduled");
        }
    }

    static void runIfDue(Context context, long now) {
        int days = days(context);
        if (days == 0) return;
        long last = preferences(context).getLong("last_run", 0);
        if (now >= last && now - last < DAY) return;
        try {
            prune(context, cutoff(days, now), now);
        } catch (IOException | RuntimeException failure) {
            CaptureService.diagnostic("retention cleanup incomplete");
        }
    }

    static MessageStore.RetentionPreview prune(Context context, long cutoff, long now) throws IOException {
        MessageStore store = MessageStore.get(context);
        try {
            store.recoverMedia(false);
            MessageStore.RetentionPreview result = store.applyRetention(cutoff);
            preferences(context).edit().putLong("last_run", now).apply();
            return result;
        } finally {
            context.sendBroadcast(new Intent(CaptureService.CHANGED).setPackage(context.getPackageName()));
        }
    }
}
