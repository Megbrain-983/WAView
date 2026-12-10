package dev.waview.app;

import android.os.SystemClock;
import android.util.Log;

final class MediaDiagnostics {
    enum Source { NOTIFICATION, ARCHIVE }

    enum Outcome {
        URI_OMITTED, UNSUPPORTED_URI, ALREADY_SAVED, COPIED, NO_STREAM, EMPTY,
        ACCESS_DENIED, UNAVAILABLE, SIZE_LIMIT, QUOTA_REACHED, CHANGED, IO_ERROR,
        PROVIDER_ERROR, WRONG_FOLDER, BASELINE_READY, CANCELLED, STORAGE_ERROR, QUEUE_FULL
    }

    private MediaDiagnostics() {}

    static long now() {
        return SystemClock.elapsedRealtime();
    }

    static void report(Source source, Outcome outcome, long queuedAt, long startedAt) {
        if (Log.isLoggable("WAViewMedia", Log.DEBUG)) {
            Log.d("WAViewMedia", format(source, outcome, startedAt - queuedAt, now() - startedAt));
        }
    }

    static String format(Source source, Outcome outcome, long waitMs, long elapsedMs) {
        return "source=" + source + " outcome=" + outcome + " wait_ms=" + waitMs
                + " elapsed_ms=" + elapsedMs;
    }
}
