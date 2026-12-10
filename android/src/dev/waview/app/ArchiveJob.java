package dev.waview.app;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.os.Handler;
import android.os.Looper;

public final class ArchiveJob extends JobService {
    private volatile JobParameters running;

    @Override
    public boolean onStartJob(JobParameters parameters) {
        if (!MediaArchive.configured(this) || CapturePrivacy.paused(this)) return false;
        running = parameters;
        Handler main = new Handler(Looper.getMainLooper());
        MediaArchive.requestJob(this, () -> running == parameters, () -> main.post(() -> {
            if (running == parameters) {
                running = null;
                jobFinished(parameters, false);
            }
        }));
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters parameters) {
        if (running == parameters) running = null;
        return false;
    }
}
