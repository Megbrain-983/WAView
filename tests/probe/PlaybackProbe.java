package dev.waview.app;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.widget.SeekBar;
import android.widget.VideoView;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;

final class PlaybackProbe {
    private PlaybackProbe() {}

    static void run(Instrumentation instrumentation) throws Exception {
        Context context = instrumentation.getTargetContext();
        File media = new File(context.getFilesDir(), "media");
        Files.createDirectories(media.toPath());
        File clip = File.createTempFile("playback-", ".mp4", media);
        MediaViewerActivity viewer = null;
        try {
            try (InputStream input = context.getAssets().open("playback.mp4")) {
                Files.copy(input, clip.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            viewer = (MediaViewerActivity) instrumentation.startActivitySync(
                    new Intent(context, MediaViewerActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                            .putExtra("attachment_path", clip.getAbsolutePath())
                            .putExtra("attachment_mime", "video/mp4"));
            MediaViewerActivity screen = viewer;
            IntSupplier position = () -> onMain(instrumentation, () ->
                    GalleryProbe.findView(screen.getWindow().getDecorView(), VideoView.class).getCurrentPosition());
            GalleryProbe.await(() -> onMain(instrumentation, () -> {
                SeekBar seek = GalleryProbe.findView(screen.getWindow().getDecorView(), SeekBar.class);
                return seek != null && seek.isEnabled() && seek.getMax() >= 5000 ? 1 : 0;
            }) == 1, "Synthetic MP4 did not prepare in the viewer");
            int initial = position.getAsInt();
            GalleryProbe.press(instrumentation.getUiAutomation(), "Play");
            GalleryProbe.await(() -> position.getAsInt() >= initial + 350, "Video did not advance");
            GalleryProbe.press(instrumentation.getUiAutomation(), "Pause");
            int paused = position.getAsInt();
            SystemClock.sleep(350);
            if (Math.abs(position.getAsInt() - paused) > 100) {
                throw new AssertionError("Video continued after Pause");
            }
            GalleryProbe.press(instrumentation.getUiAutomation(), "Play");
            GalleryProbe.await(() -> position.getAsInt() >= paused + 350, "Video did not resume");
        } finally {
            if (viewer != null) instrumentation.runOnMainSync(viewer::finish);
            instrumentation.waitForIdleSync();
            Files.deleteIfExists(clip.toPath());
        }
    }

    private static int onMain(Instrumentation instrumentation, IntSupplier read) {
        AtomicInteger result = new AtomicInteger();
        instrumentation.runOnMainSync(() -> result.set(read.getAsInt()));
        return result.get();
    }
}
