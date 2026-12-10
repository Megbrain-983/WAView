package dev.waview.app;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Insets;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class MediaViewerActivity extends ProtectedActivity {
    static final int OTHER = 0, PHOTO = 1, VIDEO = 2;
    private static final int SAVE = 1;
    private static final int IMAGE_LIMIT = 2048;
    private static final ExecutorService LOADER = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable progress = this::updateProgress;

    private CalmUi ui;
    private FrameLayout stage;
    private TextView message, clock;
    private Button save, play;
    private SeekBar seek;
    private LinearLayout controls;
    private VideoView video;
    private Future<?> load;
    private String path, mime;
    private long timestamp;
    private int position;
    private boolean prepared, dragging, resumed;

    static void open(MainActivity activity, MessageStore.Preview preview) {
        if (!activity.hasContentAccess()) return;
        activity.startActivity(new Intent(activity, MediaViewerActivity.class)
                .putExtra("attachment_path", preview.mediaPath)
                .putExtra("attachment_mime", preview.mediaMime)
                .putExtra("attachment_time", preview.messageTime));
    }

    static int kind(String mime) {
        if (mime == null) return OTHER;
        if (mime.startsWith("image/")) return PHOTO;
        return mime.startsWith("video/") ? VIDEO : OTHER;
    }

    @Override
    protected void onCreate(Bundle state) {
        AppAppearance.selected(this).apply(this);
        super.onCreate(state);
        mime = getIntent().getStringExtra("attachment_mime");
        timestamp = getIntent().getLongExtra("attachment_time", 0);
        position = state == null ? 0 : state.getInt("position");
        ui = new CalmUi(this);
        buildView();

    }

    private void buildView() {
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarContrastEnforced(false);
        LinearLayout root = ui.column();
        root.setBackgroundColor(ui.palette.background);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });

        LinearLayout bar = ui.row();
        ui.pad(bar, 6, 2, 12, 2);
        View back = ui.iconButton("Back", "Back");
        back.setOnClickListener(view -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        TextView title = ui.heading(kind(mime) == VIDEO ? "Saved video"
                : kind(mime) == PHOTO ? "Saved photo" : "Saved attachment", 19);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(bar);
        root.addView(ui.divider());

        stage = new FrameLayout(this);
        stage.setBackgroundColor(ui.palette.tint);
        message = ui.text("Opening saved media…", 15, ui.palette.text);
        message.setGravity(Gravity.CENTER);
        ui.pad(message, 12, 10, 12, 10);
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        stage.addView(message, new FrameLayout.LayoutParams(-1, -1));
        root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));

        controls = ui.column();
        ui.pad(controls, 12, 4, 12, 2);
        controls.setVisibility(View.GONE);
        root.addView(controls);
        root.addView(ui.divider());
        LinearLayout actions = ui.column();
        ui.pad(actions, 12, 6, 12, 6);
        save = ui.button("Save media", ui.palette.tint);
        save.setEnabled(false);
        save.setOnClickListener(view -> chooseDestination());
        actions.addView(save, new LinearLayout.LayoutParams(-1, -2));
        root.addView(actions);
        setProtectedContent(root);
        root.post(() -> ui.palette.applySystemBars(root));
    }

    static File localAttachment(File store, String name) throws IOException {
        File file = MediaFiles.ownedAttachment(store, name);
        return file != null && MessageStore.mediaExists(file.getPath()) ? file : null;
    }

    static int[] imageSize(int width, int height) {
        int largest = Math.max(width, height);
        if (largest <= IMAGE_LIMIT) return new int[]{width, height};
        return new int[]{Math.max(1, Math.round(width * (IMAGE_LIMIT / (float) largest))),
                Math.max(1, Math.round(height * (IMAGE_LIMIT / (float) largest)))};
    }

    private void loadMedia(String attachmentPath) {
        File file;
        try {
            file = MediaFiles.ownedAttachment(getFilesDir(), attachmentPath);
        } catch (IOException | RuntimeException failure) {
            file = null;
        }
        MediaFiles.State state = MediaFiles.state(file == null ? null : file.getPath(), mime);
        if (state != MediaFiles.State.SAVED) {
            deliver(() -> message.setText(MediaFiles.unavailableLabel(state)));
            return;
        }
        String loadedPath = file.getAbsolutePath();
        if (kind(mime) == VIDEO) {
            deliver(() -> {
                path = loadedPath;
                save.setEnabled(true);
                openVideo();
            });
        } else if (kind(mime) == PHOTO) {
            android.graphics.Bitmap bitmap = null;
            String problem = photoFailure(0);
            try {
                bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file), (decoder, info, source) -> {
                    int[] size = imageSize(info.getSize().getWidth(), info.getSize().getHeight());
                    decoder.setTargetSize(size[0], size[1]);
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
            } catch (ImageDecoder.DecodeException failure) {
                problem = photoFailure(failure.getError());
            } catch (IOException | RuntimeException failure) {}
            android.graphics.Bitmap result = bitmap;
            String errorText = problem;
            deliver(() -> {
                path = loadedPath;
                save.setEnabled(true);
                if (result == null) {
                    message.setText(errorText);
                    return;
                }
                ImageView photo = new ImageView(this);
                photo.setScaleType(ImageView.ScaleType.FIT_CENTER);
                photo.setContentDescription("Saved photo");
                photo.setImageBitmap(result);
                stage.addView(photo, 0, new FrameLayout.LayoutParams(-1, -1));
                message.setVisibility(View.GONE);
            });
        } else {
            deliver(() -> {
                path = loadedPath;
                save.setEnabled(true);
                message.setText("This attachment type has no built-in viewer. You can still save it.");
            });
        }
    }

    static String photoFailure(int reason) {
        if (reason == ImageDecoder.DecodeException.SOURCE_INCOMPLETE) {
            return "This photo is incomplete. You can still save the stored file.";
        }
        if (reason == ImageDecoder.DecodeException.SOURCE_MALFORMED_DATA) {
            return "This photo is damaged. You can still save the stored file.";
        }
        return "This photo could not be decoded. You can still save the stored file.";
    }

    private static String videoFailure(int reason) {
        if (reason == MediaPlayer.MEDIA_ERROR_MALFORMED) {
            return "This video is damaged. You can still save the stored file.";
        }
        if (reason == MediaPlayer.MEDIA_ERROR_UNSUPPORTED) {
            return "This video format is unsupported on this device. You can still save it.";
        }
        return "This video could not be played. You can still save the stored file.";
    }

    private void deliver(Runnable action) {
        runOnUiThread(() -> {
            if (!isDestroyed() && !isFinishing()) action.run();
        });
    }

    private void openVideo() {
        video = new VideoView(this);
        video.setContentDescription("Saved video");
        stage.addView(video, 0, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        LinearLayout transport = ui.row();
        play = ui.button("Play", ui.palette.tint);
        play.setEnabled(false);
        play.setOnClickListener(view -> togglePlayback());
        transport.addView(play, new LinearLayout.LayoutParams(-2, -2));
        seek = new SeekBar(this);
        seek.setContentDescription("Video position");
        seek.setMinimumHeight(ui.dp(48));
        seek.setEnabled(false);
        transport.addView(seek, new LinearLayout.LayoutParams(0, -2, 1));
        controls.addView(transport);
        clock = ui.text("", 13, ui.palette.muted);
        ui.pad(clock, 0, 0, 0, 4);
        controls.addView(clock);
        controls.setVisibility(View.VISIBLE);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar bar) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                dragging = false;
                seekVideo(bar.getProgress());
            }
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && !dragging) seekVideo(progress);
                if (fromUser) showTime(progress);
            }
        });
        video.setOnPreparedListener(player -> {
            prepared = true;
            seek.setMax(Math.max(0, video.getDuration()));
            position = Math.min(position, seek.getMax());
            seek.setProgress(position);
            if (seek.getMax() > 0) video.seekTo(Math.max(1, position));
            seek.setEnabled(seek.getMax() > 0);
            play.setEnabled(true);
            play.setText("Play");
            showTime(position);
            message.setVisibility(View.GONE);
        });
        video.setOnCompletionListener(player -> {
            position = 0;
            video.seekTo(0);
            seek.setProgress(0);
            play.setText("Play");
            showTime(0);
            main.removeCallbacks(progress);
        });
        video.setOnErrorListener((player, what, extra) -> {
            prepared = false;
            main.removeCallbacks(progress);
            controls.setVisibility(View.GONE);
            message.setText(videoFailure(extra));
            message.setVisibility(View.VISIBLE);
            return true;
        });
        try {
            video.setVideoPath(path);
        } catch (RuntimeException failure) {
            controls.setVisibility(View.GONE);
            message.setText(videoFailure(0));
        }
    }

    private void seekVideo(int time) {
        if (!prepared) return;
        position = time;
        video.seekTo(time);
    }

    private void togglePlayback() {
        if (!prepared) return;
        if (video.isPlaying()) {
            pauseVideo();
        } else {
            video.start();
            play.setText("Pause");
            updateProgress();
        }
    }

    private void updateProgress() {
        main.removeCallbacks(progress);
        if (!prepared || !resumed || !video.isPlaying()) return;
        if (!dragging) {
            position = video.getCurrentPosition();
            seek.setProgress(position);
            showTime(position);
        }
        main.postDelayed(progress, 300);
    }

    private void showTime(int time) {
        clock.setText(DateUtils.formatElapsedTime(time / 1000) + " / "
                + DateUtils.formatElapsedTime(seek.getMax() / 1000));
    }

    private void pauseVideo() {
        main.removeCallbacks(progress);
        if (prepared && video.isPlaying()) {
            position = video.getCurrentPosition();
            video.pause();
        }
        if (prepared) {
            seek.setProgress(position);
            showTime(position);
        }
        if (play != null) play.setText("Play");
    }

    private void chooseDestination() {
        if (!hasContentAccess() || path == null) return;
        try {
            startActivityForResult(MediaExport.destination(mime, timestamp), SAVE);
        } catch (ActivityNotFoundException failure) {
            Toast.makeText(this, "No file picker is available", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == SAVE && result == RESULT_OK && data != null && data.getData() != null) {
            // The picker may return before the background loader runs after activity recreation.
            String source = path == null ? getIntent().getStringExtra("attachment_path") : path;
            if (source != null) {
                Uri destination = data.getData();
                afterPicker(true, () -> MediaExport.save(this, source, destination));
            }
        }
    }

    @Override
    void onContentAccessChanged(boolean allowed) {
        if (allowed && load == null) {
            load = LOADER.submit(() -> loadMedia(getIntent().getStringExtra("attachment_path")));
        } else if (!allowed) {
            pauseVideo();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
    }

    @Override protected void onPause() {
        resumed = false;
        pauseVideo();
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("position", prepared && video.isPlaying() ? video.getCurrentPosition() : position);
    }

    @Override protected void onDestroy() {
        main.removeCallbacks(progress);
        if (load != null) load.cancel(true);
        if (video != null) video.stopPlayback();
        super.onDestroy();
    }
}
