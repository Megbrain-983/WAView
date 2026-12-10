package dev.waview.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;
import android.os.Process;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.IntSupplier;

final class PerformanceProbe {
    private static final int RUNS = 20;
    private static final int WINDOW_MS = 15_000;
    private static final String LARGE = "com.whatsapp:large";

    private PerformanceProbe() {}

    static String run(Instrumentation instrumentation, int rows) throws Exception {
        require(rows == 10_000 || rows == 100_000, "Unexpected benchmark fixture size");
        Context context = instrumentation.getTargetContext();
        CapturePrivacy.setPaused(context, false);
        LockProbe.writeFixtureSetting(context, false);
        AppAppearance.LIGHT.save(context);
        MessageStore store = MessageStore.get(context);
        store.clear();
        seed(store, rows);
        StringBuilder result = new StringBuilder("\nDevice fixture " + rows + " rows, 20 warm runs\n");
        measure(result, "Home", () -> store.conversations("", null, 100).size(), 100);
        measure(result, "Search", () -> store.conversations("needle", null, 100).size(), 100);
        measure(result, "History", () -> history(store, null, 100).size(), 100);
        MessageStore.PageKey deep = deepAnchor(store, rows * 45 / 100 - 1);
        measure(result, "Deep history", () -> history(store, deep, 100).size(), 100);
        measureSearchUi(instrumentation, context, rows, result);
        if (rows == 100_000) {
            measureCaptureCpu(context, store, result);
            store.getWritableDatabase().delete("previews", "notification_key LIKE 'com.whatsapp:cpu-%'", null);
            store.recoverMedia(true);
        }
        require(DatabaseUtils.longForQuery(store.getReadableDatabase(), "SELECT count(*) FROM previews", null) == rows,
                "Cold-launch fixture row count");
        result.append("Performance probe passed.\n");
        return result.toString();
    }

    private static void seed(MessageStore store, int rows) {
        SQLiteDatabase db = store.getWritableDatabase();
        db.beginTransaction();
        try (SQLiteStatement insert = db.compileStatement(
                "INSERT INTO previews(notification_key,package_name,chat,sender,body,message_time,captured_at)"
                + " VALUES (?, 'com.whatsapp', ?, 'Synthetic sender', ?, ?, ?)")) {
            for (int index = 0; index < rows; index++) {
                String chat = index % 2 == 0 ? "large" : "chat-" + (index % 2003);
                insert.bindString(1, "com.whatsapp:" + chat);
                insert.bindString(2, "Synthetic " + chat);
                insert.bindString(3, (index % 17 == 0 ? "A searchable needle fragment " : "Synthetic body ") + index);
                insert.bindLong(4, index / 4);
                insert.bindLong(5, index / 4);
                insert.executeInsert();
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        require(DatabaseUtils.longForQuery(db, "SELECT count(*) FROM previews", null) == rows, "Fixture row count");
    }

    private static MessageStore.PageKey deepAnchor(MessageStore store, int offset) {
        try (Cursor cursor = store.getReadableDatabase().rawQuery(
                "SELECT message_time,id FROM previews WHERE notification_key=?"
                        + " ORDER BY message_time DESC,id DESC LIMIT 1 OFFSET ?",
                new String[]{LARGE, Integer.toString(offset)})) {
            require(cursor.moveToFirst(), "Deep history anchor missing");
            return new MessageStore.PageKey(cursor.getLong(0), cursor.getLong(1));
        }
    }

    private static List<MessageStore.Preview> history(MessageStore store, MessageStore.PageKey before, int limit) {
        return store.conversationHistory("notification", "com.whatsapp", LARGE, "", "", before, limit);
    }

    private static void measure(StringBuilder result, String name, IntSupplier workload, int expected) {
        require(workload.getAsInt() == expected, "Unexpected warm-up result for " + name);
        double[] samples = new double[RUNS];
        for (int run = 0; run < RUNS; run++) {
            long start = SystemClock.elapsedRealtimeNanos();
            int size = workload.getAsInt();
            samples[run] = elapsedMs(start);
            require(size == expected, "Unexpected result for " + name);
        }
        summary(result, name, samples);
    }

    private static void measureSearchUi(Instrumentation instrumentation, Context context, int rows,
                                        StringBuilder result) throws InterruptedException {
        Activity activity = instrumentation.startActivitySync(new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            View root = activity.getWindow().getDecorView();
            ListView list = findList(root);
            EditText search = (EditText) findText(root, "Search saved previews", true);
            require(list != null && search != null, "Benchmark search views missing");
            String home = rows + " saved previews";
            awaitDraw(instrumentation, root, list, home, () -> {});
            awaitDraw(instrumentation, root, list, "matching conversations", () -> search.setText("needle"));
            double[] samples = new double[RUNS];
            for (int run = 0; run < RUNS; run++) {
                awaitDraw(instrumentation, root, list, home, () -> search.setText(""));
                samples[run] = awaitDraw(instrumentation, root, list, "matching conversations", () -> search.setText("needle"));
            }
            summary(result, "Search input to results pre-draw", samples);
        } finally {
            instrumentation.runOnMainSync(activity::finish);
            instrumentation.waitForIdleSync();
        }
    }

    private static double awaitDraw(Instrumentation instrumentation, View root, ListView list,
                                    String text, Runnable trigger)
            throws InterruptedException {
        CountDownLatch drawn = new CountDownLatch(1);
        double[] duration = new double[1];
        instrumentation.runOnMainSync(() -> {
            long start = SystemClock.elapsedRealtimeNanos();
            root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override public boolean onPreDraw() {
                    int rows = list.getCount() - list.getHeaderViewsCount() - list.getFooterViewsCount();
                    if (rows > 0 && findText(root, text, false) != null) {
                        root.getViewTreeObserver().removeOnPreDrawListener(this);
                        duration[0] = elapsedMs(start);
                        drawn.countDown();
                    }
                    return true;
                }
            });
            trigger.run();
            root.invalidate();
        });
        require(drawn.await(5, TimeUnit.SECONDS), "No benchmark frame for " + text);
        return duration[0];
    }

    private static ListView findList(View view) {
        if (view instanceof ListView) return (ListView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                ListView list = findList(group.getChildAt(index));
                if (list != null) return list;
            }
        }
        return null;
    }

    private static View findText(View view, String text, boolean hint) {
        if (!view.isShown()) return null;
        if (view instanceof TextView) {
            TextView label = (TextView) view;
            CharSequence value = hint ? label.getHint() : label.getText();
            if (value != null && value.toString().contains(text)) return label;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                View match = findText(group.getChildAt(index), text, hint);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static void measureCaptureCpu(Context context, MessageStore store, StringBuilder result) {
        ProbeProvider.expired = false;
        enqueueBurst(context, -1); // Warm the production worker threads and fixture provider.
        awaitBurst(store, -1);
        for (int pair = 0; pair < 2; pair++) {
            // Alternate order to reduce first-session bias.
            for (boolean burst : pair == 0 ? new boolean[]{false, true} : new boolean[]{true, false}) {
                long started = SystemClock.elapsedRealtime();
                long cpu = Process.getElapsedCpuTime();
                for (int batch = 0; batch < 5; batch++) {
                    if (burst) enqueueBurst(context, pair * 5 + batch);
                    SystemClock.sleep(Math.max(0, started + 3_000L * (batch + 1) - SystemClock.elapsedRealtime()));
                }
                long cpuMs = Process.getElapsedCpuTime() - cpu;
                result.append(String.format(Locale.ROOT, "Capture pair %d %s %d ms CPU over %d ms\n",
                        pair + 1, burst ? "burst" : "idle", cpuMs, SystemClock.elapsedRealtime() - started));
                if (burst) {
                    for (int batch = 0; batch < 5; batch++) awaitBurst(store, pair * 5 + batch);
                }
            }
        }
    }

    private static void enqueueBurst(Context context, int batch) {
        List<MessageStore.Preview> previews = new ArrayList<>();
        for (int row = 0; row < 16; row++) {
            boolean media = row < NotificationCapture.MAX_ATTACHMENTS;
            previews.add(new MessageStore.Preview("com.whatsapp:cpu-" + batch, "com.whatsapp",
                    "Synthetic capture", "Synthetic sender", "synthetic-cpu-preview", 200_000L + row,
                    200_000L + row, media ? "content://dev.waview.probe.media/benchmark" : null,
                    media ? "application/octet-stream" : null, "notification"));
        }
        NotificationCapture.enqueue(context, previews, () -> true);
    }

    private static void awaitBurst(MessageStore store, int batch) {
        long deadline = SystemClock.elapsedRealtime() + WINDOW_MS;
        do {
            List<MessageStore.Preview> saved = store.conversationHistory("notification", "com.whatsapp",
                    "com.whatsapp:cpu-" + batch, "", "", null, 16);
            if (saved.size() == 16 && saved.stream().filter(row -> row.mediaPath != null).count() == 8) return;
            SystemClock.sleep(20);
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError("Capture workload failed to publish its expected previews and attachments");
    }

    private static double elapsedMs(long start) {
        return (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000.0;
    }

    private static void summary(StringBuilder result, String name, double[] samples) {
        Arrays.sort(samples);
        result.append(String.format(Locale.ROOT, "%s p50=%.2f ms p95=%.2f ms\n", name,
                (samples[9] + samples[10]) / 2, samples[18]));
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
