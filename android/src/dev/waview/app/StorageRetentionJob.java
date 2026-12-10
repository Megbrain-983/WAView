package dev.waview.app;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.os.Handler;
import android.os.Looper;

public final class StorageRetentionJob extends JobService {
    private volatile JobParameters running;

    @Override public boolean onStartJob(JobParameters parameters) {
        if (StorageRetention.days(this) == 0) return false;
        running = parameters;
        Handler main = new Handler(Looper.getMainLooper());
        CaptureService.STORAGE.execute(() -> {
            if (running == parameters) StorageRetention.runIfDue(this, System.currentTimeMillis());
            main.post(() -> {
                if (running == parameters) {
                    running = null;
                    jobFinished(parameters, false);
                }
            });
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters parameters) {
        if (running == parameters) running = null;
        return false;
    }
}
