package dev.waview.app;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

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
        activeAdapter.rows = rows;
        activeAdapter.notifyDataSetChanged();
    }

    void clearCache() {
        cacheEpoch++;
        thumbnails.evictAll();
    }

    private final class Adapter extends BaseAdapter {
        final boolean mediaScreen;
        List<MessageStore.Preview> rows = Collections.emptyList();

        Adapter(boolean mediaScreen) {
            this.mediaScreen = mediaScreen;
        }

        @Override public int getCount() { return rows.size(); }
        @Override public MessageStore.Preview getItem(int position) { return rows.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            Card row = recycled instanceof Card ? (Card) recycled : new Card();
            row.bind(getItem(position), mediaScreen);
            return row;
        }
    }

    private final class Card extends LinearLayout {
        final TextView title, body, stamp, state;
        final ImageView image;
        final Button save, open;
        Future<?> task;
        int binding;

        Card() {
            super(activity);
            setOrientation(VERTICAL);
            ui.pad(this, 0, 0, 0, 8);
            LinearLayout content = ui.column();
            ui.pad(content, 14, 12, 14, 12);
            content.setBackground(ui.shape(ui.palette.surface, 16, true));
            title = ui.heading("", 15);
            content.addView(title);
            body = ui.text("", 15, ui.palette.text);
            body.setTextIsSelectable(true);
            ui.pad(body, 0, 4, 0, 4);
            content.addView(body);
            stamp = ui.text("", 12, ui.palette.muted);
            content.addView(stamp);
            image = new ImageView(activity);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setBackground(ui.shape(ui.palette.tint, 12, false));
            image.setClipToOutline(true);
            image.setContentDescription("Saved photo");
            LayoutParams picture = new LayoutParams(-1, ui.dp(168));
            picture.topMargin = ui.dp(8);
            content.addView(image, picture);
            state = ui.text("", 13, ui.palette.muted);
            ui.pad(state, 0, 7, 0, 4);
            content.addView(state);
            LinearLayout actions = ui.row();
            open = ui.button("View photo", ui.palette.tint);
            LayoutParams openSpace = new LayoutParams(0, -2, 1);
            openSpace.setMarginEnd(ui.dp(8));
            actions.addView(open, openSpace);
            save = ui.button("Save media", ui.palette.tint);
            actions.addView(save, new LayoutParams(0, -2, 1));
            content.addView(actions);
            addView(content);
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

        void bind(MessageStore.Preview preview, boolean mediaScreen) {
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
            stamp.setText(Dashboard.date(preview.messageTime));
            image.setImageDrawable(null);
            image.setVisibility(GONE);
            int kind = MediaViewerActivity.kind(mime);
            boolean canOpen = path != null && kind != MediaViewerActivity.OTHER;
            open.setVisibility(canOpen ? VISIBLE : GONE);
            open.setText(kind == MediaViewerActivity.VIDEO ? "Open video" : "View photo");
            open.setOnClickListener(canOpen ? view -> MediaViewerActivity.open(activity, preview) : null);
            image.setOnClickListener(canOpen ? view -> MediaViewerActivity.open(activity, preview) : null);
            image.setContentDescription(canOpen ? "Open saved photo" : "Saved photo");
            save.setVisibility(path == null ? GONE : VISIBLE);
            save.setOnClickListener(path == null ? null : view -> activity.chooseMediaDestination(preview));
            state.setVisibility(path != null || mime != null ? VISIBLE : GONE);
            state.setText(path == null ? MediaFiles.unavailableLabel(preview.mediaState)
                    : kind == MediaViewerActivity.OTHER ? CaptureService.mediaLabel(mime) + " saved · no built-in viewer"
                    : CaptureService.mediaLabel(mime) + " saved");
            if (path == null || mime == null || !mime.startsWith("image/")) return;

            Bitmap cached = thumbnails.get(path);
            if (cached != null) {
                show(cached);
                return;
            }
            task = DECODER.submit(() -> {
                Bitmap bitmap = decode(path);
                activity.runOnUiThread(() -> {
                    if (binding != token || cacheEpoch != epoch || activity.isDestroyed()) return;
                    task = null;
                    if (bitmap != null) thumbnails.put(path, bitmap);
                    show(bitmap);
                });
            });
        }

        private void show(Bitmap bitmap) {
            if (bitmap == null) {
                state.setText("Photo preview unavailable · open for details");
                return;
            }
            image.setImageBitmap(bitmap);
            image.setVisibility(VISIBLE);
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
