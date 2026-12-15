package dev.waview.app;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteDatabaseCorruptException;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static dev.waview.app.MessageStore.AttachmentType.VIDEO;
import static dev.waview.app.MessageStore.Availability.SAVED;

final class DatabaseProbe {
    private DatabaseProbe() {}

    static void run(Context context) throws Exception {
        CaptureService.STORAGE.submit(() -> {
            File media = new File(context.getFilesDir(), "media/migration-fixture.bin");
            Files.createDirectories(media.getParentFile().toPath());
            Files.write(media.toPath(), ProbeProvider.SAMPLE);
            try {
                for (int version = 1; version <= 4; version++) checkUpgrade(context, media, version);
                checkCorruptDatabasePreserved(context);
            } finally {
                Files.deleteIfExists(media.toPath());
            }
            return null;
        }).get(15, TimeUnit.SECONDS);
    }

    private static void checkCorruptDatabasePreserved(Context context) throws IOException {
        String name = "synthetic-corrupt.db";
        context.deleteDatabase(name);
        File file = context.getDatabasePath(name);
        byte[] original = new byte[4096];
        Arrays.fill(original, (byte) 42);
        Files.write(file.toPath(), original);
        try (MessageStore store = new MessageStore(context, name)) {
            store.getWritableDatabase();
            throw new AssertionError("Corrupt database was silently replaced");
        } catch (SQLiteDatabaseCorruptException expected) {
            require(Arrays.equals(original, Files.readAllBytes(file.toPath())), "Corrupt database bytes changed");
        } finally {
            context.deleteDatabase(name);
        }
    }

    private static void checkUpgrade(Context context, File media, int version) {
        String name = "synthetic-migration-" + version + ".db";
        context.deleteDatabase(name);
        try {
            try (SQLiteDatabase old = context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null)) {
                old.execSQL("CREATE TABLE previews (id INTEGER PRIMARY KEY, notification_key TEXT NOT NULL,"
                        + " package_name TEXT NOT NULL, chat TEXT NOT NULL, sender TEXT NOT NULL,"
                        + " body TEXT NOT NULL, message_time INTEGER NOT NULL, captured_at INTEGER NOT NULL,"
                        + (version >= 2 ? " media_path TEXT, media_mime TEXT,"
                                + " source TEXT NOT NULL DEFAULT 'notification'," : "")
                        + " UNIQUE(notification_key,sender,message_time,body))");
                old.execSQL("CREATE INDEX previews_time ON previews(message_time DESC,id DESC)");
                old.execSQL("INSERT INTO previews(id,notification_key,package_name,chat,sender,body,"
                        + " message_time,captured_at) VALUES (41,'com.whatsapp:fixture','com.whatsapp',"
                        + " 'Synthetic migration','Fixture','Preserve me',100,200)");
                if (version >= 2) {
                    old.execSQL("UPDATE previews SET media_path=?, media_mime='video/mp4' WHERE id=41",
                            new String[]{media.getAbsolutePath()});
                }
                if (version >= 3) {
                    old.execSQL("CREATE TABLE archive_baseline (media_key TEXT PRIMARY KEY NOT NULL)");
                    old.execSQL("INSERT INTO archive_baseline VALUES ('archive:fixture')");
                }
                if (version >= 4) {
                    old.execSQL(MessageStore.CHAT_INDEX);
                    old.execSQL(MessageStore.MEDIA_INDEX);
                }
                old.setVersion(version);
            }
            try (MessageStore upgraded = new MessageStore(context, name)) {
                SQLiteDatabase db = upgraded.getWritableDatabase();
                require(db.getVersion() == 5, "Upgrade version");
                List<MessageStore.Preview> rows = upgraded.find("", 0);
                require(rows.size() == 1, "Upgrade changed the row count");
                MessageStore.Preview row = rows.get(0);
                require(row.pageKey.id == 41 && row.messageTime == 100 && row.capturedAt == 200
                        && row.body.equals("Preserve me"), "Upgrade changed original preview fields");
                require(version >= 2 ? media.getAbsolutePath().equals(row.mediaPath) : row.mediaPath == null,
                        "Upgrade changed the attachment reference");
                require(upgraded.archiveBaselineKeys().contains("archive:fixture") == (version >= 3),
                        "Upgrade changed the archive baseline");
                try (Cursor indexes = db.rawQuery("SELECT count(*) FROM sqlite_master WHERE type='index'"
                        + " AND name IN ('previews_conversation','previews_media')", null)) {
                    require(indexes.moveToFirst() && indexes.getInt(0) == 2, "Page indexes missing");
                }
                if (version == 3) checkPaging(upgraded, media);
            }
        } finally {
            context.deleteDatabase(name);
        }
    }

    private static void checkPaging(MessageStore store, File media) {
        SQLiteDatabase db = store.getWritableDatabase();
        db.beginTransaction();
        try {
            for (int body = 0; body < 520; body++) {
                db.execSQL("INSERT INTO previews(notification_key,package_name,chat,sender,body,"
                        + " message_time,captured_at,media_path,media_mime)"
                        + " VALUES ('com.whatsapp:fixture','com.whatsapp','Synthetic migration',"
                        + " 'Fixture',?,200,200,?,'video/mp4')",
                        new String[]{Integer.toString(body), body == 0 ? media.getAbsolutePath() : "/missing"});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        List<MessageStore.Preview> first = store.conversationHistory("notification", "com.whatsapp",
                "com.whatsapp:fixture", "", "", null, 2);
        List<MessageStore.Preview> next = store.conversationHistory("notification", "com.whatsapp",
                "com.whatsapp:fixture", "", "", first.get(1).pageKey, 2);
        require(first.get(1).body.equals("518") && next.get(0).body.equals("517"),
                "Android cursor skipped a timestamp tie");
        List<MessageStore.Preview> saved = store.attachments(VIDEO, SAVED, null, 1);
        require(saved.size() == 1 && saved.get(0).body.equals("0"), "Saved attachment scan skipped older file");
        saved = store.attachments(VIDEO, SAVED, saved.get(0).pageKey, 1);
        require(saved.size() == 1 && saved.get(0).body.equals("Preserve me"), "Filtered gallery cursor");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
