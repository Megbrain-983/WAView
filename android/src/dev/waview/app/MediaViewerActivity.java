package dev.waview.app;

import android.app.Activity;
import android.animation.ValueAnimator;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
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

public final class MediaViewerActivity extends Activity {
    static final int OTHER = 0, PHOTO = 1, VIDEO = 2;
    private static final int SAVE = 1;
    private static final int IMAGE_LIMIT = 2048;
    private static final ExecutorService LOADER = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable progress = this::updateProgress;

    private CalmUi ui;
    private HorizontalSwipeLayout stage;
    private TextView title, message, clock;
    private Button save, play, previousButton, nextButton;
    private SeekBar seek;
    private LinearLayout controls;
    private VideoView video;
    private ZoomableImageView photo;
    private ImageView videoPoster;
    private Future<?> load;
    private MediaSequence sequence;
    private MessageStore.PageKey currentKey;
    private MessageStore.Preview previous, next;
    private String attachmentPath, path, mime, pendingSave;
    private long timestamp;
    private int position, generation;
    private boolean prepared, dragging, resumed, posterFading;

    static Intent intent(android.content.Context context, MessageStore.Preview preview, MediaSequence sequence) {
        Intent intent = new Intent(context, MediaViewerActivity.class)
                .putExtra("attachment_path", preview.mediaPath)
                .putExtra("attachment_mime", preview.mediaMime)
                .putExtra("attachment_time", preview.messageTime);
        if (sequence != null && preview.pageKey != null) {
            intent.putExtra("sequence", sequence.bundle());
            intent.putExtra("attachment_id", preview.pageKey.id);
        }
        return intent;
    }

    static void open(MainActivity activity, MessageStore.Preview preview, MediaSequence sequence) {
        activity.startActivity(intent(activity, preview, sequence));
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
        Bundle item = state == null ? getIntent().getExtras() : state;
        if (item == null) item = Bundle.EMPTY;
        sequence = MediaSequence.from(getIntent().getBundleExtra("sequence"));
        attachmentPath = item.getString("attachment_path");
        mime = item.getString("attachment_mime");
        timestamp = item.getLong("attachment_time");
        if (item.containsKey("attachment_id")) {
            currentKey = new MessageStore.PageKey(timestamp, item.getLong("attachment_id"));
        }
        pendingSave = item.getString("pending_save");
        position = state == null ? 0 : state.getInt("position");
        ui = new CalmUi(this);
        buildView();
        startItemLoad(0);
    }

    private void buildView() {
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarContrastEnforced(false);
        LinearLayout root = ui.column();
        root.setBackgroundColor(ui.palette.background);
        View statusInset = ui.headerInset(root);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(safe.left, 0, safe.right, safe.bottom);
            ui.setInsetHeight(statusInset, safe.top);
            return insets;
        });

        LinearLayout bar = ui.row();
        bar.setBackgroundColor(ui.palette.header);
        bar.setMinimumHeight(ui.dp(64));
        ui.pad(bar, 8, 4, CalmUi.GUTTER, 4);
        View back = ui.iconButton("Back", "Back");
        back.setOnClickListener(view -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        title = ui.heading("", 24);
        title.setAccessibilityHeading(true);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(bar);
        root.addView(ui.divider());

        stage = new HorizontalSwipeLayout(this, ui.dp(64), this::canSwipe, this::move);
        stage.followFinger(view -> view == photo);
        stage.setBackgroundColor(ui.palette.conversation);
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
        if (sequence != null && currentKey != null) {
            LinearLayout navigation = ui.row();
            previousButton = ui.button("Previous", ui.palette.tint);
            nextButton = ui.button("Next", ui.palette.tint);
            previousButton.setContentDescription("Previous media");
            nextButton.setContentDescription("Next media");
            previousButton.setOnClickListener(view -> move(-1));
            nextButton.setOnClickListener(view -> move(1));
            navigation.addView(previousButton, new LinearLayout.LayoutParams(0, -2, 1));
            LinearLayout.LayoutParams nextLayout = new LinearLayout.LayoutParams(0, -2, 1);
            nextLayout.setMarginStart(ui.dp(8));
            navigation.addView(nextButton, nextLayout);
            actions.addView(navigation);
        }
        save = ui.button("Save media", ui.palette.tint);
        save.setCompoundDrawablePadding(ui.dp(8));
        save.setCompoundDrawablesRelativeWithIntrinsicBounds(ui.glyph("Import", ui.palette.accent, 20), null, null, null);
        ui.centerButtonIconAndText(save);
        save.setEnabled(false);
        save.setOnClickListener(view -> chooseDestination());
        actions.addView(save, new LinearLayout.LayoutParams(-1, -2));
        root.addView(actions);
        setContentView(root);
        root.post(() -> ui.palette.applySystemBars(root));
    }

    private boolean canSwipe() {
        return pendingSave == null && (previous != null || next != null) && (photo == null || photo.isAtFit());
    }

    private void move(int direction) {
        MessageStore.Preview target = direction > 0 ? next : previous;
        if (target == null || pendingSave != null) return;
        attachmentPath = target.mediaPath;
        mime = target.mediaMime;
        timestamp = target.messageTime;
        currentKey = target.pageKey;
        startItemLoad(direction);
    }

    private void startItemLoad(int direction) {
        int token = ++generation;
        if (load != null) load.cancel(true);
        if (direction == 0) {
            updateTitle();
        } else {
            // Keep the current frame visible until the next item is ready to display.
            pauseVideo();
            if (play != null) play.setEnabled(false);
            if (seek != null) seek.setEnabled(false);
            position = 0;
        }
        path = null;
        save.setEnabled(false);
        updateNeighbors(null, null);

        String selectedPath = attachmentPath, selectedMime = mime;
        MessageStore.PageKey selectedKey = currentKey;
        load = LOADER.submit(() -> {
            loadMedia(selectedPath, selectedMime, token, direction);
            if (sequence == null || selectedKey == null || Thread.currentThread().isInterrupted()) return;
            try {
                MessageStore store = MessageStore.get(this);
                MessageStore.Preview before = store.neighboringMedia(sequence, selectedKey, false);
                MessageStore.Preview after = store.neighboringMedia(sequence, selectedKey, true);
                deliver(token, () -> updateNeighbors(before, after));
            } catch (RuntimeException failure) {
                deliver(token, () -> Toast.makeText(this, "Unable to browse nearby media", Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void updateTitle() {
        title.setText(kind(mime) == VIDEO ? "Saved video" : kind(mime) == PHOTO ? "Saved photo" : "Saved attachment");
    }

    private void replaceDisplay(String loadedPath) {
        stopVideo();
        if (photo != null) {
            stage.removeView(photo);
            photo = null;
        }
        updateTitle();
        message.setVisibility(View.GONE);
        path = loadedPath;
        save.setEnabled(path != null);
    }

    private void showMessage(String text) {
        message.setText(text);
        message.setVisibility(View.VISIBLE);
    }

    private void updateNeighbors(MessageStore.Preview before, MessageStore.Preview after) {
        previous = before;
        next = after;
        if (previousButton != null) {
            previousButton.setEnabled(before != null);
            nextButton.setEnabled(after != null);
        }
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

    private void loadMedia(String attachmentPath, String mime, int token, int direction) {
        File file;
        try {
            file = MediaFiles.ownedAttachment(getFilesDir(), attachmentPath);
        } catch (IOException | RuntimeException failure) {
            file = null;
        }
        MediaFiles.State state = MediaFiles.state(file == null ? null : file.getPath(), mime);
        if (state != MediaFiles.State.SAVED) {
            deliver(token, () -> {
                replaceDisplay(null);
                showMessage(MediaFiles.unavailableLabel(state));
            });
            return;
        }
        String loadedPath = file.getAbsolutePath();
        if (kind(mime) == VIDEO) {
            Bitmap poster = direction == 0 ? null : AttachmentCards.videoThumbnail(loadedPath, 960);
            deliver(token, () -> {
                replaceDisplay(loadedPath);
                openVideo(poster, direction);
            });
        } else if (kind(mime) == PHOTO) {
            Bitmap bitmap = null;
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
            Bitmap result = bitmap;
            String errorText = problem;
            deliver(token, () -> {
                replaceDisplay(loadedPath);
                if (result == null) {
                    showMessage(errorText);
                    return;
                }
                photo = new ZoomableImageView(this, result);
                stage.addView(photo, 0, new FrameLayout.LayoutParams(-1, -1));
                if (direction != 0) stage.revealPage(photo, direction);
            });
        } else {
            deliver(token, () -> {
                replaceDisplay(loadedPath);
                showMessage("This attachment type has no built-in viewer. You can still save it.");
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

    private void deliver(int token, Runnable action) {
        runOnUiThread(() -> {
            if (token == generation && !isDestroyed() && !isFinishing()) action.run();
        });
    }

    private void openVideo(Bitmap poster, int direction) {
        int token = generation;
        video = new VideoView(this);
        video.setContentDescription("Saved video");
        stage.addView(video, 0, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        if (poster == null) {
            if (direction == 0) showMessage("Opening saved media…");
        } else {
            videoPoster = new ImageView(this);
            videoPoster.setImageBitmap(poster);
            videoPoster.setScaleType(ImageView.ScaleType.FIT_CENTER);
            videoPoster.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            stage.addView(videoPoster, 1, new FrameLayout.LayoutParams(-1, -1));
            stage.revealPage(videoPoster, direction);
        }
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
            if (token != generation) return;
            prepared = true;
            if (videoPoster != null) player.setOnSeekCompleteListener(ignored -> {
                if (token == generation) fadeVideoPoster();
            });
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
        video.setOnInfoListener((player, what, extra) -> {
            if (token == generation && what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) fadeVideoPoster();
            return false;
        });
        video.setOnCompletionListener(player -> {
            if (token != generation) return;
            position = 0;
            video.seekTo(0);
            seek.setProgress(0);
            play.setText("Play");
            showTime(0);
            main.removeCallbacks(progress);
        });
        video.setOnErrorListener((player, what, extra) -> {
            if (token != generation) return true;
            prepared = false;
            main.removeCallbacks(progress);
            removeVideoPoster();
            controls.setVisibility(View.GONE);
            showMessage(videoFailure(extra));
            return true;
        });
        try {
            video.setVideoPath(path);
        } catch (RuntimeException failure) {
            removeVideoPoster();
            controls.setVisibility(View.GONE);
            showMessage(videoFailure(0));
        }
    }

    private void fadeVideoPoster() {
        ImageView poster = videoPoster;
        if (poster == null || posterFading) return;
        poster.animate().cancel();
        if (ValueAnimator.areAnimatorsEnabled()) {
            posterFading = true;
            poster.animate().translationX(0).alpha(0f).setDuration(120)
                    .withEndAction(() -> {
                        if (videoPoster == poster) removeVideoPoster();
                    }).start();
        } else {
            removeVideoPoster();
        }
    }

    private void removeVideoPoster() {
        if (videoPoster == null) return;
        videoPoster.animate().cancel();
        stage.removeView(videoPoster);
        videoPoster = null;
        posterFading = false;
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

    private void stopVideo() {
        main.removeCallbacks(progress);
        removeVideoPoster();
        prepared = false;
        dragging = false;
        if (video != null) {
            video.setOnPreparedListener(null);
            video.setOnCompletionListener(null);
            video.setOnErrorListener(null);
            video.setOnInfoListener(null);
            video.stopPlayback();
            stage.removeView(video);
            video = null;
        }
        controls.removeAllViews();
        controls.setVisibility(View.GONE);
        play = null;
        seek = null;
    }

    private void chooseDestination() {
        if (path == null || pendingSave != null) return;
        pendingSave = path;
        try {
            startActivityForResult(MediaExport.destination(mime, timestamp), SAVE);
        } catch (ActivityNotFoundException | SecurityException failure) {
            pendingSave = null;
            Toast.makeText(this, "No file picker is available", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != SAVE) return;
        String source = pendingSave;
        pendingSave = null;
        if (source != null && result == RESULT_OK && data != null && data.getData() != null) {
            Uri destination = data.getData();
            MediaExport.save(this, source, destination);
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
        state.putString("attachment_path", attachmentPath);
        state.putString("attachment_mime", mime);
        state.putLong("attachment_time", timestamp);
        if (currentKey != null) state.putLong("attachment_id", currentKey.id);
        state.putString("pending_save", pendingSave);
    }

    @Override protected void onDestroy() {
        generation++;
        if (load != null) load.cancel(true);
        stopVideo();
        super.onDestroy();
    }
}
