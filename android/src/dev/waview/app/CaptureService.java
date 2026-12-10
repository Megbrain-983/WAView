package dev.waview.app;

import android.app.Notification;
import android.app.Person;
import android.content.Intent;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class CaptureService extends NotificationListenerService {
    static final String CHANGED = "dev.waview.app.PREVIEWS_CHANGED";
    private static final String MEDIA_LOG = "WAViewMedia";
    private static final String UNKNOWN_MIME = "application/octet-stream";
    static final ExecutorService STORAGE = Executors.newSingleThreadExecutor();
    static volatile boolean connected;

    @Override
    public void onListenerConnected() {
        connected = true;
        diagnostic("listener connected");
        signalChange();
        // Recover any previews still visible after the listener reconnects.
        StatusBarNotification[] active = getActiveNotifications();
        if (active != null) {
            for (StatusBarNotification notification : active) {
                onNotificationPosted(notification);
            }
        }
    }

    @Override
    public void onListenerDisconnected() {
        connected = false;
        diagnostic("listener disconnected");
        signalChange();
    }

    @Override
    public void onDestroy() {
        connected = false;
        signalChange();
        super.onDestroy();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification posted) {
        if (posted == null) {
            return;
        }
        String packageName = posted.getPackageName();
        if (!"com.whatsapp".equals(packageName) && !"com.whatsapp.w4b".equals(packageName)) {
            return;
        }
        if (MediaArchive.configured(this)) MediaArchive.request(this, 2000, null);

        try {
            List<MessageStore.Preview> previews = extract(posted);
            if (diagnosticsEnabled()) {
                int attachments = 0;
                for (MessageStore.Preview preview : previews) {
                    if (preview.mediaPath != null) attachments++;
                }
                diagnostic("extracted rows=" + previews.size() + " uriCandidates=" + attachments);
            }
            if (!previews.isEmpty()) {
                STORAGE.execute(() -> {
                    List<MessageStore.Preview> stored = new ArrayList<>();
                    boolean changed;
                    try {
                        MessageStore store = MessageStore.get(this);
                        for (MessageStore.Preview preview : previews) {
                            if (preview.mediaPath == null || !store.hasSavedMedia(preview)) {
                                stored.add(copyAttachment(preview));
                            }
                        }
                        changed = !stored.isEmpty() && store.save(stored);
                    } catch (RuntimeException failure) {
                        for (MessageStore.Preview row : stored) {
                            if (row.mediaPath != null) new File(row.mediaPath).delete();
                        }
                        Log.e("WAView", "Could not store a notification preview");
                        return;
                    }
                    diagnostic("storage changed=" + changed);
                    if (changed) signalChange();
                });
            }
        } catch (RuntimeException failure) {
            Log.w("WAView", "Could not parse a notification");
        }
    }

    private List<MessageStore.Preview> extract(StatusBarNotification posted) {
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
            }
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
        return previews;
    }

    private static String text(CharSequence value) {
        return value == null ? "" : value.toString().trim();
    }

    private MessageStore.Preview copyAttachment(MessageStore.Preview preview) {
        if (preview.mediaPath == null) return preview;
        Uri uri = Uri.parse(preview.mediaPath);
        String declared = normalizeMime(preview.mediaMime);
        MessageStore.Preview unavailable = preview.withMedia(null, declared == null ? UNKNOWN_MIME : declared);
        if (!"content".equals(uri.getScheme())) {
            diagnostic("copy skipped unsupported URI scheme");
            return unavailable;
        }
        File target = null;
        boolean saved = false;
        try {
            int bytes;
            try (InputStream input = getContentResolver().openInputStream(uri)) {
                if (input == null) {
                    diagnostic("copy failed no stream");
                    return unavailable;
                }
                File dir = new File(getFilesDir(), "media");
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create media storage");
                target = File.createTempFile("media-", ".bin", dir);
                try (FileOutputStream output = new FileOutputStream(target)) {
                    bytes = ChatImport.copy(input, output, ChatImport.FILE_LIMIT);
                }
                if (bytes == 0) {
                    diagnostic("copy failed empty stream");
                    return unavailable;
                }
            }
            String mime = resolveMime(uri, target, declared);
            diagnostic("copy completed bytes=" + bytes + " type=" + mediaLabel(mime));
            MessageStore.Preview result = preview.withMedia(target.getAbsolutePath(), mime);
            saved = true;
            return result;
        } catch (SecurityException failure) {
            diagnostic("copy failed permission denied");
        } catch (FileNotFoundException failure) {
            diagnostic("copy failed file or stream unavailable");
        } catch (ChatImport.SizeLimitExceeded failure) {
            diagnostic("copy failed size limit");
        } catch (IOException failure) {
            diagnostic("copy failed I/O");
        } catch (RuntimeException failure) {
            diagnostic("copy failed provider or storage error");
        } finally {
            if (!saved && target != null) target.delete();
        }
        return unavailable;
    }

    private String resolveMime(Uri uri, File target, String mime) {
        if (mime != null && !UNKNOWN_MIME.equals(mime)) return mime;
        try {
            mime = normalizeMime(getContentResolver().getType(uri));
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

    private void signalChange() {
        sendBroadcast(new Intent(CHANGED).setPackage(getPackageName()));
    }
}
