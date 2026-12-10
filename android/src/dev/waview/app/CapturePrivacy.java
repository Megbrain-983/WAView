package dev.waview.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

final class CapturePrivacy {
    private static final AtomicLong generation = new AtomicLong();

    private CapturePrivacy() {}

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("capture_privacy", Context.MODE_PRIVATE);
    }

    static boolean paused(Context context) {
        return preferences(context).getBoolean("paused", false);
    }

    // Serialize policy changes with notification and archive publication on STORAGE.
    static boolean setPaused(Context context, boolean paused) {
        SharedPreferences settings = preferences(context);
        boolean previous = settings.getBoolean("paused", false);
        if (previous == paused) return true;
        if (!settings.edit().putBoolean("paused", paused).commit()) {
            settings.edit().putBoolean("paused", previous).apply();
            return false;
        }
        generation.incrementAndGet();
        CaptureService.discardPendingCaptures();
        UiUpdates.changed();
        return true;
    }

    static BooleanSupplier permit(Context context) {
        long session = generation.get();
        return () -> generation.get() == session && !paused(context);
    }
}
