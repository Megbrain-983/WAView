package dev.waview.app;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.function.BooleanSupplier;

final class MediaFiles {
    enum State { NONE, UNAVAILABLE, MISSING, INCOMPLETE, SAVED }

    static final Pattern MEDIA = Pattern.compile("(?:media|notification)--?[0-9]+\\.bin");
    static final Pattern ARCHIVE = Pattern.compile("(?:[a-f0-9]{64}|backup--?[0-9]+)\\.bin");
    static final Pattern IMPORT_TEMP = Pattern.compile("chat--?[0-9]+\\.zip");
    static final Pattern BACKUP_TEMP = Pattern.compile("backup-restore--?[0-9]+\\.part");

    private static final Pattern NOTIFICATION_STAGING = Pattern.compile("notification--?[0-9]+\\.bin");
    private static final Pattern ARCHIVE_STAGING = Pattern.compile("archive--?[0-9]+\\.part");

    private MediaFiles() {}

    // Serialize creation with Clear. Both workers open these files without CREATE.
    static synchronized File stage(File directory, String prefix, String suffix, BooleanSupplier current)
            throws IOException {
        return current.getAsBoolean() ? File.createTempFile(prefix, suffix, directory) : null;
    }

    static synchronized boolean clearStaging(File cache) throws IOException {
        Set<File> none = java.util.Collections.emptySet();
        return removeOrphans(new File(cache, "notification-media"), NOTIFICATION_STAGING, none)
                & removeOrphans(new File(cache, "media-archive"), ARCHIVE_STAGING, none)
                & removeOrphans(cache, IMPORT_TEMP, none)
                & removeOrphans(cache, BACKUP_TEMP, none);
    }

    static State state(String path, String mime) {
        if (path == null) return mime == null ? State.NONE : State.UNAVAILABLE;
        File file = new File(path);
        if (!file.isFile()) return State.MISSING;
        return file.length() == 0 ? State.INCOMPLETE : State.SAVED;
    }

    static String unavailableLabel(State state) {
        switch (state) {
            case MISSING: return "Saved attachment is missing";
            case INCOMPLETE: return "Saved attachment is incomplete";
            default: return "Attachment unavailable";
        }
    }

    static boolean removeOrphans(File directory, Pattern names, Set<File> referenced) throws IOException {
        if (!directory.exists()) return true;
        if (Files.isSymbolicLink(directory.toPath())) return false;
        File[] files = directory.listFiles();
        if (files == null) return false;
        boolean complete = true;
        for (File file : files) {
            if (names.matcher(file.getName()).matches() && file.isFile()
                    && !Files.isSymbolicLink(file.toPath()) && !referenced.contains(file.getCanonicalFile())) {
                complete &= file.delete() || !file.exists();
            }
        }
        return complete;
    }

    static File ownedAttachment(File root, String path) throws IOException {
        if (path == null || path.isEmpty()) return null;
        File file = new File(path).getCanonicalFile();
        File parent = file.getParentFile();
        File base = root.getCanonicalFile();
        return new File(base, "media").equals(parent) || new File(base, "archive").equals(parent)
                ? file : null;
    }
}
