package dev.waview.app;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.ThumbnailUtils;
import android.os.PersistableBundle;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.util.LruCache;
import android.util.Size;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.PopupMenu;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

final class AttachmentCards {
    private static final ThreadPoolExecutor DECODER = new ThreadPoolExecutor(2, 2, 0,
            TimeUnit.SECONDS, new LinkedBlockingQueue<>());
    private final MainActivity activity;
    private final CalmUi ui;
    private int cacheEpoch;
    private Adapter activeAdapter;
    private final LruCache<String, Bitmap> thumbnails = new LruCache<String, Bitmap>(8 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap bitmap) {
            return bitmap.getAllocationByteCount();
        }
    };

    AttachmentCards(MainActivity activity, CalmUi ui) {
        this.activity = activity;
        this.ui = ui;
    }

    BaseAdapter adapter(boolean mediaScreen) {
        activeAdapter = new Adapter(mediaScreen);
        return activeAdapter;
    }

    void replace(List<MessageStore.Preview> rows) {
        replace(rows, null);
    }

    void replace(List<MessageStore.Preview> rows, MediaSequence sequence) {
        activeAdapter.rows = rows;
        activeAdapter.sequence = sequence;
        activeAdapter.notifyDataSetChanged();
    }

    void clearCache() {
        cacheEpoch++;
        thumbnails.evictAll();
    }

    private final class Adapter extends BaseAdapter {
        final boolean mediaScreen;
        List<MessageStore.Preview> rows = Collections.emptyList();
        MediaSequence sequence;

        Adapter(boolean mediaScreen) {
            this.mediaScreen = mediaScreen;
        }

        @Override public int getCount() { return mediaScreen ? (rows.size() + 1) / 2 : rows.size(); }
        @Override public MessageStore.Preview getItem(int position) {
            return rows.get(mediaScreen ? position * 2 : position);
        }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            if (mediaScreen) {
                GridRow row = recycled instanceof GridRow ? (GridRow) recycled : new GridRow();
                row.first.bind(getItem(position), null, sequence);
                int next = position * 2 + 1;
                row.second.setVisibility(next < rows.size() ? View.VISIBLE : View.INVISIBLE);
                if (next < rows.size()) row.second.bind(rows.get(next), null, sequence);
                else row.second.cancel();
                return row;
            }
            Card row = recycled instanceof Card ? (Card) recycled : new Card(false);
            MessageStore.Preview preview = getItem(position);
            LocalDate day = day(preview.messageTime);
            row.bind(preview, position == 0 || !day.equals(day(rows.get(position - 1).messageTime))
                    ? android.text.format.DateUtils.formatDateTime(activity, preview.messageTime,
                            android.text.format.DateUtils.FORMAT_SHOW_DATE | android.text.format.DateUtils.FORMAT_SHOW_YEAR)
                    : null, sequence);
            return row;
        }
    }

    private static LocalDate day(long timestamp) {
        return Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()).toLocalDate();
    }

    private final class GridRow extends LinearLayout {
        final Card first = new Card(true);
        final Card second = new Card(true);

        GridRow() {
            super(activity);
            setBaselineAligned(false);
            LayoutParams left = new LayoutParams(0, -2, 1);
            left.setMarginEnd(ui.dp(6));
            addView(first, left);
            addView(second, new LayoutParams(0, -2, 1));
        }
    }

    private final class Card extends LinearLayout {
        final boolean mediaScreen;
        final TextView title, body, stamp, state, separator;
        final ImageView image;
        final View actions;
        Future<?> task;
        int binding;

        Card(boolean mediaScreen) {
            super(activity);
            this.mediaScreen = mediaScreen;
            setOrientation(VERTICAL);
            ui.pad(this, 0, 0, 0, 8);
            separator = ui.medium("", CalmUi.META, ui.palette.muted);
            separator.setGravity(Gravity.CENTER);
            separator.setAccessibilityHeading(true);
            separator.setBackground(ui.shape(ui.palette.tint, 14, false));
            ui.pad(separator, 12, 5, 12, 5);
            LayoutParams dateLabel = new LayoutParams(-2, -2);
            dateLabel.gravity = Gravity.CENTER_HORIZONTAL;
            dateLabel.bottomMargin = ui.dp(8);
            addView(separator, dateLabel);

            LinearLayout content = ui.column();
            ui.pad(content, 10, 6, 8, 8);
            content.setBackground(ui.shape(ui.palette.surface, 14, mediaScreen));
            LayoutParams bubble = new LayoutParams(-1, -2);
            if (!mediaScreen) bubble.setMarginEnd(ui.dp(24));
            addView(content, bubble);
            image = new ImageView(activity);
            image.setScaleType(mediaScreen ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
            image.setBackground(ui.shape(ui.palette.tint, 10, false));
            image.setClipToOutline(true);
            if (mediaScreen) content.addView(image, new LayoutParams(-1, ui.dp(108)));

            LinearLayout header = ui.row();
            title = ui.medium("", CalmUi.BODY, mediaScreen ? ui.palette.text : ui.palette.accent);
            if (mediaScreen) {
                title.setMaxLines(2);
                title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            }
            header.addView(title, new LayoutParams(0, -2, 1));
            actions = ui.iconButton(mediaScreen ? "Attachment actions" : "Saved preview actions", "More");
            header.addView(actions, new LayoutParams(ui.dp(CalmUi.TARGET), ui.dp(CalmUi.TARGET)));
            content.addView(header);
            body = ui.text("", CalmUi.BODY, ui.palette.text);
            body.setTextIsSelectable(!mediaScreen);
            if (!mediaScreen) body.setCustomSelectionActionModeCallback(new ActionMode.Callback() {
                @Override public boolean onCreateActionMode(ActionMode mode, Menu menu) { return true; }
                @Override public boolean onPrepareActionMode(ActionMode mode, Menu menu) { return false; }
                @Override public void onDestroyActionMode(ActionMode mode) {}
                @Override public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                    if (item.getItemId() != android.R.id.copy) return false;
                    int start = Math.min(body.getSelectionStart(), body.getSelectionEnd());
                    int end = Math.max(body.getSelectionStart(), body.getSelectionEnd());
                    if (start >= 0 && end > start) copyPreview(body.getText().subSequence(start, end));
                    mode.finish();
                    return true;
                }
            });
            if (mediaScreen) {
                body.setMaxLines(2);
                body.setEllipsize(android.text.TextUtils.TruncateAt.END);
            }
            content.addView(body);
            if (!mediaScreen) content.addView(image, new LayoutParams(-1, ui.dp(168)));
            state = ui.text("", CalmUi.META, ui.palette.muted);
            ui.pad(state, 0, 4, 0, 4);
            content.addView(state);
            stamp = ui.text("", CalmUi.META, ui.palette.muted);
            if (!mediaScreen) stamp.setGravity(Gravity.END);
            content.addView(stamp);
        }

        @Override protected void onDetachedFromWindow() {
            cancel();
            super.onDetachedFromWindow();
        }

        private void cancel() {
            if (task == null) return;
            task.cancel(false);
            if (task instanceof Runnable) DECODER.remove((Runnable) task);
            task = null;
            binding++;
        }

        void bind(MessageStore.Preview preview, String dateLabel, MediaSequence sequence) {
            cancel();
            int token = ++binding;
            int epoch = cacheEpoch;
            String path = preview.mediaPath;
            String mime = preview.mediaMime;
            String heading = mediaScreen || preview.sender.isEmpty() ? preview.chat : preview.sender;
            title.setText(heading);
            title.setVisibility(heading.isEmpty() ? GONE : VISIBLE);
            body.setText(preview.body);
            body.setVisibility(preview.body.isEmpty() ? GONE : VISIBLE);
            stamp.setText(mediaScreen ? Dashboard.date(preview.messageTime)
                    : java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(new java.util.Date(preview.messageTime)));
            image.setImageDrawable(null);
            image.setVisibility(GONE);
            separator.setText(dateLabel);
            separator.setVisibility(dateLabel == null ? GONE : VISIBLE);
            int kind = MediaViewerActivity.kind(mime);
            boolean canOpen = path != null && kind != MediaViewerActivity.OTHER;
            actions.setVisibility(preview.pageKey != null || path != null || !preview.body.isEmpty()
                    ? VISIBLE : GONE);
            actions.setOnClickListener(view -> menu(view, preview, canOpen, kind, sequence));
            image.setOnClickListener(canOpen ? view -> MediaViewerActivity.open(activity, preview, sequence) : null);
            image.setContentDescription(canOpen ? (kind == MediaViewerActivity.VIDEO ? "Open saved video" : "Open saved photo") : null);
            image.setImportantForAccessibility(canOpen ? IMPORTANT_FOR_ACCESSIBILITY_YES : IMPORTANT_FOR_ACCESSIBILITY_NO);
            state.setVisibility(path != null || mime != null ? VISIBLE : GONE);
            state.setText(path == null ? MediaFiles.unavailableLabel(preview.mediaState)
                    : kind == MediaViewerActivity.OTHER ? CaptureService.mediaLabel(mime) + " saved · no built-in viewer"
                    : CaptureService.mediaLabel(mime) + " saved");
            if (mediaScreen || (canOpen && kind == MediaViewerActivity.VIDEO)) {
                image.setScaleType(ImageView.ScaleType.CENTER);
                image.setImageDrawable(ui.glyph(kind == MediaViewerActivity.VIDEO ? "Video" : "Media", ui.palette.muted));
                image.setVisibility(VISIBLE);
            }
            if (!canOpen) return;

            Bitmap cached = thumbnails.get(path);
            if (cached != null) {
                show(cached);
                return;
            }
            task = DECODER.submit(() -> {
                Bitmap bitmap = kind == MediaViewerActivity.VIDEO ? videoThumbnail(path) : decode(path);
                activity.runOnUiThread(() -> {
                    if (binding != token || cacheEpoch != epoch || activity.isDestroyed()) return;
                    task = null;
                    if (bitmap != null) thumbnails.put(path, bitmap);
                    if (bitmap != null) show(bitmap);
                    else if (kind == MediaViewerActivity.PHOTO) state.setText("Photo preview unavailable · open for details");
                });
            });
        }

        private void menu(View anchor, MessageStore.Preview preview, boolean canOpen, int kind,
                          MediaSequence sequence) {
            PopupMenu popup = new PopupMenu(activity, anchor);
            if (!preview.body.isEmpty()) {
                popup.getMenu().add("Copy saved preview").setOnMenuItemClickListener(item -> {
                    copyPreview(preview.body);
                    return true;
                });
            }
            if (canOpen) popup.getMenu().add(kind == MediaViewerActivity.VIDEO ? "Open video" : "View photo")
                    .setOnMenuItemClickListener(item -> {
                        MediaViewerActivity.open(activity, preview, sequence);
                        return true;
                    });
            if (preview.mediaPath != null) popup.getMenu().add("Save media").setOnMenuItemClickListener(item -> {
                activity.chooseMediaDestination(preview);
                return true;
            });
            if (preview.pageKey != null) popup.getMenu().add(mediaScreen ? "Delete attachment" : "Delete saved preview")
                    .setOnMenuItemClickListener(item -> {
                        activity.confirmDeletePreview(preview, mediaScreen);
                        return true;
                    });
            popup.show();
        }

        private void show(Bitmap bitmap) {
            image.setScaleType(mediaScreen ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
            image.setImageBitmap(bitmap);
            image.setVisibility(VISIBLE);
        }
    }

    private void copyPreview(CharSequence text) {
        activity.getSystemService(ClipboardManager.class).setPrimaryClip(sensitivePreviewClip(text));
    }

    static ClipData sensitivePreviewClip(CharSequence text) {
        ClipData clip = ClipData.newPlainText("Saved preview", text);
        PersistableBundle extras = new PersistableBundle();
        extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
        clip.getDescription().setExtras(extras);
        return clip;
    }

    private static Bitmap videoThumbnail(String path) {
        return videoThumbnail(path, 320);
    }

    static Bitmap videoThumbnail(String path, int size) {
        try {
            return ThumbnailUtils.createVideoThumbnail(new File(path), new Size(size, size), null);
        } catch (IOException | RuntimeException failure) {
            return null;
        }
    }

    private static Bitmap decode(String path) {
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, options);
            if (options.outWidth <= 0 || options.outHeight <= 0) return null;
            options.inSampleSize = 1;
            while (options.outWidth / options.inSampleSize > 640
                    || options.outHeight / options.inSampleSize > 640) options.inSampleSize *= 2;
            options.inJustDecodeBounds = false;
            return BitmapFactory.decodeFile(path, options);
        } catch (RuntimeException failure) {
            return null;
        }
    }
}
