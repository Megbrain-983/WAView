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

public final class ProbeProvider extends ContentProvider {
    static final byte[] SAMPLE = {1, 2, 3, 4};
    static volatile boolean expired;

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode)
            throws FileNotFoundException {
        String fixture = uri.getLastPathSegment();
        if ("denied".equals(fixture)) throw new SecurityException("Synthetic denial");
        if ("missing".equals(fixture) || ("temporary".equals(fixture) && expired)) {
            throw new FileNotFoundException("Synthetic unavailable attachment");
        }
        File file = null;
        try {
            file = File.createTempFile("fixture-", ".bin", getContext().getCacheDir());
            if (!"empty".equals(fixture)) Files.write(file.toPath(), SAMPLE);
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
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
