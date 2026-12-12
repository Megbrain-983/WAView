package dev.waview.app;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static dev.waview.app.MediaDiagnostics.Outcome.*;
import static dev.waview.app.MediaDiagnostics.Source.ARCHIVE;

final class MediaArchive {
    static final int FILE_LIMIT = 100 * 1024 * 1024;
    static final long QUOTA = 1024L * 1024 * 1024;
    static final int JOB_ID = 340;
    static final String SOURCE = "archive";
    private static final int READ = Intent.FLAG_GRANT_READ_URI_PERMISSION;
    private static final String[] COLUMNS = {
        Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS
    };
    private static final ScheduledThreadPoolExecutor WORKER = new ScheduledThreadPoolExecutor(1);
    private static final List<Runnable> completions = new ArrayList<>();
    private static ScheduledFuture<?> pending;
    private static boolean independentRequest;
    private static BooleanSupplier pendingJob;
    private static long requestId;

    static {
        WORKER.setRemoveOnCancelPolicy(true);
    }

    private MediaArchive() {}

    static SharedPreferences settings(Context context) {
        return context.getSharedPreferences("media_archive", Context.MODE_PRIVATE);
    }

    static boolean configured(Context context) {
        return settings(context).contains("tree");
    }

    // Configuration and final file/database writes share the history executor with Clear.
    static void enable(Context context, Uri tree) {
        context.getContentResolver().takePersistableUriPermission(tree, READ);
        SharedPreferences preferences = settings(context);
        String old = preferences.getString("tree", null);
        boolean sameFolder = tree.toString().equals(old);
        SharedPreferences.Editor change = preferences.edit();
        if (!sameFolder) change.clear();
        if (sameFolder && !preferences.getBoolean("all_attachment_types", false)) {
            change.putBoolean("ready", false).putBoolean("keep_baseline", true);
        }
        change.putBoolean("all_attachment_types", true)
                .putString("tree", tree.toString()).remove("issue").remove("access_lost")
                .putString("session", UUID.randomUUID().toString()).commit();
        if (old != null && !old.equals(tree.toString())) release(context, Uri.parse(old));
        ensureJob(context);
        if (!CapturePrivacy.paused(context)) request(context, 0, null);
        UiUpdates.changed();
    }

    static void disable(Context context) {
        SharedPreferences preferences = settings(context);
        String old = preferences.getString("tree", null);
        preferences.edit().clear().commit();
        context.getSystemService(JobScheduler.class).cancel(JOB_ID);
        if (old != null) release(context, Uri.parse(old));
        MessageStore.get(context).replaceArchiveBaseline(java.util.Collections.emptySet());
        UiUpdates.changed();
    }

    private static void release(Context context, Uri uri) {
        try {
            context.getContentResolver().releasePersistableUriPermission(uri, READ);
        } catch (SecurityException ignored) {
            // The user may already have revoked it.
        }
    }

    static void ensureJob(Context context) {
        if (!configured(context)) return;
        JobScheduler jobs = context.getSystemService(JobScheduler.class);
        if (jobs.getPendingJob(JOB_ID) != null) return;
        JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(context, ArchiveJob.class))
                .setPeriodic(JobInfo.getMinPeriodMillis())
                .setPersisted(true)
                .build();
        boolean scheduled;
        try {
            scheduled = jobs.schedule(job) == JobScheduler.RESULT_SUCCESS;
        } catch (RuntimeException failure) {
            scheduled = false;
        }
        settings(context).edit().putBoolean("job_failed", !scheduled).apply();
    }

    static synchronized void request(Context context, long delayMillis, Runnable completion) {
        independentRequest = true;
        schedule(context, delayMillis, completion);
    }

    static synchronized void requestJob(Context context, BooleanSupplier active, Runnable completion) {
        pendingJob = active;
        schedule(context, 0, completion);
    }

    private static void schedule(Context context, long delayMillis, Runnable completion) {
        Context app = context.getApplicationContext();
        if (completion != null) completions.add(completion);
        if (pending != null && pending.getDelay(TimeUnit.MILLISECONDS) <= delayMillis) return;
        if (pending != null) pending.cancel(false);
        long id = ++requestId;
        long queuedAt = MediaDiagnostics.now();
        pending = WORKER.schedule(() -> runPending(app, id, queuedAt), delayMillis, TimeUnit.MILLISECONDS);
    }

    private static void runPending(Context context, long id, long queuedAt) {
        List<Runnable> callbacks;
        boolean independent;
        BooleanSupplier job;
        synchronized (MediaArchive.class) {
            if (id != requestId) return;
            pending = null;
            callbacks = new ArrayList<>(completions);
            completions.clear();
            independent = independentRequest;
            independentRequest = false;
            job = pendingJob;
            pendingJob = null;
        }
        try {
            scan(context, queuedAt, MediaDiagnostics.now(),
                    () -> independent || (job != null && job.getAsBoolean()));
        } finally {
            for (Runnable callback : callbacks) callback.run();
        }
    }

    private static void scan(Context context, long queuedAt, long startedAt, BooleanSupplier requested) {
        BooleanSupplier permit = CapturePrivacy.permit(context);
        if (!permit.getAsBoolean()) return;
        SharedPreferences preferences = settings(context);
        String treeString = preferences.getString("tree", null);
        if (treeString == null) return;
        String session = preferences.getString("session", "");
        Uri tree = Uri.parse(treeString);
        BooleanSupplier current = () -> permit.getAsBoolean() && requested.getAsBoolean() && current(context, session);
        boolean baseline = !preferences.getBoolean("ready", false);
        try {
            if (!current.getAsBoolean()) return;
            ContentResolver resolver = context.getContentResolver();
            if (!hasReadGrant(resolver, tree)) throw new SecurityException();
            CaptureService.STORAGE.submit(() -> MessageStore.get(context).recoverMedia(false)).get();
            if (!current.getAsBoolean()) return;
            boolean allTypes = preferences.getBoolean("all_attachment_types", false);
            List<Entry> entries = listMedia(resolver, tree, allTypes, current);
            if (!current.getAsBoolean()) return;
            if (baseline) {
                Set<String> keys = new HashSet<>();
                for (Entry entry : entries) keys.add(key(treeString, entry.id));
                boolean saved = CaptureService.STORAGE.submit(() -> {
                    if (!current.getAsBoolean() || !hasReadGrant(resolver, tree)) return false;
                    MessageStore store = MessageStore.get(context);
                    if (preferences.getBoolean("keep_baseline", false)) {
                        keys.addAll(store.archiveBaselineKeys());
                    }
                    store.replaceArchiveBaseline(keys);
                    preferences.edit().putBoolean("ready", true).remove("keep_baseline")
                            .remove("issue").remove("access_lost")
                            .putLong("last_check", System.currentTimeMillis()).commit();
                    UiUpdates.changed();
                    return true;
                }).get();
                if (!saved && current.getAsBoolean() && !hasReadGrant(resolver, tree)) {
                    throw new SecurityException();
                }
                MediaDiagnostics.report(ARCHIVE, saved ? BASELINE_READY : CANCELLED, queuedAt, startedAt);
                return;
            }
            archiveNewFiles(context, tree, entries, queuedAt, startedAt, current);
        } catch (WrongFolder failure) {
            MediaDiagnostics.report(ARCHIVE, WRONG_FOLDER, queuedAt, startedAt);
            CaptureService.STORAGE.execute(() -> {
                if (!current.getAsBoolean()) return;
                disable(context);
                preferences.edit().putString("issue", "Choose the Media folder containing WhatsApp’s attachment folders.").apply();
                UiUpdates.changed();
            });
        } catch (SecurityException failure) {
            MediaDiagnostics.report(ARCHIVE, ACCESS_DENIED, queuedAt, startedAt);
            status(context, current, "Folder access lost. Choose the folder again.", false, true);
        } catch (InterruptedException failure) {
            MediaDiagnostics.report(ARCHIVE, CANCELLED, queuedAt, startedAt);
            Thread.currentThread().interrupt();
        } catch (IOException | ExecutionException | RuntimeException failure) {
            MediaDiagnostics.report(ARCHIVE, IO_ERROR, queuedAt, startedAt);
            status(context, current, "Could not check the media folder. WAView will retry.", false, false);
        }
    }

    static boolean hasReadGrant(ContentResolver resolver, Uri tree) {
        return resolver.getPersistedUriPermissions().stream()
                .anyMatch(permission -> permission.isReadPermission() && tree.equals(permission.getUri()));
    }

    private static List<Entry> listMedia(ContentResolver resolver, Uri tree, boolean allTypes,
                                         BooleanSupplier current)
            throws IOException {
        String root = DocumentsContract.getTreeDocumentId(tree);
        Uri rootUri = DocumentsContract.buildDocumentUriUsingTree(tree, root);
        Entry folder = stat(resolver, rootUri);
        if (!folder.directory() || !"media".equalsIgnoreCase(folder.name)) throw new WrongFolder();
        List<Entry> files = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        boolean found = false;
        for (Entry entry : children(resolver, tree, root)) {
            if (!current.getAsBoolean()) return files;
            if (entry.directory() && mediaFolder(entry.name, allTypes)) {
                found = true;
                boolean newFolder = !mediaFolder(entry.name, false);
                listMedia(resolver, tree, entry.id, visited, files, 0, newFolder, current);
            }
        }
        if (!found) throw new WrongFolder();
        files.sort(Comparator.comparingLong((Entry entry) -> entry.modified).reversed());
        return files;
    }

    static boolean mediaFolder(String name, boolean allTypes) {
        String folder = name.toLowerCase(Locale.ROOT);
        if (!folder.startsWith("whatsapp ")) return false;
        String category = folder.substring("whatsapp ".length());
        if (category.startsWith("business ")) category = category.substring("business ".length());
        switch (category) {
            case "images":
            case "video":
                return true;
            case "documents":
            case "voice notes":
            case "audio":
            case "animated gifs":
            case "stickers":
                return allTypes;
            default:
                return false;
        }
    }

    private static void listMedia(ContentResolver resolver, Uri tree, String folder, Set<String> visited,
                                  List<Entry> files, int depth, boolean newFolder, BooleanSupplier current)
            throws IOException {
        if (!current.getAsBoolean() || depth > 12 || !visited.add(folder)) return;
        for (Entry entry : children(resolver, tree, folder)) {
            if (!current.getAsBoolean()) return;
            if (entry.name.startsWith(".") || (entry.flags & Document.FLAG_VIRTUAL_DOCUMENT) != 0) continue;
            if (entry.directory()) {
                if (!"sent".equalsIgnoreCase(entry.name)) {
                    listMedia(resolver, tree, entry.id, visited, files, depth + 1, newFolder, current);
                }
            } else if (isSupportedMedia(entry.mime, newFolder)) {
                files.add(entry);
            }
        }
    }

    static boolean isSupportedMedia(String mime, boolean newFolder) {
        return newFolder || (mime != null && (mime.startsWith("image/") || mime.startsWith("video/")));
    }

    private static String archiveMime(Entry entry) {
        if (entry.mime != null && !"application/octet-stream".equals(entry.mime)) return entry.mime;
        int dot = entry.name.lastIndexOf('.');
        if (dot < 0) return "application/octet-stream";
        String extension = entry.name.substring(dot + 1).toLowerCase(Locale.ROOT);
        if ("opus".equals(extension)) return "audio/ogg";
        String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
        return mime == null ? "application/octet-stream" : mime;
    }

    private static List<Entry> children(ContentResolver resolver, Uri tree, String folder) throws IOException {
        Uri uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder);
        List<Entry> results = new ArrayList<>();
        try (Cursor rows = resolver.query(uri, COLUMNS, null, null, null)) {
            if (rows == null) throw new IOException("Folder unavailable");
            while (rows.moveToNext()) {
                Entry entry = new Entry(rows);
                if (entry.id != null && entry.name != null) results.add(entry);
            }
        }
        return results;
    }

    private static Entry stat(ContentResolver resolver, Uri uri) throws IOException {
        try (Cursor rows = resolver.query(uri, COLUMNS, null, null, null)) {
            if (rows == null || !rows.moveToFirst()) throw new IOException("File unavailable");
            return new Entry(rows);
        }
    }

    private static void archiveNewFiles(Context context, Uri tree, List<Entry> files,
                                        long queuedAt, long startedAt, BooleanSupplier current)
            throws IOException, InterruptedException, ExecutionException {
        MessageStore store = MessageStore.get(context);
        Set<String> archived = store.archivedKeys();
        Set<String> known = store.archiveBaselineKeys();
        known.addAll(archived);
        long remaining = QUOTA - bytesUsed(store.archiveDir);
        int tooLarge = 0;
        int failed = 0;
        boolean quotaReached = false;
        File staging = new File(context.getCacheDir(), "media-archive");
        if (!staging.isDirectory() && !staging.mkdirs()) throw new IOException("Staging folder unavailable");
        File[] leftovers = staging.listFiles();
        if (leftovers != null) {
            for (File file : leftovers) file.delete();
        }
        ContentResolver resolver = context.getContentResolver();

        for (Entry file : files) {
            if (Thread.currentThread().isInterrupted() || !current.getAsBoolean()) {
                MediaDiagnostics.report(ARCHIVE, CANCELLED, queuedAt, startedAt);
                return;
            }
            String key = key(tree.toString(), file.id);
            if (known.contains(key)) continue;
            if (file.size > FILE_LIMIT) {
                MediaDiagnostics.report(ARCHIVE, SIZE_LIMIT, queuedAt, startedAt);
                tooLarge++;
                continue;
            }
            if (remaining <= 0 || file.size > remaining) {
                MediaDiagnostics.report(ARCHIVE, QUOTA_REACHED, queuedAt, startedAt);
                quotaReached = true;
                continue;
            }
            File staged = MediaFiles.stage(staging, "archive-", ".part", current);
            if (staged == null) return;
            try {
                Uri source = DocumentsContract.buildDocumentUriUsingTree(tree, file.id);
                long bytes;
                try (InputStream input = resolver.openInputStream(source);
                     OutputStream output = Files.newOutputStream(staged.toPath(), StandardOpenOption.WRITE)) {
                    if (input == null) throw new CopyRejected(NO_STREAM);
                    bytes = copyComplete(input, output, file.size, (int) Math.min(FILE_LIMIT, remaining),
                            current);
                }
                if (!current.getAsBoolean()) throw new CopyRejected(CANCELLED);
                Entry after = stat(resolver, source);
                verifyStable(file.size, file.modified, after.size, after.modified);
                if (!CaptureService.STORAGE.submit(
                        () -> commit(context, tree, key, file, staged, current)).get()) {
                    if (current.getAsBoolean() && !hasReadGrant(resolver, tree)) {
                        throw new SecurityException();
                    }
                    MediaDiagnostics.report(ARCHIVE, CANCELLED, queuedAt, startedAt);
                    return;
                }
                MediaDiagnostics.report(ARCHIVE, COPIED, queuedAt, startedAt);
                remaining -= bytes;
                known.add(key);
            } catch (ChatImport.SizeLimitExceeded failure) {
                if (remaining < FILE_LIMIT) {
                    quotaReached = true;
                    MediaDiagnostics.report(ARCHIVE, QUOTA_REACHED, queuedAt, startedAt);
                } else {
                    tooLarge++;
                    MediaDiagnostics.report(ARCHIVE, SIZE_LIMIT, queuedAt, startedAt);
                }
            } catch (SecurityException failure) {
                if (!hasReadGrant(context.getContentResolver(), tree)) throw failure;
                MediaDiagnostics.report(ARCHIVE, ACCESS_DENIED, queuedAt, startedAt);
                failed++;
            } catch (CopyRejected failure) {
                MediaDiagnostics.report(ARCHIVE, failure.outcome, queuedAt, startedAt);
                if (failure.outcome == CANCELLED) return;
                failed++;
            } catch (IOException failure) {
                MediaDiagnostics.report(ARCHIVE, IO_ERROR, queuedAt, startedAt);
                failed++;
            } finally {
                staged.delete();
            }
        }
        String issue = quotaReached ? "Archive storage limit reached. " : "";
        if (tooLarge > 0) issue += tooLarge + " files exceeded the 100 MiB limit. ";
        if (failed > 0) issue += failed + " files could not be copied and will be retried.";
        if (current.getAsBoolean()) status(context, current, issue.trim(), true, false);
    }

    static int copyComplete(InputStream input, OutputStream output, long expected, int limit)
            throws IOException {
        return copyComplete(input, output, expected, limit, () -> true);
    }

    static int copyComplete(InputStream input, OutputStream output, long expected, int limit,
                            BooleanSupplier current) throws IOException {
        int bytes = ChatImport.copy(input, output, limit, current);
        if (!current.getAsBoolean()) throw new CopyRejected(CANCELLED);
        if (bytes == 0) throw new CopyRejected(EMPTY);
        if (expected >= 0 && bytes != expected) throw new CopyRejected(CHANGED);
        return bytes;
    }

    static void verifyStable(long size, long modified, long afterSize, long afterModified)
            throws CopyRejected {
        if (afterSize != size || afterModified != modified) throw new CopyRejected(CHANGED);
    }

    static final class CopyRejected extends IOException {
        final MediaDiagnostics.Outcome outcome;

        CopyRejected(MediaDiagnostics.Outcome outcome) {
            this.outcome = outcome;
        }
    }

    private static boolean commit(Context context, Uri tree, String key, Entry entry, File staged,
                                  BooleanSupplier current) throws IOException {
        if (!current.getAsBoolean() || !hasReadGrant(context.getContentResolver(), tree)) return false;
        MessageStore store = MessageStore.get(context);
        if (store.isArchiveBaseline(key)) return false;
        File dir = store.archiveDir;
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Archive folder unavailable");
        File target = new File(dir, key.substring("archive:".length()) + ".bin");
        if (target.isFile() && target.length() > 0) throw new IOException("Archive file already exists");
        if (!staged.renameTo(target)) throw new IOException("Could not move archived file");
        if (!current.getAsBoolean() || !hasReadGrant(context.getContentResolver(), tree)) {
            target.delete();
            return false;
        }
        long now = System.currentTimeMillis();
        try {
            store.saveArchive(new MessageStore.Preview(key, SOURCE, "WhatsApp media archive",
                    "", entry.name, entry.modified > 0 ? entry.modified : now, now,
                    target.getAbsolutePath(), archiveMime(entry), SOURCE));
        } catch (RuntimeException failure) {
            target.delete();
            throw failure;
        }
        return true;
    }

    private static long bytesUsed(File directory) throws IOException {
        if (!directory.exists()) return 0;
        File[] files = directory.listFiles();
        if (files == null) throw new IOException("Archive folder unavailable");
        long total = 0;
        for (File file : files) {
            if (file.isFile()) total += file.length();
        }
        return total;
    }

    static String key(String tree, String id) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((tree + "\u0000" + id).getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder("archive:");
            for (byte number : digest) {
                result.append(Character.forDigit((number & 0xff) >>> 4, 16));
                result.append(Character.forDigit(number & 0xf, 16));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static boolean current(Context context, String session) {
        return session.equals(settings(context).getString("session", null));
    }

    private static void status(Context context, BooleanSupplier current, String issue,
                               boolean checked, boolean accessLost) {
        try {
            CaptureService.STORAGE.submit(() -> {
                if (!current.getAsBoolean()) return;
                SharedPreferences.Editor edit = settings(context).edit().putString("issue", issue)
                        .putBoolean("access_lost", accessLost);
                if (checked) edit.putLong("last_check", System.currentTimeMillis());
                edit.apply();
                UiUpdates.changed();
            }).get();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException failure) {
            CaptureService.diagnostic("could not update archive check status");
        }
    }

    private static final class WrongFolder extends IOException {}

    private static final class Entry {
        final String id, name, mime;
        final long size, modified;
        final int flags;

        Entry(Cursor row) {
            id = row.getString(0);
            name = row.getString(1);
            mime = row.getString(2);
            size = row.isNull(3) ? -1 : row.getLong(3);
            modified = row.getLong(4);
            flags = row.getInt(5);
        }

        boolean directory() {
            return Document.MIME_TYPE_DIR.equals(mime);
        }
    }
}
