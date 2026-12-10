package dev.waview.app;

import android.content.Context;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

final class BackupProbe {
    private BackupProbe() {}

    static void run(Context context) throws Exception {
        CaptureService.STORAGE.submit(() -> {
            checkRoundTrip(context);
            return null;
        }).get(30, TimeUnit.SECONDS);
    }

    private static void checkRoundTrip(Context context) throws Exception {
        MessageStore store = MessageStore.get(context);
        File media = new File(context.getFilesDir(), "media");
        Files.createDirectories(media.toPath());
        Files.createDirectories(store.archiveDir.toPath());
        File shared = new File(media, "media-3120.bin");
        File archived = File.createTempFile("backup-", ".bin", store.archiveDir);
        byte[] archiveBytes = new byte[]{9, 8, 7, 6};
        Files.write(shared.toPath(), ProbeProvider.SAMPLE);
        Files.write(archived.toPath(), archiveBytes);
        char[] password = "synthetic backup phrase".toCharArray();
        try {
            store.save(Arrays.asList(row("text-only", null, null, "notification"),
                    row("shared earlier", shared, "image/png", "import"),
                    row("shared later", shared, "image/png", "notification"),
                    row("missing media", new File(media, "missing.bin"), "image/png", "notification")));
            store.saveArchive(row("archived media", archived, "video/mp4", "archive"));
            store.replaceArchiveBaseline(Collections.singleton("archive:synthetic-baseline"));
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            require(EncryptedBackup.write(context, output, password) == 5, "Backup omitted rows");
            byte[] backup = output.toByteArray();
            try {
                restore(context, backup, password);
                throw new AssertionError("Restore overwrote nonempty history");
            } catch (EncryptedBackup.RequiresEmptyStore expected) {
                require(store.find("", 0).size() == 5, "Nonempty restore changed history");
            }
            store.clear();
            try {
                restore(context, Arrays.copyOf(backup, backup.length - 1), password);
                throw new AssertionError("Truncated backup was accepted");
            } catch (IOException expected) {
                require(!store.hasHistory(), "Truncation partially restored history");
                require(noStaging(context), "Truncation left plaintext staging");
            }
            require(media.delete(), "Could not set up isolated storage failure");
            Files.write(media.toPath(), ProbeProvider.SAMPLE);
            try {
                restore(context, backup, password);
                throw new AssertionError("Restore succeeded while attachment storage was blocked");
            } catch (IOException expected) {
                require(!store.hasHistory(), "Storage failure partially restored history");
                require(noStaging(context), "Storage failure left plaintext staging");
            } finally {
                Files.deleteIfExists(media.toPath());
            }
            require(restore(context, backup, password) == 5, "Restore row count changed");
            List<MessageStore.Preview> rows = store.find("", 0);
            MessageStore.Preview first = item(rows, "shared earlier");
            MessageStore.Preview second = item(rows, "shared later");
            require(first.mediaPath.equals(second.mediaPath), "Restore duplicated a shared attachment");
            require(first.source.equals("import") && first.capturedAt == 25 && first.messageTime == 15,
                    "Restore changed preview metadata");
            require(Arrays.equals(hash(ProbeProvider.SAMPLE), hash(Files.readAllBytes(new File(first.mediaPath).toPath()))),
                    "Restored image hash differs");
            File video = new File(item(rows, "archived media").mediaPath);
            require(video.getParentFile().equals(store.archiveDir), "Restored video omitted from archive storage");
            require(Arrays.equals(hash(archiveBytes), hash(Files.readAllBytes(video.toPath()))),
                    "Restored video hash differs");
            require(item(rows, "missing media").mediaState == MediaFiles.State.UNAVAILABLE,
                    "Unavailable media became a saved file");
            require(store.archiveBaselineKeys().isEmpty(), "Backup restored device-specific archive baseline");
            require(noStaging(context), "Restore left plaintext staging");
            store.recoverMedia(true);
            require(video.isFile(), "Orphan recovery removed a restored archive file");
        } finally {
            Arrays.fill(password, '\0');
            store.clear();
        }
    }

    private static boolean noStaging(Context context) {
        File[] files = context.getCacheDir().listFiles();
        return files != null && Arrays.stream(files).noneMatch(
                file -> MediaFiles.BACKUP_TEMP.matcher(file.getName()).matches());
    }

    private static int restore(Context context, byte[] bytes, char[] password) throws Exception {
        return EncryptedBackup.restore(context, new ByteArrayInputStream(bytes), password);
    }

    private static byte[] hash(byte[] bytes) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(bytes);
    }

    private static MessageStore.Preview row(String body, File file, String mime, String source) {
        return new MessageStore.Preview("fixture:" + body, "com.whatsapp", "Synthetic backup",
                "Fixture", body, 15, 25, file == null ? null : file.getAbsolutePath(), mime, source);
    }

    private static MessageStore.Preview item(List<MessageStore.Preview> rows, String label) {
        return rows.stream().filter(row -> row.body.equals(label)).findFirst()
                .orElseThrow(() -> new AssertionError("Missing restored row " + label));
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
