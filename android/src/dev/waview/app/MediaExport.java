package dev.waview.app;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.webkit.MimeTypeMap;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;

final class MediaExport {
    private MediaExport() {}

    static Intent destination(String mime, long timestamp) {
        return destination(mime, timestamp, null);
    }

    static Intent destination(String mime, long timestamp, String filename) {
        String type = mime == null ? "application/octet-stream" : mime;
        String extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(type);
        String title = filename == null || filename.isEmpty()
                ? "waview-media-" + timestamp + "." + (extension == null ? "bin" : extension)
                : filename.replace('/', '_').replace('\\', '_');
        return new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(type)
                .putExtra(Intent.EXTRA_TITLE, title);
    }

    static void save(Activity activity, String path, Uri destination) {
        CaptureService.STORAGE.execute(() -> {
            try {
                File source = MediaViewerActivity.localAttachment(activity.getFilesDir(), path);
                if (source == null) throw new IOException("Attachment unavailable");
                try (FileInputStream input = new FileInputStream(source);
                     OutputStream output = activity.getContentResolver().openOutputStream(destination, "wt")) {
                    if (output == null || ChatImport.copy(input, output, MediaArchive.FILE_LIMIT) == 0) {
                        throw new IOException("No attachment data could be saved");
                    }
                }
            } catch (IOException | RuntimeException failure) {
                try {
                    DocumentsContract.deleteDocument(activity.getContentResolver(), destination);
                } catch (IOException | RuntimeException ignored) {}
                notify(activity, "Could not save attachment");
                return;
            }
            notify(activity, "Attachment saved");
        });
    }

    private static void notify(Activity activity, String message) {
        activity.runOnUiThread(() -> Toast.makeText(activity, message, Toast.LENGTH_SHORT).show());
    }
}
