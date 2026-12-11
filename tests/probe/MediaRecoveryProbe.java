package dev.waview.app;

import android.content.Context;
import android.graphics.ImageDecoder;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class MediaRecoveryProbe {
    private static final String IMPORT_TEXT = "synthetic.jpg";
    private static final String ARCHIVE_KEY = "archive:" + repeat('a');
    private static final String ARCHIVE_ORPHAN = repeat('b') + ".bin";

    private MediaRecoveryProbe() {}

    static void prepare(Context context) throws Exception {
        CaptureService.STORAGE.submit(() -> {
            MessageStore store = MessageStore.get(context);
            verifyZipRecovery(context, store);
            verifyArchiveRepair(context, store);
            write(new File(context.getFilesDir(), "media/notification-900001.bin"), ProbeProvider.SAMPLE);
            write(new File(context.getFilesDir(), "archive/" + ARCHIVE_ORPHAN), ProbeProvider.SAMPLE);
            write(new File(context.getCacheDir(), "chat-900001.zip"), ProbeProvider.SAMPLE);
            write(new File(context.getFilesDir(), "media/unmanaged.note"), ProbeProvider.SAMPLE);
            return null;
        }).get(10, TimeUnit.SECONDS);
    }

    private static void verifyZipRecovery(Context context, MessageStore store) throws Exception {
        File zip = new File(context.getCacheDir(), "import.zip");
        try (ZipOutputStream output = new ZipOutputStream(new FileOutputStream(zip))) {
            entry(output, "_chat.txt", ("2026-12-10, 10:01 - Test: <attached: " + IMPORT_TEXT + ">\n"
                    + "2026-12-10, 10:02 - Test: <attached: " + IMPORT_TEXT + ">\n")
                    .getBytes(StandardCharsets.UTF_8));
            entry(output, IMPORT_TEXT, ProbeProvider.SAMPLE);
        }
        Uri uri = Uri.parse("content://dev.waview.probe.media/import.zip");
        require(ChatImport.read(context, uri).messages == 2, "Synthetic ZIP could not import");
        List<MessageStore.Preview> previews = store.find(IMPORT_TEXT, 0);
        require(previews.get(0).mediaPath.equals(previews.get(1).mediaPath), "ZIP did not share its file");
        File media = new File(previews.get(0).mediaPath);
        require(MediaFiles.MEDIA.matcher(media.getName()).matches(), "Generated media name is not recoverable");
        require(media.delete(), "Could not simulate a missing ZIP file");
        require(store.find(IMPORT_TEXT, 0).get(0).mediaState == MediaFiles.State.MISSING, "Missing state");
        write(media, new byte[0]);
        require(store.find(IMPORT_TEXT, 0).get(0).mediaState == MediaFiles.State.INCOMPLETE, "Incomplete state");

        // Abort the database write after the new attachment has been copied.
        store.getWritableDatabase().execSQL("CREATE TRIGGER fail_import_repair BEFORE UPDATE ON previews"
                + " WHEN OLD.source='import' BEGIN SELECT RAISE(ABORT,'synthetic repair failure'); END");
        int before = media.getParentFile().list().length;
        try {
            ChatImport.read(context, uri);
            throw new AssertionError("Fault-injected repair succeeded");
        } catch (android.database.sqlite.SQLiteException expected) {
            require(media.getParentFile().list().length == before, "Failed repair left a new file");
            require(store.find(IMPORT_TEXT, 0).get(0).mediaState == MediaFiles.State.INCOMPLETE,
                    "Failed repair changed the original row");
        } finally {
            store.getWritableDatabase().execSQL("DROP TRIGGER fail_import_repair");
        }
        require(ChatImport.read(context, uri).restoredMedia == 2, "ZIP retry did not restore both references");
        require(ChatImport.read(context, uri).messages == 0, "Repeated ZIP added records");
        previews = store.find(IMPORT_TEXT, 0);
        require(previews.size() == 2 && previews.get(0).mediaPath.equals(previews.get(1).mediaPath),
                "Repair changed row identity or shared file");
        require(Arrays.equals(Files.readAllBytes(new File(previews.get(0).mediaPath).toPath()),
                ProbeProvider.SAMPLE), "Repaired ZIP bytes differ");
        require(MediaViewerActivity.photoFailure(ImageDecoder.DecodeException.SOURCE_MALFORMED_DATA)
                .contains("damaged"), "Damaged photo message missing");
        zip.delete();
    }

    private static void verifyArchiveRepair(Context context, MessageStore store) throws Exception {
        File archive = new File(context.getFilesDir(), "archive/" + repeat('a') + ".bin");
        MessageStore.Preview row = new MessageStore.Preview(ARCHIVE_KEY, "archive", "Archive", "",
                "Synthetic archive recovery", 3, 3, archive.getAbsolutePath(), "image/png", "archive");
        store.saveArchive(row);
        require(!store.archivedKeys().contains(ARCHIVE_KEY), "Missing archive excluded from retry");
        write(archive, ProbeProvider.SAMPLE);
        store.saveArchive(new MessageStore.Preview(ARCHIVE_KEY, "archive", "Archive", "",
                "Synthetic archive recovery", 4, 4, archive.getAbsolutePath(), "image/png", "archive"));
        require(store.archivedKeys().contains(ARCHIVE_KEY), "Archive repair did not save");
        List<MessageStore.Preview> saved = store.find("Synthetic archive recovery", 0);
        require(saved.size() == 1 && saved.get(0).messageTime == 3, "Archive retry changed row identity");
    }

    static void verifyRestart(Context context) throws Exception {
        CaptureService.STORAGE.submit(() -> {
            MessageStore store = MessageStore.get(context);
            store.recoverMedia(false);
            File media = new File(context.getFilesDir(), "media");
            File archive = new File(context.getFilesDir(), "archive");
            require(!new File(media, "notification-900001.bin").exists(), "Unreferenced notification survived");
            require(!new File(archive, ARCHIVE_ORPHAN).exists(), "Unreferenced archive survived");
            require(!new File(context.getCacheDir(), "chat-900001.zip").exists(), "Interrupted ZIP survived");
            require(new File(media, "unmanaged.note").isFile(), "Recovery deleted an unmanaged file");
            List<MessageStore.Preview> imported = store.find(IMPORT_TEXT, 0);
            require(imported.size() == 2, "Recovery changed the imported rows");
            for (MessageStore.Preview row : imported) {
                require(row.mediaState == MediaFiles.State.SAVED, "Recovery deleted referenced ZIP media");
                require(Arrays.equals(Files.readAllBytes(new File(row.mediaPath).toPath()), ProbeProvider.SAMPLE),
                        "ZIP attachment bytes changed during the package update");
            }
            require(store.archivedKeys().contains(ARCHIVE_KEY), "Recovery deleted referenced archive media");

            File notificationStaging = new File(context.getCacheDir(), "notification-media");
            File archiveStaging = new File(context.getCacheDir(), "media-archive");
            File oldNotification = new File(notificationStaging, "notification-910011.bin");
            File oldArchive = new File(archiveStaging, "archive-910011.part");
            File unrelated = new File(archiveStaging, "unmanaged.note");
            write(oldNotification, ProbeProvider.SAMPLE);
            write(oldArchive, ProbeProvider.SAMPLE);
            write(unrelated, ProbeProvider.SAMPLE);

            java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
            MainActivity.writePreviewExport(store, output, new String[]{"import", "import",
                    imported.get(0).notificationKey.substring(0, 71), ""});
            String[] exported = output.toString("UTF-8").trim().split("\\R");
            require(exported.length == 2, "Conversation export included rows outside the selected chat");
            for (String line : exported) {
                require(new org.json.JSONObject(line).getString("text").contains(IMPORT_TEXT),
                        "Conversation export contained unrelated text");
            }
            output.reset();
            MainActivity.writePreviewExport(store, output, null);
            require(output.toString("UTF-8").contains("Synthetic archive recovery"),
                    "Global export skipped archive entries");

            android.content.ClipData clip = AttachmentCards.sensitivePreviewClip("Synthetic preview");
            require(clip.getDescription().getExtras().getBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE)
                            && "Synthetic preview".contentEquals(clip.getItemAt(0).getText()),
                    "Copied preview lost its content or its sensitive flag");

            File blocker = new File(media, "blocked/child");
            write(blocker, ProbeProvider.SAMPLE);
            try {
                store.clear();
                throw new AssertionError("Blocked clear reported success");
            } catch (IllegalStateException expected) {
                require(store.find("", 0).isEmpty(), "Clear did not commit row deletion");
            }
            require(blocker.delete(), "Could not remove the synthetic delete blocker");
            store.clear();
            require(media.list().length == 0 && archive.list().length == 0, "Clear retry left media behind");
            require(!oldNotification.exists() && !oldArchive.exists(), "Clear left interrupted media copies");
            require(unrelated.isFile(), "Clear deleted an unmanaged cache file");
            require(MediaFiles.stage(archiveStaging, "archive-", ".part", () -> false) == null,
                    "Invalidated copy recreated staging");
            Files.deleteIfExists(unrelated.toPath());
            return null;
        }).get(10, TimeUnit.SECONDS);
    }

    private static String repeat(char value) {
        char[] characters = new char[64];
        Arrays.fill(characters, value);
        return new String(characters);
    }

    private static void write(File file, byte[] bytes) throws Exception {
        Files.createDirectories(file.getParentFile().toPath());
        Files.write(file.toPath(), bytes);
    }

    private static void entry(ZipOutputStream output, String name, byte[] bytes) throws Exception {
        output.putNextEntry(new ZipEntry(name));
        output.write(bytes);
        output.closeEntry();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
