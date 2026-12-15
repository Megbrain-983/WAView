package dev.waview.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteDatabaseCorruptException;
import android.database.sqlite.SQLiteOpenHelper;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

final class MessageStore extends SQLiteOpenHelper {
    static final String NAME = "previews.db";
    private static final int VERSION = 5;
    private static final String MESSAGE = "notification_key=? AND sender=? AND message_time=? AND body=?";
    private static final String FIELDS = "notification_key,package_name,chat,sender,body,message_time,"
            + "captured_at,media_path,media_mime,source,id";
    private static final String MATCH = "(instr(lower(chat), lower(?)) > 0"
            + " OR instr(lower(sender), lower(?)) > 0 OR instr(lower(body), lower(?)) > 0)";
    // ZIP rows share an archive digest but use per-message suffixes. Old imports share a whole key.
    private static final String CONVERSATION_KEY = "CASE"
            + " WHEN source='import' AND substr(notification_key,72,1)=':'"
            + " THEN substr(notification_key,1,71) ELSE notification_key END";
    private static final String FALLBACK_CHAT = "CASE WHEN source='notification'"
            + " AND substr(notification_key,1,length(package_name)+1) <> package_name||':'"
            + " THEN chat ELSE '' END";
    private static final String CHAT_ROWS = "source<>'archive'";
    private static final String MEDIA_ROWS = "(media_path IS NOT NULL OR media_mime IS NOT NULL)";
    private static final String NEWEST_FIRST = " ORDER BY message_time DESC,id DESC";
    private static final String GROUP_FIELDS = "source,package_name,"
            + CONVERSATION_KEY + " AS conversation_key," + FALLBACK_CHAT + " AS fallback_chat";
    private static final String GROUP_MATCH = CHAT_ROWS
            + " AND source=groups.source AND package_name=groups.package_name"
            + " AND " + CONVERSATION_KEY + "=groups.conversation_key"
            + " AND " + FALLBACK_CHAT + "=groups.fallback_chat";
    private static final int SEARCH_SAMPLE_SIZE = 256;
    private static final int SEARCH_SAMPLE_MATCHES = 4;
    private static final String SEARCH_SAMPLE = "SELECT count(*),sum(preview_count),sum(has_match) FROM ("
            + " SELECT " + GROUP_FIELDS + ",count(*) AS preview_count,max(" + MATCH + ") AS has_match"
            + " FROM (SELECT source,package_name,notification_key,chat,sender,body"
            + " FROM previews ORDER BY id DESC LIMIT " + SEARCH_SAMPLE_SIZE + ")"
            + " WHERE " + CHAT_ROWS + " GROUP BY source,package_name,conversation_key,fallback_chat)";
    static final String CHAT_INDEX = "CREATE INDEX previews_conversation ON previews(source,package_name,"
            + CONVERSATION_KEY + "," + FALLBACK_CHAT + ",message_time DESC,id DESC) WHERE " + CHAT_ROWS;
    static final String MEDIA_INDEX = "CREATE INDEX previews_media ON previews(message_time DESC,id DESC) WHERE "
            + MEDIA_ROWS;
    private static MessageStore instance;
    private final File mediaDir;
    private final File databaseFile;
    final File archiveDir;
    private final File cacheDir;
    private boolean recovered;

    static synchronized MessageStore get(Context context) {
        if (instance == null) {
            instance = new MessageStore(context.getApplicationContext(), NAME);
        }
        return instance;
    }

    MessageStore(Context context, String name) {
        // Keep the database and sidecars for recovery. Recreating an empty database would
        // also make its saved attachments look unreferenced to media recovery.
        super(context, name, null, VERSION, db -> {
            throw new SQLiteDatabaseCorruptException("WAView history database is damaged");
        });
        mediaDir = new File(context.getFilesDir(), "media");
        databaseFile = context.getDatabasePath(name);
        archiveDir = new File(context.getFilesDir(), "archive");
        cacheDir = context.getCacheDir();
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE previews ("
                + "id INTEGER PRIMARY KEY, notification_key TEXT NOT NULL,"
                + "package_name TEXT NOT NULL, chat TEXT NOT NULL,"
                + "sender TEXT NOT NULL, body TEXT NOT NULL,"
                + "message_time INTEGER NOT NULL, captured_at INTEGER NOT NULL,"
                + "media_path TEXT, media_mime TEXT, source TEXT NOT NULL DEFAULT 'notification',"
                + "UNIQUE(notification_key, sender, message_time, body))");
        db.execSQL("CREATE INDEX previews_time ON previews(message_time DESC, id DESC)");
        createArchiveBaseline(db);
        createPageIndexes(db);
        createDeletionMarkers(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE previews ADD COLUMN media_path TEXT");
            db.execSQL("ALTER TABLE previews ADD COLUMN media_mime TEXT");
            db.execSQL("ALTER TABLE previews ADD COLUMN source TEXT NOT NULL DEFAULT 'notification'");
        }
        if (oldVersion < 3) createArchiveBaseline(db);
        if (oldVersion < 4) createPageIndexes(db);
        if (oldVersion < 5) createDeletionMarkers(db);
    }

    private static void createArchiveBaseline(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE archive_baseline (media_key TEXT PRIMARY KEY NOT NULL)");
    }

    private static void createDeletionMarkers(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE deleted_notifications (fingerprint TEXT PRIMARY KEY NOT NULL)");
    }

    private static void createPageIndexes(SQLiteDatabase db) {
        db.execSQL(CHAT_INDEX);
        db.execSQL(MEDIA_INDEX);
    }

    static final class PageKey {
        final long time, id;

        PageKey(long time, long id) {
            this.time = time;
            this.id = id;
        }
    }

    private static String olderThan(boolean paging) {
        return paging ? " AND (message_time,id)<(?,?)" : "";
    }

    private static String[] pageArguments(PageKey before, int limit, String... parts) {
        List<String> args = new ArrayList<>();
        Collections.addAll(args, parts);
        if (before != null) {
            args.add(Long.toString(before.time));
            args.add(Long.toString(before.id));
        }
        args.add(Integer.toString(limit));
        return args.toArray(new String[0]);
    }

    void replaceArchiveBaseline(Set<String> keys) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("archive_baseline", null, null);
            for (String key : keys) {
                db.execSQL("INSERT INTO archive_baseline(media_key) VALUES (?)", new Object[]{key});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    Set<String> archiveBaselineKeys() {
        return keys("SELECT media_key FROM archive_baseline");
    }

    boolean isArchiveBaseline(String key) {
        try (Cursor rows = getReadableDatabase().rawQuery(
                "SELECT 1 FROM archive_baseline WHERE media_key=?", new String[]{key})) {
            return rows.moveToFirst();
        }
    }

    Set<String> archivedKeys() {
        Set<String> result = new HashSet<>();
        try (Cursor rows = getReadableDatabase().rawQuery(
                "SELECT notification_key,media_path FROM previews WHERE source='archive'", null)) {
            while (rows.moveToNext()) {
                if (mediaExists(rows.getString(1))) result.add(rows.getString(0));
            }
        }
        return result;
    }

    private Set<String> keys(String sql) {
        Set<String> keys = new HashSet<>();
        try (Cursor rows = getReadableDatabase().rawQuery(sql, null)) {
            while (rows.moveToNext()) keys.add(rows.getString(0));
        }
        return keys;
    }

    void saveArchive(Preview preview) {
        SQLiteDatabase db = getWritableDatabase();
        if (db.update("previews", mediaValues(preview), "source='archive' AND notification_key=?",
                new String[]{preview.notificationKey}) == 0) {
            db.insertOrThrow("previews", null, values(preview));
        }
    }

    static final class Preview {
        final String notificationKey;
        final String packageName;
        final String chat;
        final String sender;
        final String body;
        final long messageTime;
        final long capturedAt;
        final String mediaPath;
        final String mediaMime;
        final String source;
        final MediaFiles.State mediaState;
        final PageKey pageKey;

        Preview(String notificationKey, String packageName, String chat, String sender,
                String body, long messageTime, long capturedAt) {
            this(notificationKey, packageName, chat, sender, body, messageTime, capturedAt,
                    null, null, "notification");
        }

        Preview(String notificationKey, String packageName, String chat, String sender,
                String body, long messageTime, long capturedAt, String mediaPath,
                String mediaMime, String source) {
            this(notificationKey, packageName, chat, sender, body, messageTime, capturedAt, mediaPath,
                    mediaMime, source, mediaPath != null ? MediaFiles.State.SAVED
                            : mediaMime == null ? MediaFiles.State.NONE : MediaFiles.State.UNAVAILABLE, null);
        }

        private Preview(String notificationKey, String packageName, String chat, String sender, String body,
                        long messageTime, long capturedAt, String mediaPath, String mediaMime, String source,
                        MediaFiles.State mediaState, PageKey pageKey) {
            this.notificationKey = notificationKey;
            this.packageName = packageName;
            this.chat = chat;
            this.sender = sender;
            this.body = body;
            this.messageTime = messageTime;
            this.capturedAt = capturedAt;
            this.mediaPath = mediaPath;
            this.mediaMime = mediaMime;
            this.source = source;
            this.mediaState = mediaState;
            this.pageKey = pageKey;
        }

        Preview withMedia(String path, String mime) {
            return new Preview(notificationKey, packageName, chat, sender, body,
                    messageTime, capturedAt, path, mime, source);
        }
    }

    static final class Conversation {
        final String source, app, key, fallbackChat, title, sender, snippet;
        final long timestamp;
        final PageKey pageKey;

        Conversation(Cursor row) {
            source = row.getString(0);
            app = row.getString(1);
            key = row.getString(2);
            fallbackChat = row.getString(3);
            title = row.getString(4);
            sender = row.getString(5);
            snippet = row.getString(6);
            timestamp = row.getLong(7);
            pageKey = new PageKey(timestamp, row.getLong(8));
        }
    }

    List<Conversation> conversations(String search, PageKey before, int limit) {
        String query = search.trim();
        String[] args = query.isEmpty() ? pageArguments(before, limit)
                : pageArguments(before, limit, query, query, query);
        SQLiteDatabase db = getReadableDatabase();
        boolean commonSearch = !query.isEmpty() && searchMatchesSample(db, query);
        List<Conversation> result = new ArrayList<>();
        try (Cursor cursor = db.rawQuery(conversationListSql(!query.isEmpty(), before != null, commonSearch), args)) {
            while (cursor.moveToNext()) result.add(new Conversation(cursor));
        }
        return result;
    }

    private static boolean searchMatchesSample(SQLiteDatabase db, String query) {
        // Grouped checks save work when several conversations match and many previews share a conversation.
        // The sample only chooses the plan. Both plans search the full saved history.
        try (Cursor sample = db.rawQuery(SEARCH_SAMPLE, new String[]{query, query, query})) {
            if (!sample.moveToFirst() || sample.getInt(2) < SEARCH_SAMPLE_MATCHES) return false;
            int groups = sample.getInt(0);
            int previews = sample.getInt(1);
            return groups * 4 <= previews * 3;
        }
    }

    static String conversationListSql(boolean searching, boolean paging, boolean commonSearch) {
        return "WITH groups AS (SELECT DISTINCT " + GROUP_FIELDS + " FROM previews WHERE " + CHAT_ROWS
                + (searching && !commonSearch ? " AND " + MATCH : "") + ")"
                + " SELECT groups.source,groups.package_name,groups.conversation_key,groups.fallback_chat,"
                + " latest.chat,latest.sender,latest.body,latest.message_time,latest.id"
                + " FROM groups JOIN previews latest ON latest.id=(SELECT id FROM previews WHERE " + GROUP_MATCH
                + NEWEST_FIRST + " LIMIT 1)"
                + " WHERE 1=1"
                + (searching && commonSearch
                        ? " AND EXISTS (SELECT 1 FROM previews WHERE " + GROUP_MATCH + " AND " + MATCH + ")" : "")
                + olderThan(paging) + NEWEST_FIRST + " LIMIT ?";
    }

    List<Preview> conversationHistory(String source, String app, String key, String fallbackChat,
                                      String search, PageKey before, int limit) {
        String query = search.trim();
        return queryPreviews(historySql(!query.isEmpty(), before != null), query.isEmpty()
                ? pageArguments(before, limit, source, app, key, fallbackChat)
                : pageArguments(before, limit, source, app, key, fallbackChat, query, query, query));
    }

    static String historySql(boolean searching, boolean paging) {
        return historyRows(searching) + olderThan(paging) + NEWEST_FIRST + " LIMIT ?";
    }

    private static String historyRows(boolean searching) {
        return "SELECT " + FIELDS + " FROM previews WHERE " + CHAT_ROWS
                + " AND source=? AND package_name=? AND " + CONVERSATION_KEY + "=? AND " + FALLBACK_CHAT + "=?"
                + (searching ? " AND " + MATCH : "");
    }

    enum AttachmentType { ALL, PHOTO, VIDEO, OTHER }
    enum Availability { ANY, SAVED, UNAVAILABLE }

    List<Preview> attachments(AttachmentType type, Availability availability, PageKey before, int limit) {
        if (availability == Availability.ANY) {
            return queryPreviews(attachmentsSql(type, before != null) + " LIMIT ?", pageArguments(before, limit));
        }
        List<Preview> matches = new ArrayList<>();
        int scanSize = 256;
        while (matches.size() < limit) {
            List<Preview> batch = queryPreviews(attachmentsSql(type, before != null) + " LIMIT ?",
                    pageArguments(before, scanSize));
            for (Preview row : batch) {
                boolean saved = row.mediaState == MediaFiles.State.SAVED;
                if (saved == (availability == Availability.SAVED)) matches.add(row);
                if (matches.size() == limit) return matches;
            }
            if (batch.size() < scanSize) break;
            before = batch.get(batch.size() - 1).pageKey;
        }
        return matches;
    }

    static String attachmentsSql(AttachmentType type, boolean paging) {
        return attachmentRows(type) + olderThan(paging) + NEWEST_FIRST;
    }

    private static String attachmentRows(AttachmentType type) {
        String condition;
        switch (type) {
            case PHOTO: condition = " AND media_mime LIKE 'image/%'"; break;
            case VIDEO: condition = " AND media_mime LIKE 'video/%'"; break;
            case OTHER:
                condition = " AND (media_mime IS NULL OR (media_mime NOT LIKE 'image/%'"
                        + " AND media_mime NOT LIKE 'video/%'))";
                break;
            default: condition = "";
        }
        return "SELECT " + FIELDS + " FROM previews WHERE " + MEDIA_ROWS
                + condition;
    }

    Preview neighboringMedia(MediaSequence sequence, PageKey current, boolean next) {
        String sql;
        String[] filters;
        if (sequence.type != null) {
            if (sequence.availability == Availability.UNAVAILABLE || sequence.type == AttachmentType.OTHER) {
                return null;
            }
            sql = attachmentRows(sequence.type);
            filters = new String[0];
        } else {
            boolean searching = !sequence.search.isEmpty();
            sql = historyRows(searching);
            filters = searching
                    ? new String[]{sequence.source, sequence.app, sequence.key, sequence.fallback,
                            sequence.search, sequence.search, sequence.search}
                    : new String[]{sequence.source, sequence.app, sequence.key, sequence.fallback};
        }
        sql += " AND media_path IS NOT NULL AND (media_mime GLOB 'image/*' OR media_mime GLOB 'video/*')";
        sql += next ? olderThan(true) + NEWEST_FIRST : " AND (message_time,id)>(?,?) ORDER BY message_time,id";
        sql += " LIMIT ?";
        int batchSize = 32;
        while (!Thread.currentThread().isInterrupted()) {
            List<Preview> batch = queryPreviews(sql, pageArguments(current, batchSize, filters));
            for (Preview row : batch) {
                if (row.mediaState != MediaFiles.State.SAVED) continue;
                try {
                    if (MediaViewerActivity.localAttachment(mediaDir.getParentFile(), row.mediaPath) != null) {
                        return row;
                    }
                } catch (IOException ignored) {
                    // Ignore an attachment that could not be resolved.
                }
            }
            if (batch.size() < batchSize) return null;
            current = batch.get(batch.size() - 1).pageKey;
        }
        return null;
    }

    static String setupTextSql() {
        return "SELECT 1 FROM previews WHERE source='notification'"
                + " AND package_name IN ('com.whatsapp','com.whatsapp.w4b')"
                + " AND captured_at>=? AND instr(lower(body),lower(?))>0 LIMIT 1";
    }

    boolean setupTextCaptured(long started, String phrase) {
        try (Cursor result = getReadableDatabase().rawQuery(setupTextSql(),
                new String[]{Long.toString(started), phrase})) {
            return result.moveToFirst();
        }
    }

    static String setupPhotosSql(boolean confirmed) {
        return "SELECT " + FIELDS + " FROM previews WHERE source='archive'"
                + " AND captured_at>=? AND media_path IS NOT NULL AND media_mime LIKE 'image/%'"
                + (confirmed ? " AND notification_key=?" : "")
                + " ORDER BY captured_at DESC,id DESC";
    }

    List<Preview> setupPhotoCandidates(long started) {
        return queryPreviews(setupPhotosSql(false), new String[]{Long.toString(started)}, 12);
    }

    boolean setupPhotoAvailable(long started, String key) {
        return !queryPreviews(setupPhotosSql(true), new String[]{Long.toString(started), key}, 1).isEmpty();
    }

    static final class StorageSummary {
        final long previews, archiveEntries, attachmentBytes, lastNotification;

        StorageSummary(long previews, long archiveEntries, long attachmentBytes, long lastNotification) {
            this.previews = previews;
            this.archiveEntries = archiveEntries;
            this.attachmentBytes = attachmentBytes;
            this.lastNotification = lastNotification;
        }
    }

    static String storageSummarySql() {
        return "SELECT count(CASE WHEN source<>'archive' THEN 1 END),"
                + " count(CASE WHEN source='archive' THEN 1 END),"
                + " coalesce(max(CASE WHEN source='notification' THEN captured_at END),0) FROM previews";
    }

    StorageSummary storageInfo() {
        try (Cursor count = getReadableDatabase().rawQuery(storageSummarySql(), null)) {
            count.moveToFirst();
            return new StorageSummary(count.getLong(0), count.getLong(1),
                    fileBytes(mediaDir) + fileBytes(archiveDir), count.getLong(2));
        }
    }

    static final class StorageBreakdown {
        final StorageSummary summary;
        final long databaseBytes, cacheBytes;

        StorageBreakdown(StorageSummary summary, long databaseBytes, long cacheBytes) {
            this.summary = summary;
            this.databaseBytes = databaseBytes;
            this.cacheBytes = cacheBytes;
        }
    }

    StorageBreakdown storageBreakdown() {
        StorageSummary summary = storageInfo();
        long databaseBytes = databaseFile.length();
        for (String suffix : new String[]{"-wal", "-shm", "-journal"}) {
            databaseBytes += new File(databaseFile.getPath() + suffix).length();
        }
        return new StorageBreakdown(summary, databaseBytes, treeBytes(cacheDir));
    }

    private static long treeBytes(File file) {
        if (Files.isSymbolicLink(file.toPath())) return 0;
        if (file.isFile()) return file.length();
        File[] children = file.listFiles();
        long bytes = 0;
        if (children != null) for (File child : children) bytes += treeBytes(child);
        return bytes;
    }

    private static long fileBytes(File directory) {
        File[] files = directory.listFiles();
        long bytes = 0;
        if (files != null) for (File file : files) if (file.isFile()) bytes += file.length();
        return bytes;
    }

    private static ContentValues values(Preview message) {
        ContentValues values = new ContentValues();
        values.put("notification_key", message.notificationKey);
        values.put("package_name", message.packageName);
        values.put("chat", message.chat);
        values.put("sender", message.sender);
        values.put("body", message.body);
        values.put("message_time", message.messageTime);
        values.put("captured_at", message.capturedAt);
        values.put("media_path", message.mediaPath);
        values.put("media_mime", message.mediaMime);
        values.put("source", message.source);
        return values;
    }

    private static String[] identity(Preview message) {
        return new String[]{message.notificationKey, message.sender,
                Long.toString(message.messageTime), message.body};
    }

    // Store a replay marker without retaining the deleted message text.
    private static String fingerprint(String app, String key, String sender, long time, String body) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String part : new String[]{app, key, sender, Long.toString(time), body}) {
                byte[] bytes = part.getBytes(StandardCharsets.UTF_8);
                digest.update(Integer.toString(bytes.length).getBytes(StandardCharsets.US_ASCII));
                digest.update((byte) ':');
                digest.update(bytes);
            }
            return Base64.getEncoder().encodeToString(digest.digest());
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static boolean wasDeleted(SQLiteDatabase db, Preview preview) {
        if (!"notification".equals(preview.source)) return false;
        try (Cursor match = db.rawQuery("SELECT 1 FROM deleted_notifications WHERE fingerprint=?",
                new String[]{fingerprint(preview.packageName, preview.notificationKey,
                        preview.sender, preview.messageTime, preview.body)})) {
            return match.moveToFirst();
        }
    }

    boolean hasSavedMedia(Preview message) {
        return hasSavedMedia(getReadableDatabase(), message);
    }

    private boolean hasSavedMedia(SQLiteDatabase db, Preview message) {
        try (Cursor cursor = db.query("previews", new String[]{"media_path"},
                MESSAGE, identity(message), null, null, null, "1")) {
            return cursor.moveToFirst() && mediaExists(cursor.getString(0));
        }
    }

    static boolean mediaExists(String path) {
        return MediaFiles.state(path, null) == MediaFiles.State.SAVED;
    }

    boolean hasImport(String firstMessageKey) {
        return exists("notification_key=? AND source='import'", new String[]{firstMessageKey});
    }

    Set<String> damagedImportRows(String key) {
        Set<String> result = new HashSet<>();
        try (Cursor rows = getReadableDatabase().rawQuery(
                "SELECT notification_key,media_path FROM previews WHERE source='import'"
                        + " AND notification_key>=? AND notification_key<? AND media_path IS NOT NULL",
                new String[]{key + ":", key + ";"})) {
            while (rows.moveToNext()) {
                if (!mediaExists(rows.getString(1))) result.add(rows.getString(0));
            }
        }
        return result;
    }

    private static ContentValues mediaValues(Preview message) {
        ContentValues media = new ContentValues();
        media.put("media_path", message.mediaPath);
        media.put("media_mime", message.mediaMime);
        return media;
    }

    private boolean exists(String selection, String[] args) {
        try (Cursor cursor = getReadableDatabase().query("previews", new String[]{"id"},
                selection, args, null, null, null, "1")) {
            return cursor.moveToFirst();
        }
    }

    boolean save(List<Preview> messages) {
        boolean changed = false;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (Preview message : messages) {
                if (wasDeleted(db, message)) {
                    if (message.mediaPath != null && !exists("media_path=?", new String[]{message.mediaPath})) {
                        new File(message.mediaPath).delete();
                    }
                    continue;
                }
                boolean inserted = db.insertWithOnConflict("previews", null, values(message),
                        SQLiteDatabase.CONFLICT_IGNORE) != -1;
                changed |= inserted;
                if (inserted) CaptureService.diagnostic("database inserted media=" + (message.mediaPath != null));
                if (!inserted && message.mediaPath != null) {
                    if (hasSavedMedia(db, message)) {
                        new File(message.mediaPath).delete();
                    } else {
                        if (db.update("previews", mediaValues(message), MESSAGE, identity(message)) > 0) {
                            changed = true;
                            CaptureService.diagnostic("database attached media to existing row");
                        } else {
                            new File(message.mediaPath).delete();
                        }
                    }
                } else if (!inserted && message.mediaMime != null) {
                    ContentValues media = new ContentValues();
                    media.put("media_mime", message.mediaMime);
                    changed |= db.update("previews", media,
                            MESSAGE + " AND media_path IS NULL AND media_mime IS NULL",
                            identity(message)) > 0;
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return changed;
    }

    List<Preview> find(String search, int limit) {
        String query = search.trim();
        return queryPreviews("SELECT " + FIELDS + " FROM previews"
                        + (query.isEmpty() ? "" : " WHERE " + MATCH) + " ORDER BY message_time DESC,id DESC"
                        + (limit > 0 ? " LIMIT " + limit : ""),
                query.isEmpty() ? null : new String[]{query, query, query});
    }

    Cursor backupRows() {
        return getReadableDatabase().rawQuery("SELECT " + FIELDS + " FROM previews ORDER BY id", null);
    }

    boolean hasHistory() {
        return hasHistory(getReadableDatabase());
    }

    private static boolean hasHistory(SQLiteDatabase db) {
        try (Cursor cursor = db.rawQuery("SELECT 1 FROM previews LIMIT 1", null)) {
            return cursor.moveToFirst();
        }
    }

    interface BackupRows {
        int restore(Consumer<Preview> insert) throws IOException;
    }

    // Keep restored rows invisible until the complete, authenticated payload parses successfully.
    int restoreBackup(BackupRows rows) throws IOException {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (hasHistory(db)) throw new EncryptedBackup.RequiresEmptyStore();
            int count = rows.restore(row -> db.insertOrThrow("previews", null, values(row)));
            db.setTransactionSuccessful();
            return count;
        } finally {
            db.endTransaction();
        }
    }

    private List<Preview> queryPreviews(String sql, String[] args) {
        return queryPreviews(sql, args, 0);
    }

    // A positive file limit collects only rows whose attachment still exists.
    private List<Preview> queryPreviews(String sql, String[] args, int fileLimit) {
        List<Preview> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(sql, args)) {
            while ((fileLimit == 0 || result.size() < fileLimit) && cursor.moveToNext()) {
                String path = cursor.getString(7);
                String mime = cursor.getString(8);
                MediaFiles.State mediaState = MediaFiles.state(path, mime);
                if (fileLimit > 0 && mediaState != MediaFiles.State.SAVED) continue;
                if (path != null && mediaState != MediaFiles.State.SAVED) {
                    CaptureService.diagnostic("database attachment file unavailable");
                    path = null;
                    if (mime == null) mime = "application/octet-stream";
                }
                result.add(new Preview(cursor.getString(0), cursor.getString(1),
                        cursor.getString(2), cursor.getString(3), cursor.getString(4),
                        cursor.getLong(5), cursor.getLong(6), path, mime, cursor.getString(9), mediaState,
                        new PageKey(cursor.getLong(5), cursor.getLong(10))));
            }
        }
        return result;
    }

    void clear() {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("previews", null, null);
            db.delete("archive_baseline", null, null);
            db.delete("deleted_notifications", null, null);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        boolean stagingCleared;
        try {
            stagingCleared = MediaFiles.clearStaging(cacheDir);
        } catch (IOException failure) {
            stagingCleared = false;
        }
        if (!(clearFiles(mediaDir) & clearFiles(archiveDir) & stagingCleared)) {
            throw new IllegalStateException("Some saved media could not be removed");
        }
    }

    boolean deleteConversation(String source, String app, String key, String fallback) throws IOException {
        return deleteSaved(CHAT_ROWS + " AND source=? AND package_name=? AND " + CONVERSATION_KEY
                + "=? AND " + FALLBACK_CHAT + "=?", new String[]{source, app, key, fallback}, false);
    }

    boolean deletePreview(Preview preview, boolean attachmentOnly) throws IOException {
        if (preview.pageKey == null) return false;
        String where = "id=? AND source=? AND package_name=? AND captured_at=? AND " + MESSAGE;
        List<String> args = new ArrayList<>();
        Collections.addAll(args, Long.toString(preview.pageKey.id), preview.source, preview.packageName,
                Long.toString(preview.capturedAt));
        Collections.addAll(args, identity(preview));
        if (attachmentOnly) where += " AND " + MEDIA_ROWS;
        return deleteSaved(where, args.toArray(new String[0]), attachmentOnly);
    }

    // Run on STORAGE so a file cannot gain a new reference between the transaction and unlink.
    private boolean deleteSaved(String where, String[] args, boolean attachmentOnly) throws IOException {
        SQLiteDatabase db = getWritableDatabase();
        Set<File> files = new HashSet<>();
        int changed;
        db.beginTransaction();
        try {
            try (Cursor rows = db.query("previews",
                    new String[]{"notification_key", "sender", "message_time", "body", "media_path",
                            "source", "package_name"},
                    where, args, null, null, null)) {
                while (rows.moveToNext()) {
                    String key = rows.getString(0);
                    String source = rows.getString(5);
                    if ("notification".equals(source)) {
                        db.execSQL("INSERT OR IGNORE INTO deleted_notifications(fingerprint) VALUES(?)",
                                new Object[]{fingerprint(rows.getString(6), key, rows.getString(1),
                                        rows.getLong(2), rows.getString(3))});
                    } else if ("archive".equals(source)) {
                        db.execSQL("INSERT OR IGNORE INTO archive_baseline(media_key) VALUES(?)", new Object[]{key});
                    }
                    File file = MediaFiles.ownedAttachment(mediaDir.getParentFile(), rows.getString(4));
                    if (file != null) files.add(file);
                }
            }
            if (attachmentOnly) {
                // Archive entries have no chat preview to keep.
                changed = db.delete("previews", where + " AND source='archive'", args);
                ContentValues noAttachment = new ContentValues();
                noAttachment.putNull("media_path");
                noAttachment.putNull("media_mime");
                changed += db.update("previews", noAttachment, where + " AND source<>'archive'", args);
            } else {
                changed = db.delete("previews", where, args);
            }
            if (!files.isEmpty()) {
                try (Cursor remaining = db.rawQuery(
                        "SELECT DISTINCT media_path FROM previews WHERE media_path IS NOT NULL", null)) {
                    while (!files.isEmpty() && remaining.moveToNext()) {
                        files.remove(new File(remaining.getString(0)).getCanonicalFile());
                    }
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        boolean complete = true;
        for (File file : files) complete &= file.delete() || !file.exists();
        if (!complete) {
            recovered = false;
            throw new IOException("Saved attachment cleanup incomplete");
        }
        return changed > 0;
    }

    static final class RetentionPreview {
        final long previews, archiveEntries, attachmentBytes;
        final int files;

        RetentionPreview(long previews, long archiveEntries, int files, long attachmentBytes) {
            this.previews = previews;
            this.archiveEntries = archiveEntries;
            this.files = files;
            this.attachmentBytes = attachmentBytes;
        }
    }

    RetentionPreview previewRetention(long cutoff) throws IOException {
        return retention(getReadableDatabase(), cutoff, new ArrayList<>());
    }

    // The storage executor serializes this transaction and file removal with all media writes.
    RetentionPreview applyRetention(long cutoff) throws IOException {
        SQLiteDatabase db = getWritableDatabase();
        List<File> expired = new ArrayList<>();
        RetentionPreview preview;
        db.beginTransaction();
        try {
            preview = retention(db, cutoff, expired);
            String[] args = {Long.toString(cutoff)};
            db.execSQL("INSERT OR IGNORE INTO archive_baseline(media_key)"
                    + " SELECT notification_key FROM previews WHERE source='archive' AND captured_at<?", args);
            db.delete("previews", "captured_at<?", args);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        boolean complete = true;
        for (File file : expired) complete &= file.delete() || !file.exists();
        if (!complete) {
            recovered = false;
            throw new IOException("Retention file cleanup incomplete");
        }
        return preview;
    }

    private RetentionPreview retention(SQLiteDatabase db, long cutoff, List<File> expired) throws IOException {
        String[] args = {Long.toString(cutoff)};
        long previews, archiveEntries;
        try (Cursor count = db.rawQuery("SELECT count(CASE WHEN source<>'archive' THEN 1 END),"
                + " count(CASE WHEN source='archive' THEN 1 END) FROM previews WHERE captured_at<?", args)) {
            count.moveToFirst();
            previews = count.getLong(0);
            archiveEntries = count.getLong(1);
        }
        if (previews == 0 && archiveEntries == 0) return new RetentionPreview(0, 0, 0, 0);

        Map<File, Boolean> references = new HashMap<>();
        try (Cursor rows = db.rawQuery("SELECT media_path,max(captured_at) FROM previews"
                + " WHERE media_path IS NOT NULL GROUP BY media_path", null)) {
            while (rows.moveToNext()) {
                File path = MediaFiles.ownedAttachment(mediaDir.getParentFile(), rows.getString(0));
                if (path != null) {
                    boolean retained = rows.getLong(1) >= cutoff;
                    references.merge(path, retained, (a, b) -> a || b);
                }
            }
        }
        long bytes = 0;
        for (Map.Entry<File, Boolean> entry : references.entrySet()) {
            File file = entry.getKey();
            if (!entry.getValue() && file.isFile()) {
                expired.add(file);
                bytes += file.length();
            }
        }
        return new RetentionPreview(previews, archiveEntries, expired.size(), bytes);
    }

    private static boolean clearFiles(File directory) {
        if (!directory.exists()) return true;
        File[] files = directory.listFiles();
        if (files == null) return false;
        boolean cleared = true;
        for (File file : files) cleared &= file.delete();
        return cleared;
    }

    // Run on the storage executor, serialized with import and final media publication.
    void recoverMedia(boolean refresh) {
        if (recovered && !refresh) return;
        recovered = false;
        try {
            Set<File> referenced = new HashSet<>();
            try (Cursor rows = getReadableDatabase().rawQuery(
                    "SELECT DISTINCT media_path FROM previews WHERE media_path IS NOT NULL", null)) {
                while (rows.moveToNext()) referenced.add(new File(rows.getString(0)).getCanonicalFile());
            }
            recovered = MediaFiles.removeOrphans(mediaDir, MediaFiles.MEDIA, referenced)
                    & MediaFiles.removeOrphans(archiveDir, MediaFiles.ARCHIVE, referenced)
                    & MediaFiles.removeOrphans(cacheDir, MediaFiles.IMPORT_TEMP, Collections.emptySet())
                    & MediaFiles.removeOrphans(cacheDir, MediaFiles.BACKUP_TEMP, Collections.emptySet());
        } catch (IOException | RuntimeException failure) {
            // An unreadable reference must not cause a file to be discarded.
        }
        if (!recovered) CaptureService.diagnostic("media recovery incomplete");
    }

    void saveImported(List<Preview> messages, boolean repair) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (Preview message : messages) {
                if (repair) {
                    if (db.update("previews", mediaValues(message),
                            "source='import' AND notification_key=? AND sender=? AND body=?",
                            new String[]{message.notificationKey, message.sender, message.body}) == 0) {
                        throw new IllegalStateException("Import row disappeared during repair");
                    }
                } else {
                    db.insertOrThrow("previews", null, values(message));
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }
}
