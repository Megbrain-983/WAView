package dev.waview.app;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class ChatImport {
    private static final int TEXT_LIMIT = 20 * 1024 * 1024;
    private static final int TOTAL_LIMIT = 250 * 1024 * 1024;
    static final int FILE_LIMIT = 25 * 1024 * 1024;
    private static final int MAX_ENTRIES = 10000;
    private static final int MAX_MESSAGES = 50000;
    private static final int MAX_BODY = 256 * 1024;
    private static final String TIME = "(\\d{1,2}):(\\d{2})(?::(\\d{2}))?(?:\\s*([AP]M))?";
    // Allow a single-digit final day only when the year comes first.
    private static final String DATE = "(?=\\d{4}[/.\\-]|\\d{1,2}[/.\\-]\\d{1,2}[/.\\-]\\d{2,4})"
            + "(\\d{1,4})[/.\\-](\\d{1,2})[/.\\-](\\d{1,4}),?\\s+";
    private static final Pattern ANDROID =
            Pattern.compile("^" + DATE + TIME + "\\s+-\\s+(.*)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern BRACKETED =
            Pattern.compile("^\\[" + DATE + TIME + "\\]\\s+(.*)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTACHMENT =
            Pattern.compile("^(?:<attached: (.+)>|(.+) \\(file attached\\))$", Pattern.CASE_INSENSITIVE);

    static final class Result {
        final int messages;
        final int missingMedia;
        final int restoredMedia;

        Result(int messages, int missingMedia, int restoredMedia) {
            this.messages = messages;
            this.missingMedia = missingMedia;
            this.restoredMedia = restoredMedia;
        }
    }

    private ChatImport() {}

    static String userError(Exception failure) {
        if (failure instanceof ImportProblem || failure instanceof SizeLimitExceeded) {
            return "Import failed. " + failure.getMessage();
        }
        if (failure instanceof SecurityException) return "WAView could not access the selected ZIP.";
        return "Could not import the ZIP. Check that it is a readable WhatsApp chat export.";
    }

    private static final class ImportProblem extends IOException {
        ImportProblem(String message) {
            super(message);
        }

        ImportProblem(String message, Throwable cause) {
            super(message, cause);
        }
    }

    static Result read(Context context, Uri uri) throws Exception {
        MessageStore store = MessageStore.get(context);
        store.recoverMedia(false);
        File archive = File.createTempFile("chat-", ".zip", context.getCacheDir());
        List<File> created = new ArrayList<>();
        boolean saved = false;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream source = context.getContentResolver().openInputStream(uri)) {
                if (source == null) throw new ImportProblem("Cannot open ZIP");
                try (OutputStream output = new FileOutputStream(archive)) {
                    copy(new DigestInputStream(source, digest), output, TOTAL_LIMIT);
                }
            }
            StringBuilder key = new StringBuilder("import:");
            for (byte value : digest.digest()) {
                key.append(Character.forDigit((value & 0xff) >>> 4, 16));
                key.append(Character.forDigit(value & 0xf, 16));
            }
            boolean repair = store.hasImport(key + ":0");
            Set<String> damaged = repair ? store.damagedImportRows(key.toString()) : Collections.emptySet();
            if (repair && damaged.isEmpty()) return new Result(0, 0, 0);

            List<MessageStore.Preview> rows = new ArrayList<>();
            int missing = 0;
            try (ZipFile zip = new ZipFile(archive)) {
                Map<String, ZipEntry> files = entries(zip);
                ZipEntry transcript = transcript(files);
                String dateOrder = new String(android.text.format.DateFormat.getDateFormatOrder(context));
                boolean monthFirst = dateOrder.indexOf('M') < dateOrder.indexOf('d');
                List<Parsed> parsed = parse(readText(zip, transcript), monthFirst);
                if (parsed.isEmpty()) throw new ImportProblem("No readable chat messages found");

                Map<String, File> copied = new HashMap<>();
                File mediaDir = new File(context.getFilesDir(), "media");
                String chat = displayName(context, uri);
                long importedAt = System.currentTimeMillis();
                for (int index = 0; index < parsed.size(); index++) {
                    Parsed item = parsed.get(index);
                    String rowKey = key + ":" + index;
                    if (repair && !damaged.contains(rowKey)) continue;
                    String body = item.body.toString();
                    int newline = body.indexOf('\n');
                    String firstLine = clean(newline < 0 ? body : body.substring(0, newline)).trim();
                    Matcher attachment = ATTACHMENT.matcher(firstLine);
                    boolean explicit = attachment.matches();
                    String name = explicit
                            ? (attachment.group(1) != null ? attachment.group(1) : attachment.group(2))
                            : firstLine;
                    ZipEntry entry = files.get(name);
                    File file = null;
                    String mime = null;
                    if (entry != null && entry != transcript && entry.getSize() > 0) {
                        file = copied.get(name);
                        if (file == null) {
                            if (!mediaDir.isDirectory() && !mediaDir.mkdirs()) {
                                throw new ImportProblem("Cannot create media storage");
                            }
                            file = File.createTempFile("media-", ".bin", mediaDir);
                            created.add(file);
                            try (OutputStream output = new FileOutputStream(file)) {
                                copyEntry(zip, entry, output, FILE_LIMIT);
                            }
                            copied.put(name, file);
                        }
                        mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                                name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT));
                        if (mime == null) mime = "application/octet-stream";
                    } else if (explicit) {
                        missing++;
                        mime = "application/octet-stream";
                    }
                    if (repair && file == null) throw new ImportProblem("Could not restore an imported attachment");
                    rows.add(new MessageStore.Preview(rowKey, "import", chat,
                            item.sender, body, item.time, importedAt,
                            file == null ? null : file.getAbsolutePath(), mime, "import"));
                }
            }
            if (repair && rows.size() != damaged.size()) throw new ImportProblem("Could not match the original import");
            store.saveImported(rows, repair);
            saved = true;
            return new Result(repair ? 0 : rows.size(), missing, repair ? rows.size() : 0);
        } finally {
            archive.delete();
            if (!saved) {
                for (File file : created) file.delete();
            }
        }
    }

    private static Map<String, ZipEntry> entries(ZipFile zip) throws IOException {
        if (zip.size() > MAX_ENTRIES) throw new ImportProblem("Too many ZIP entries");
        Map<String, ZipEntry> files = new HashMap<>();
        long total = 0;
        for (Enumeration<? extends ZipEntry> entries = zip.entries(); entries.hasMoreElements();) {
            ZipEntry entry = entries.nextElement();
            String path = entry.getName();
            if (path.startsWith("/") || path.contains("\\") || path.indexOf(':') >= 0
                    || ("/" + path + "/").contains("/../")) {
                throw new ImportProblem("ZIP contains an unsafe path");
            }
            long size = entry.getSize();
            if (size < 0 || size > FILE_LIMIT || (total += size) > TOTAL_LIMIT) {
                throw new ImportProblem("ZIP exceeds import limits");
            }
            if (entry.isDirectory() || path.startsWith("__MACOSX/")) continue;
            String name = path.substring(path.lastIndexOf('/') + 1);
            if (files.put(name, entry) != null) throw new ImportProblem("ZIP contains duplicate filenames");
        }
        return files;
    }

    private static ZipEntry transcript(Map<String, ZipEntry> files) throws IOException {
        ZipEntry preferred = null;
        ZipEntry onlyText = null;
        int textFiles = 0;
        for (Map.Entry<String, ZipEntry> file : files.entrySet()) {
            String name = file.getKey().toLowerCase(Locale.ROOT);
            if (!name.endsWith(".txt")) continue;
            textFiles++;
            onlyText = file.getValue();
            if (name.equals("_chat.txt") || name.startsWith("whatsapp chat")) {
                if (preferred != null) throw new ImportProblem("ZIP contains multiple chat transcripts");
                preferred = file.getValue();
            }
        }
        if (preferred != null) return preferred;
        if (textFiles == 1) return onlyText;
        throw new ImportProblem(textFiles == 0 ? "ZIP has no chat transcript"
                : "Could not identify a single chat transcript");
    }

    private static String readText(ZipFile zip, ZipEntry entry) throws IOException {
        if (entry.getSize() > TEXT_LIMIT) throw new ImportProblem("Chat transcript exceeds import limit");
        ByteArrayOutputStream text = new ByteArrayOutputStream((int) entry.getSize());
        copyEntry(zip, entry, text, TEXT_LIMIT);
        return text.toString("UTF-8");
    }

    private static void copyEntry(ZipFile zip, ZipEntry entry, OutputStream output, int limit)
            throws IOException {
        try (CheckedInputStream input = new CheckedInputStream(zip.getInputStream(entry), new CRC32())) {
            int expected = (int) entry.getSize();
            if (copy(input, output, Math.min(limit, expected)) != expected
                    || input.getChecksum().getValue() != entry.getCrc()) {
                throw new ImportProblem("ZIP contains a damaged file");
            }
        }
    }

    static final class SizeLimitExceeded extends IOException {
        SizeLimitExceeded() {
            super("File exceeds size limit");
        }
    }

    static int copy(InputStream input, OutputStream output, int limit) throws IOException {
        return copy(input, output, limit, () -> true);
    }

    static int copy(InputStream input, OutputStream output, int limit,
                    BooleanSupplier current) throws IOException {
        byte[] buffer = new byte[8192];
        int total = 0;
        for (int count; current.getAsBoolean() && (count = input.read(buffer)) != -1;) {
            total += count;
            if (total > limit) throw new SizeLimitExceeded();
            output.write(buffer, 0, count);
        }
        return total;
    }

    static List<Parsed> parse(String content, boolean monthFirst) throws IOException {
        List<Parsed> rows = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new StringReader(content))) {
            // Choose one ordering for the entire chat, using the phone locale for ambiguous dates.
            boolean dateOrderKnown = false;
            Parsed current = null;
            for (String line; (line = reader.readLine()) != null;) {
                Matcher match = header(line);
                if (match != null) {
                    int first = Integer.parseInt(match.group(1));
                    int second = Integer.parseInt(match.group(2));
                    if (!dateOrderKnown && match.group(1).length() < 4 && (first > 12) != (second > 12)) {
                        monthFirst = second > 12;
                        dateOrderKnown = true;
                    }
                    String body = match.group(8);
                    int colon = body.indexOf(": ");
                    current = new Parsed(match, colon > 0 ? body.substring(0, colon) : "WhatsApp",
                            colon > 0 ? body.substring(colon + 2) : body);
                    rows.add(current);
                    if (rows.size() > MAX_MESSAGES) throw new ImportProblem("Too many chat messages");
                } else if (current != null) {
                    if (current.body.length() + line.length() + 1 > MAX_BODY) {
                        throw new ImportProblem("Chat message exceeds size limit");
                    }
                    current.body.append('\n').append(line);
                }
            }
            for (Parsed row : rows) row.resolveDate(monthFirst);
        }
        return rows;
    }

    private static Matcher header(String line) {
        String normalized = normalize(line);
        Matcher android = ANDROID.matcher(normalized);
        if (android.matches()) return android;
        Matcher bracket = BRACKETED.matcher(normalized);
        return bracket.matches() ? bracket : null;
    }

    private static String clean(String value) {
        return value.replace("\uFEFF", "").replace("\u200E", "").replace("\u200F", "")
                .replace("\u061C", "");
    }

    private static String normalize(String value) {
        return clean(value).replace('\u202F', ' ').replace('\u00A0', ' ');
    }

    private static String displayName(Context context, Uri uri) {
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.trim().isEmpty()) {
                    int dot = name.lastIndexOf('.');
                    return dot > 0 ? name.substring(0, dot) : name;
                }
            }
        } catch (RuntimeException ignored) {}
        return "Imported WhatsApp chat";
    }

    static final class Parsed {
        private final String a, b, c;
        private final int hour, minute, second;
        final String sender;
        final StringBuilder body;
        long time;

        Parsed(Matcher match, String sender, String body) throws IOException {
            if (body.length() > MAX_BODY) throw new ImportProblem("Chat message exceeds size limit");
            a = match.group(1);
            b = match.group(2);
            c = match.group(3);
            int clockHour = Integer.parseInt(match.group(4));
            String half = match.group(7);
            if (half != null && (clockHour < 1 || clockHour > 12)) {
                throw new ImportProblem("Invalid time in chat transcript");
            }
            hour = half == null ? clockHour : clockHour % 12 + ("PM".equalsIgnoreCase(half) ? 12 : 0);
            minute = Integer.parseInt(match.group(5));
            second = match.group(6) == null ? 0 : Integer.parseInt(match.group(6));
            this.sender = sender;
            this.body = new StringBuilder(body);
        }

        void resolveDate(boolean monthFirst) throws IOException {
            boolean yearFirst = a.length() == 4;
            String yearText = yearFirst ? a : c;
            int year = Integer.parseInt(yearText) + (yearText.length() == 2 ? 2000 : 0);
            int month = Integer.parseInt(yearFirst || !monthFirst ? b : a);
            int day = Integer.parseInt(yearFirst ? c : monthFirst ? b : a);
            try {
                time = LocalDateTime.of(year, month, day, hour, minute, second)
                        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            } catch (DateTimeException failure) {
                throw new ImportProblem("Invalid date or time in chat transcript", failure);
            }
        }
    }
}
