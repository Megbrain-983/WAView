package dev.waview.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;

public final class ProbeProvider extends ContentProvider {
    static final byte[] SAMPLE = {1, 2, 3, 4};
    private static final byte[] BENCHMARK_SAMPLE = new byte[256 * 1024];
    static volatile boolean expired;
    static volatile CountDownLatch reads;

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode)
            throws FileNotFoundException {
        String fixture = uri.getLastPathSegment();
        if ("swipe-export.bin".equals(fixture)) {
            return ParcelFileDescriptor.open(new File(getContext().getCacheDir(), fixture),
                    ParcelFileDescriptor.parseMode(mode));
        }
        if ("import.zip".equals(fixture)) {
            return ParcelFileDescriptor.open(new File(getContext().getCacheDir(), fixture),
                    ParcelFileDescriptor.MODE_READ_ONLY);
        }
        if ("denied".equals(fixture)) throw new SecurityException("Synthetic denial");
        if ("missing".equals(fixture) || ("temporary".equals(fixture) && expired)) {
            throw new FileNotFoundException("Synthetic unavailable attachment");
        }
        File file = null;
        try {
            file = File.createTempFile("fixture-", ".bin", getContext().getCacheDir());
            if (!"empty".equals(fixture)) Files.write(file.toPath(), "benchmark".equals(fixture) ? BENCHMARK_SAMPLE : SAMPLE);
            ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
            CountDownLatch currentReads = reads;
            if (currentReads != null) currentReads.countDown();
            return descriptor;
        } catch (IOException failure) {
            throw new FileNotFoundException("Could not prepare synthetic attachment");
        } finally {
            if (file != null) file.delete();
        }
    }

    @Override public String getType(Uri uri) { return "application/octet-stream"; }
    @Override public Cursor query(Uri uri, String[] fields, String where, String[] args, String order) {
        throw new UnsupportedOperationException();
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String where, String[] args) {
        throw new UnsupportedOperationException();
    }
    @Override public int delete(Uri uri, String where, String[] args) { throw new UnsupportedOperationException(); }
}
