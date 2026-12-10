package dev.waview.app;

import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

// UI and producers run in the same process. No external intent can trigger a refresh.
final class UiUpdates {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<Runnable> listeners = new ArrayList<>();
    private static final AtomicBoolean pending = new AtomicBoolean();

    private UiUpdates() {}

    static void subscribe(Runnable listener) {
        listeners.add(listener);
    }

    static void unsubscribe(Runnable listener) {
        listeners.remove(listener);
    }

    static void changed() {
        if (!pending.compareAndSet(false, true)) return;
        MAIN.post(() -> {
            pending.set(false);
            for (Runnable listener : new ArrayList<>(listeners)) listener.run();
        });
    }
}
