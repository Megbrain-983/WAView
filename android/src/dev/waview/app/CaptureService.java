package dev.waview.app;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.Person;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

import static dev.waview.app.MediaDiagnostics.Outcome.*;
import static dev.waview.app.MediaDiagnostics.Source.NOTIFICATION;

public final class CaptureService extends NotificationListenerService {
    private static final String MEDIA_LOG = "WAViewMedia";
    private static final String UNKNOWN_MIME = "application/octet-stream";
    static final ExecutorService STORAGE = Executors.newSingleThreadExecutor();
    private static final AtomicLong GENERATION = new AtomicLong();
    static volatile boolean connected;
    private static volatile boolean clearing;

    static void discardPendingCaptures() {
        GENERATION.incrementAndGet();
    }

    // Runs on the storage executor with all final attachment writes.
    static void clearSavedData(Context context) {
        clearing = true;
        discardPendingCaptures();
        try {
            MediaArchive.disable(context);
            MessageStore.get(context).clear();
        } finally {
            discardPendingCaptures();
            clearing = false;
        }
    }

    private boolean captureAllowed(long generation) {
        return !clearing && connected && GENERATION.get() == generation && !CapturePrivacy.paused(this)
                && getSystemService(NotificationManager.class)
                .isNotificationListenerAccessGranted(new ComponentName(this, CaptureService.class));
    }

    @Override
    public void onListenerConnected() {
        discardPendingCaptures();
        connected = true;
        diagnostic("listener connected");
        UiUpdates.changed();
        if (CapturePrivacy.paused(this)) return;
        // Recover any previews still visible after the listener reconnects.
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active != null) {
                for (StatusBarNotification notification : active) onNotificationPosted(notification);
            }
        } catch (SecurityException failure) {
            diagnostic("listener replay unavailable");
        }
    }

    @Override
    public void onListenerDisconnected() {
        connected = false;
        discardPendingCaptures();
        diagnostic("listener disconnected");
        UiUpdates.changed();
    }

    @Override
    public void onDestroy() {
        connected = false;
        discardPendingCaptures();
        UiUpdates.changed();
        super.onDestroy();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification posted) {
        long generation = GENERATION.get();
        if (clearing || !connected || posted == null || CapturePrivacy.paused(this)) {
            return;
        }
        String packageName = posted.getPackageName();
        if (!"com.whatsapp".equals(packageName) && !"com.whatsapp.w4b".equals(packageName)) {
            return;
        }
        try {
            if (!isBackgroundStatus(posted.getNotification()) && MediaArchive.configured(this)) {
                MediaArchive.request(this, 2000, null);
            }
            List<MessageStore.Preview> previews = extract(posted);
            if (diagnosticsEnabled()) {
                int attachments = 0;
                for (MessageStore.Preview preview : previews) {
                    if (preview.mediaPath != null) attachments++;
                }
                diagnostic("extracted rows=" + previews.size() + " uriCandidates=" + attachments);
            }
            if (!previews.isEmpty()) {
                NotificationCapture.enqueue(this, previews, () -> captureAllowed(generation));
            }
        } catch (RuntimeException failure) {
            Log.w("WAView", "Could not parse a notification");
        }
    }

    static List<MessageStore.Preview> extract(StatusBarNotification posted) {
        List<MessageStore.Preview> previews = new ArrayList<>();
        Notification notification = posted.getNotification();
        if (notification == null || notification.extras == null) {
            diagnostic("matching notification missing extras");
            return previews;
        }
        if ((notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) {
            diagnostic("matching group summary skipped");
            return previews;
        }

        Bundle extras = notification.extras;
        String title = text(extras.getCharSequence(Notification.EXTRA_TITLE));
        String chat = text(extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE));
        if (chat.isEmpty()) {
            chat = title.isEmpty() ? "WhatsApp" : title;
        }

        long capturedAt = System.currentTimeMillis();
        String key = posted.getKey();
        String shortcut = notification.getShortcutId();
        if (shortcut != null && !shortcut.isEmpty()) {
            key = posted.getPackageName() + ":" + shortcut;
        }

        Parcelable[] bundles = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (diagnosticsEnabled()) {
            boolean picture = extras.containsKey(Notification.EXTRA_PICTURE)
                    || extras.containsKey(Notification.EXTRA_PICTURE_ICON);
            diagnostic("matching child messages=" + (bundles == null ? 0 : bundles.length)
                    + " pictureExtra=" + picture);
        }
        if (bundles != null && bundles.length > 0) {
            for (Notification.MessagingStyle.Message message
                    : Notification.MessagingStyle.Message.getMessagesFromBundleArray(bundles)) {
                String body = text(message.getText());
                Uri dataUri = message.getDataUri();
                String mime = message.getDataMimeType();
                Person person = message.getSenderPerson();
                diagnostic("message senderPresent=" + (person != null)
                        + " textPresent=" + !body.isEmpty() + " uriPresent=" + (dataUri != null)
                        + " mimePresent=" + (mime != null));
                if (body.isEmpty() && (dataUri != null || mime != null)) {
                    body = "[" + mediaLabel(mime) + "]";
                }
                String sender = person == null ? "" : text(person.getName());
                if (body.isEmpty()) {
                    continue;
                }
                // MessagingStyle uses a null sender for messages from the device user.
                if (person == null) {
                    continue;
                }
                long timestamp = message.getTimestamp() > 0
                        ? message.getTimestamp() : posted.getPostTime();
                previews.add(new MessageStore.Preview(key, posted.getPackageName(), chat,
                        sender.isEmpty() ? title : sender, body, timestamp, capturedAt,
                        dataUri == null ? null : dataUri.toString(), mime, "notification"));
                if (dataUri == null && mime != null) reportOmittedUri();
            }
            return previews;
        }

        if (isBackgroundStatus(notification)) {
            diagnostic("background status skipped");
            return previews;
        }
        String body = text(extras.getCharSequence(Notification.EXTRA_BIG_TEXT));
        if (body.isEmpty()) {
            body = text(extras.getCharSequence(Notification.EXTRA_TEXT));
        }
        if (!body.isEmpty() && !title.isEmpty()) {
            previews.add(new MessageStore.Preview(key, posted.getPackageName(), chat,
                    title, body, posted.getPostTime(), capturedAt));
        }
        if (extras.containsKey(Notification.EXTRA_PICTURE)
                || extras.containsKey(Notification.EXTRA_PICTURE_ICON)) reportOmittedUri();
        return previews;
    }

    private static boolean isBackgroundStatus(Notification notification) {
        if (notification == null || Notification.CATEGORY_MESSAGE.equals(notification.category)) return false;
        return Notification.CATEGORY_SERVICE.equals(notification.category)
                || Notification.CATEGORY_PROGRESS.equals(notification.category)
                || (notification.flags & (Notification.FLAG_FOREGROUND_SERVICE | Notification.FLAG_ONGOING_EVENT)) != 0;
    }

    private static void reportOmittedUri() {
        long now = MediaDiagnostics.now();
        MediaDiagnostics.report(NOTIFICATION, URI_OMITTED, now, now);
    }

    private static String text(CharSequence value) {
        return value == null ? "" : value.toString().trim();
    }

    static MessageStore.Preview copyAttachment(ContentResolver resolver, File directory,
                                               MessageStore.Preview preview, long queuedAt,
                                               BooleanSupplier current) {
        if (preview.mediaPath == null) return preview;
        long startedAt = MediaDiagnostics.now();
        Uri uri = Uri.parse(preview.mediaPath);
        String declared = normalizeMime(preview.mediaMime);
        MessageStore.Preview unavailable = preview.withMedia(null, declared == null ? UNKNOWN_MIME : declared);
        if (!"content".equals(uri.getScheme())) {
            MediaDiagnostics.report(NOTIFICATION, UNSUPPORTED_URI, queuedAt, startedAt);
            return unavailable;
        }
        File target = null;
        MediaDiagnostics.Outcome outcome = PROVIDER_ERROR;
        try {
            int bytes;
            try (InputStream input = resolver.openInputStream(uri)) {
                if (input == null) {
                    outcome = NO_STREAM;
                    return unavailable;
                }
                if (!directory.isDirectory() && !directory.mkdirs()) {
                    throw new IOException("Cannot create media storage");
                }
                target = MediaFiles.stage(directory, "notification-", ".bin", current);
                if (target == null) {
                    outcome = CANCELLED;
                    return unavailable;
                }
                try (OutputStream output = Files.newOutputStream(target.toPath(), StandardOpenOption.WRITE)) {
                    bytes = ChatImport.copy(input, output, ChatImport.FILE_LIMIT, current);
                }
                if (!current.getAsBoolean()) {
                    outcome = CANCELLED;
                    return unavailable;
                }
                if (bytes == 0) {
                    outcome = EMPTY;
                    return unavailable;
                }
            }
            if (!current.getAsBoolean()) {
                outcome = CANCELLED;
                return unavailable;
            }
            String mime = resolveMime(resolver, uri, target, declared);
            MessageStore.Preview result = preview.withMedia(target.getAbsolutePath(), mime);
            outcome = COPIED;
            return result;
        } catch (SecurityException failure) {
            outcome = ACCESS_DENIED;
        } catch (FileNotFoundException failure) {
            outcome = UNAVAILABLE;
        } catch (ChatImport.SizeLimitExceeded failure) {
            outcome = SIZE_LIMIT;
        } catch (IOException failure) {
            outcome = IO_ERROR;
        } catch (RuntimeException failure) {
            outcome = PROVIDER_ERROR;
        } finally {
            if (outcome != COPIED && target != null) target.delete();
            MediaDiagnostics.report(NOTIFICATION, outcome, queuedAt, startedAt);
        }
        return unavailable;
    }

    private static String resolveMime(ContentResolver resolver, Uri uri, File target, String mime) {
        if (mime != null && !UNKNOWN_MIME.equals(mime)) return mime;
        try {
            mime = normalizeMime(resolver.getType(uri));
            if (mime != null && !UNKNOWN_MIME.equals(mime)) return mime;
        } catch (RuntimeException failure) {
            diagnostic("provider MIME lookup failed");
        }
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(target.getAbsolutePath(), options);
            if (options.outWidth > 0 && options.outHeight > 0 && options.outMimeType != null
                    && options.outMimeType.startsWith("image/")) {
                diagnostic("image MIME detected from file header");
                return options.outMimeType;
            }
        } catch (RuntimeException failure) {
            diagnostic("image header could not be read");
        }
        return UNKNOWN_MIME;
    }

    private static String normalizeMime(String mime) {
        if (mime == null) return null;
        int semicolon = mime.indexOf(';');
        String type = (semicolon < 0 ? mime : mime.substring(0, semicolon)).trim().toLowerCase(Locale.ROOT);
        return type.indexOf('/') > 0 ? type : null;
    }

    private static boolean diagnosticsEnabled() {
        return Log.isLoggable(MEDIA_LOG, Log.DEBUG);
    }

    static void diagnostic(String message) {
        if (diagnosticsEnabled()) Log.d(MEDIA_LOG, message);
    }

    static String mediaLabel(String mime) {
        if (mime == null) return "Media";
        if (mime.startsWith("image/")) return "Photo";
        if (mime.startsWith("video/")) return "Video";
        if (mime.startsWith("audio/")) return "Audio";
        return "Attachment";
    }

}
