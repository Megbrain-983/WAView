package dev.waview.app;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

public final class MediaChecks {
    public static void main(String[] args) throws Exception {
        String transcript = "2026-12-10, 09:15 - A: first\n"
                + "2026-12-9, 09:16 - B: second\ncaption\n"
                + "[2026/1/3, 12:30 PM] C: third";
        for (boolean monthFirst : new boolean[]{false, true}) {
            java.util.List<ChatImport.Parsed> rows = ChatImport.parse(transcript, monthFirst);
            check(rows.size() == 3, "Single-digit days merged separate messages");
            check("B".equals(rows.get(1).sender) && "second\ncaption".contentEquals(rows.get(1).body),
                    "Lost sender or multiline caption");
            check(rows.get(2).time == java.time.LocalDateTime.of(2026, 1, 3, 12, 30)
                    .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),
                    "Year-first date depended on device date order");
        }
        check(ChatImport.parse("1/2/26, 10:00 - A: one\n1/2/3, 10:00 - continuation", false)
                .size() == 1, "One-digit year misread as a new message");
        String providerDetail = "content://fixture/private-name";
        check(!ChatImport.userError(new IOException(providerDetail)).contains(providerDetail),
                "Provider error leaked its message");
        check(!ChatImport.userError(new SecurityException(providerDetail)).contains(providerDetail),
                "Provider denial leaked its message");
        check(ChatImport.userError(new ChatImport.SizeLimitExceeded()).contains("size limit"),
                "App-owned validation reason was lost");
        byte[] payload = new byte[9000];
        Arrays.fill(payload, (byte) 0x42);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        check(ChatImport.copy(new ByteArrayInputStream(payload), output, payload.length)
                == payload.length, "A file at the size limit must be copied in full");
        check(Arrays.equals(payload, output.toByteArray()), "Copied bytes differ");

        output.reset();
        try {
            ChatImport.copy(new ByteArrayInputStream(payload), output, 8500);
            throw new AssertionError("Oversized media was accepted");
        } catch (ChatImport.SizeLimitExceeded expected) {
            check(output.size() <= 8500, "Oversized copy wrote past the limit");
        }

        Path file = Files.createTempFile("waview-media-test-", ".bin");
        try {
            check(!MessageStore.mediaExists(null), "Null database path is not saved media");
            check(!MessageStore.mediaExists(file.toString()), "Empty files must allow a later retry");
            Files.write(file, payload);
            check(MessageStore.mediaExists(file.toString()), "An existing attachment must be retained");
        } finally {
            Files.deleteIfExists(file);
        }
        check(!MessageStore.mediaExists(file.toString()), "Stale database paths must allow a later retry");

        output.reset();
        check(MediaArchive.copyComplete(new ByteArrayInputStream(payload), output,
                payload.length, payload.length) == payload.length, "Complete archive copy was rejected");
        check(Arrays.equals(payload, output.toByteArray()), "Archive changed the media bytes");
        MediaArchive.verifyStable(4, 10, 4, 10);
        try {
            MediaArchive.verifyStable(4, 10, 4, 11);
            throw new AssertionError("Modified file was accepted");
        } catch (MediaArchive.CopyRejected expected) {
            check(expected.outcome == MediaDiagnostics.Outcome.CHANGED, "Wrong changing-file outcome");
        }
        check(MediaDiagnostics.format(MediaDiagnostics.Source.ARCHIVE, MediaDiagnostics.Outcome.CHANGED,
                30, 10).equals("source=ARCHIVE outcome=CHANGED wait_ms=30 elapsed_ms=10"),
                "Diagnostic records must contain only outcome and timing");
        try {
            MediaArchive.copyComplete(new ByteArrayInputStream(payload), new ByteArrayOutputStream(),
                    payload.length + 1L, payload.length + 1);
            throw new AssertionError("Incomplete archive copy was accepted");
        } catch (MediaArchive.CopyRejected expected) {
            check(expected.outcome == MediaDiagnostics.Outcome.CHANGED, "Wrong incomplete-file outcome");
        }
        try {
            MediaArchive.copyComplete(new ByteArrayInputStream(new byte[0]), new ByteArrayOutputStream(),
                    -1, payload.length);
            throw new AssertionError("Empty archive copy was accepted");
        } catch (MediaArchive.CopyRejected expected) {
            check(expected.outcome == MediaDiagnostics.Outcome.EMPTY, "Wrong empty-file outcome");
        }
        AtomicInteger polls = new AtomicInteger();
        output.reset();
        try {
            MediaArchive.copyComplete(new ByteArrayInputStream(payload), output, payload.length,
                    payload.length, () -> polls.getAndIncrement() == 0);
            throw new AssertionError("Cancelled archive copy was accepted");
        } catch (MediaArchive.CopyRejected expected) {
            check(expected.outcome == MediaDiagnostics.Outcome.CANCELLED, "Wrong cancelled-file outcome");
            check(output.size() > 0 && output.size() < payload.length, "Cancellation did not stop copying");
        }
        String key = MediaArchive.key("folder", "photo");
        check(key.equals(MediaArchive.key("folder", "photo")), "Repeat scans need stable keys");
        check(!key.equals(MediaArchive.key("other folder", "photo")), "Keys need to distinguish folders");
        check(!key.equals(MediaArchive.key("folder", "other photo")), "Keys need to distinguish documents");
        check(MediaArchive.mediaFolder("WhatsApp Business Images", false), "Business photo folder excluded");
        for (String category : new String[]{"Documents", "Voice Notes", "Audio", "Animated Gifs", "Stickers"}) {
            check(!MediaArchive.mediaFolder("WhatsApp " + category, false), "Expanded folder included before consent");
            check(MediaArchive.mediaFolder("WhatsApp " + category, true), "Folder excluded: " + category);
            check(MediaArchive.mediaFolder("WhatsApp Business " + category, true),
                    "Business folder excluded: " + category);
        }
        check(!MediaArchive.mediaFolder("WhatsApp Profile Photos", true), "Unrelated folder included");
        check(MediaArchive.isSupportedMedia("image/jpeg", false)
                && MediaArchive.isSupportedMedia("video/mp4", false), "Photos or videos excluded");
        check(!MediaArchive.isSupportedMedia("audio/ogg", false) && !MediaArchive.isSupportedMedia(null, false),
                "Unsupported legacy file types included");
        check(MediaArchive.isSupportedMedia("application/pdf", true)
                && MediaArchive.isSupportedMedia("audio/ogg", true)
                && MediaArchive.isSupportedMedia("video/mp4", true)
                && MediaArchive.isSupportedMedia("image/webp", true)
                && MediaArchive.isSupportedMedia(null, true), "Expanded attachment types excluded");
        check(MediaViewerActivity.kind("image/jpeg") == MediaViewerActivity.PHOTO, "Photo routing");
        check(MediaViewerActivity.kind("video/mp4") == MediaViewerActivity.VIDEO, "Video routing");
        check(MediaViewerActivity.kind("application/pdf") == MediaViewerActivity.OTHER, "Unsupported routing");
        check(Arrays.equals(MediaViewerActivity.imageSize(6000, 4000), new int[]{2048, 1365}),
                "Large photos must be reduced without changing their aspect ratio");
        check(Arrays.equals(MediaViewerActivity.imageSize(720, 1280), new int[]{720, 1280}),
                "Small photos should retain their resolution");

        Path store = Files.createTempDirectory("waview-viewer-test-");
        Path archive = Files.createDirectory(store.resolve("archive"));
        Path saved = Files.write(archive.resolve("photo.bin"), payload);
        Path unrelated = Files.write(store.resolve("unrelated.bin"), payload);
        try {
            check(MediaViewerActivity.localAttachment(store.toFile(), saved.toString()) != null,
                    "A saved attachment must open");
            check(MediaViewerActivity.localAttachment(store.toFile(), unrelated.toString()) == null,
                    "An unrelated file must not open");
            check(MediaViewerActivity.localAttachment(store.toFile(), archive.resolve("missing").toString()) == null,
                    "A missing attachment must not open");
        } finally {
            Files.deleteIfExists(unrelated);
            Files.deleteIfExists(saved);
            Files.deleteIfExists(archive);
            Files.deleteIfExists(store);
        }
        System.out.println("Media copy and stored file checks passed");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
