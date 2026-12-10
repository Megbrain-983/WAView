package dev.waview.app;

import android.content.Context;
import android.database.Cursor;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

final class EncryptedBackup {
    private static final int MAX_ROWS = 250_000;
    private static final int MAX_TEXT = 1024 * 1024;

    private EncryptedBackup() {}

    static final class RequiresEmptyStore extends IOException {}

    static int write(Context context, OutputStream destination, char[] password)
            throws IOException, GeneralSecurityException {
        MessageStore store = MessageStore.get(context);
        Map<File, Integer> paths = new HashMap<>();
        int count = 0;
        byte[] buffer = new byte[8192];
        try (BackupCipher.Writer cipher = new BackupCipher.Writer(new BufferedOutputStream(destination), password);
             Cursor cursor = store.backupRows()) {
            DataOutputStream out = new DataOutputStream(cipher);
            while (cursor.moveToNext()) {
                if (++count > MAX_ROWS) throw new IOException("Too many saved items");
                File file = MediaViewerActivity.localAttachment(context.getFilesDir(), cursor.getString(7));
                out.writeByte(1);
                for (int column = 0; column <= 4; column++) writeText(out, cursor.getString(column));
                out.writeLong(cursor.getLong(5));
                out.writeLong(cursor.getLong(6));
                String mime = cursor.getString(8);
                if (mime == null && cursor.getString(7) != null) mime = "application/octet-stream";
                writeText(out, mime);
                writeText(out, cursor.getString(9));
                writeAttachment(out, file, paths, buffer);
            }
            out.writeByte(0);
            cipher.finish();
        }
        return count;
    }

    private static void writeAttachment(DataOutputStream out, File file, Map<File, Integer> paths,
                                        byte[] buffer) throws IOException {
        if (file == null) {
            out.writeInt(0);
            return;
        }
        Integer index = paths.get(file);
        if (index != null) {
            out.writeInt(index);
            return;
        }
        long size = file.length();
        if (size <= 0 || size > MediaArchive.FILE_LIMIT) throw new IOException("Invalid saved attachment size");
        index = paths.size() + 1;
        paths.put(file, index);
        out.writeInt(index);
        out.writeBoolean("archive".equals(file.getParentFile().getName()));
        out.writeInt((int) size);
        try (DataInputStream input = new DataInputStream(new FileInputStream(file))) {
            copyExactly(input, out, (int) size, buffer);
            if (input.read() != -1) throw new IOException("Saved file changed during backup");
        }
    }

    static int restore(Context context, InputStream source, char[] password)
            throws IOException, GeneralSecurityException {
        MessageStore store = MessageStore.get(context);
        File payload = null;
        List<File> attachments = new ArrayList<>();
        boolean restored = false;
        try {
            try (InputStream encrypted = new BufferedInputStream(source)) {
                if (store.hasHistory()) throw new RequiresEmptyStore();
                store.recoverMedia(false);
                payload = File.createTempFile("backup-restore-", ".part", context.getCacheDir());
                try (OutputStream staged = new BufferedOutputStream(new FileOutputStream(payload))) {
                    BackupCipher.decrypt(encrypted, staged, password, BackupCipher.MAX_PAYLOAD);
                }
            }
            File verified = payload;
            int count = store.restoreBackup(insert -> readPayload(context, verified, attachments, insert));
            restored = true;
            return count;
        } finally {
            if (payload != null) payload.delete();
            if (!restored) for (File file : attachments) file.delete();
        }
    }

    private static int readPayload(Context context, File payload, List<File> files,
                                   Consumer<MessageStore.Preview> insert) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(payload)))) {
            int count = 0;
            byte[] buffer = new byte[8192];
            for (int marker; (marker = in.readUnsignedByte()) != 0;) {
                if (marker != 1 || ++count > MAX_ROWS) throw new IOException("Invalid backup record");
                String key = requiredText(in);
                String app = requiredText(in);
                String chat = requiredText(in);
                String sender = requiredText(in);
                String body = requiredText(in);
                long messageTime = in.readLong();
                long capturedAt = in.readLong();
                String mime = readText(in);
                String source = requiredText(in);
                if (!"notification".equals(source) && !"import".equals(source) && !"archive".equals(source)) {
                    throw new IOException("Unknown backup source");
                }
                String path = readAttachment(context, in, files, buffer);
                insert.accept(new MessageStore.Preview(key, app, chat, sender, body,
                        messageTime, capturedAt, path, mime, source));
            }
            if (in.read() != -1) throw new IOException("Unexpected backup content");
            return count;
        }
    }

    private static String readAttachment(Context context, DataInputStream in, List<File> files,
                                         byte[] buffer) throws IOException {
        int index = in.readInt();
        if (index == 0) return null;
        if (index < 0 || index > files.size() + 1) throw new IOException("Invalid attachment reference");
        if (index <= files.size()) return files.get(index - 1).getAbsolutePath();
        boolean archived = in.readBoolean();
        int size = in.readInt();
        if (size <= 0 || size > MediaArchive.FILE_LIMIT) throw new IOException("Invalid backup attachment size");
        File directory = new File(context.getFilesDir(), archived ? "archive" : "media");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Could not restore media");
        File file = File.createTempFile(archived ? "backup-" : "media-", ".bin", directory);
        files.add(file);
        try (FileOutputStream out = new FileOutputStream(file)) {
            copyExactly(in, out, size, buffer);
        }
        return file.getAbsolutePath();
    }

    private static void copyExactly(DataInputStream input, OutputStream output, int size, byte[] buffer)
            throws IOException {
        while (size > 0) {
            int count = Math.min(buffer.length, size);
            input.readFully(buffer, 0, count);
            output.write(buffer, 0, count);
            size -= count;
        }
    }

    private static void writeText(DataOutputStream output, String value) throws IOException {
        if (value == null) {
            output.writeInt(-1);
            return;
        }
        byte[] utf8 = value.getBytes(StandardCharsets.UTF_8);
        if (utf8.length > MAX_TEXT) throw new IOException("Saved text exceeds the backup limit");
        output.writeInt(utf8.length);
        output.write(utf8);
    }

    private static String requiredText(DataInputStream input) throws IOException {
        String value = readText(input);
        if (value == null) throw new IOException("Missing backup field");
        return value;
    }

    private static String readText(DataInputStream input) throws IOException {
        int length = input.readInt();
        if (length == -1) return null;
        if (length < 0 || length > MAX_TEXT) throw new IOException("Invalid backup text size");
        byte[] utf8 = new byte[length];
        input.readFully(utf8);
        return new String(utf8, StandardCharsets.UTF_8);
    }
}
