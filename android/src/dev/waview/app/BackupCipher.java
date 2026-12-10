package dev.waview.app;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

final class BackupCipher {
    static final long MAX_PAYLOAD = 2L * 1024 * 1024 * 1024;
    private static final int CHUNK = 64 * 1024;
    private static final int TAG = 16;
    private static final int SALT = 16;
    private static final int NONCE_PREFIX = 8;
    private static final int ROUNDS = 600_000;
    private static final byte[] MAGIC = "WAVIEWB1".getBytes(StandardCharsets.US_ASCII);
    private static final int HEADER = MAGIC.length + SALT + NONCE_PREFIX;

    private BackupCipher() {}

    private static SecretKeySpec derive(char[] password, byte[] header) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, Arrays.copyOfRange(header, MAGIC.length,
                MAGIC.length + SALT), ROUNDS, 256);
        try {
            byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            try {
                return new SecretKeySpec(key, "AES");
            } finally {
                Arrays.fill(key, (byte) 0);
            }
        } finally {
            spec.clearPassword();
        }
    }

    // The versioned header, chunk number and plaintext size are authenticated for every record.
    private static void start(Cipher cipher, int mode, SecretKeySpec key, byte[] header,
                              int number, int size) throws GeneralSecurityException {
        byte[] nonce = ByteBuffer.allocate(12).put(header, MAGIC.length + SALT, NONCE_PREFIX)
                .putInt(number).array();
        cipher.init(mode, key, new GCMParameterSpec(TAG * 8, nonce));
        cipher.updateAAD(header);
        cipher.updateAAD(ByteBuffer.allocate(8).putInt(number).putInt(size).array());
    }

    static final class Writer extends OutputStream {
        private final DataOutputStream destination;
        private final Cipher cipher;
        private final SecretKeySpec key;
        private final byte[] header = new byte[HEADER];
        private final byte[] buffer = new byte[CHUNK];
        private int used, sequence;
        private long total;
        private boolean finished;

        Writer(OutputStream output, char[] password) throws IOException, GeneralSecurityException {
            destination = new DataOutputStream(output);
            new SecureRandom().nextBytes(header);
            System.arraycopy(MAGIC, 0, header, 0, MAGIC.length);
            key = derive(password, header);
            cipher = Cipher.getInstance("AES/GCM/NoPadding");
            destination.write(header);
        }

        @Override public void write(int value) throws IOException {
            requireOpen();
            buffer[used++] = (byte) value;
            if (used == CHUNK) flushChunk();
        }

        @Override public void write(byte[] bytes, int offset, int length) throws IOException {
            requireOpen();
            if (offset < 0 || length < 0 || offset > bytes.length - length) {
                throw new IndexOutOfBoundsException();
            }
            while (length > 0) {
                int count = Math.min(length, CHUNK - used);
                System.arraycopy(bytes, offset, buffer, used, count);
                used += count;
                offset += count;
                length -= count;
                if (used == CHUNK) flushChunk();
            }
        }

        private void requireOpen() throws IOException {
            if (finished) throw new IOException("Backup stream is closed");
        }

        private void flushChunk() throws IOException {
            int count = used;
            used = 0;
            try {
                record(count);
            } catch (IOException failure) {
                finished = true;
                throw failure;
            }
        }

        private void record(int count) throws IOException {
            total += count;
            if (total > MAX_PAYLOAD) throw new IOException("Backup exceeds the size limit");
            try {
                start(cipher, Cipher.ENCRYPT_MODE, key, header, sequence++, count);
                byte[] encrypted = cipher.doFinal(buffer, 0, count);
                destination.writeInt(count);
                destination.write(encrypted);
            } catch (GeneralSecurityException failure) {
                throw new IOException("Backup encryption failed", failure);
            }
        }

        void finish() throws IOException {
            requireOpen();
            finished = true;
            if (used != 0) record(used);
            record(0);
            destination.flush();
        }

        @Override public void close() {
            finished = true;
            Arrays.fill(buffer, (byte) 0);
        }
    }

    // Plaintext goes only to private staging. No restore is attempted until the final record verifies.
    static void decrypt(InputStream source, OutputStream staged, char[] password, long limit)
            throws IOException, GeneralSecurityException {
        DataInputStream input = new DataInputStream(source);
        byte[] header = new byte[HEADER];
        input.readFully(header);
        if (!Arrays.equals(MAGIC, Arrays.copyOf(header, MAGIC.length))) {
            throw new IOException("Unrecognized backup format");
        }
        SecretKeySpec key = derive(password, header);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        long total = 0;
        for (int sequence = 0; ; sequence++) {
            int length = input.readInt();
            if (length < 0 || length > CHUNK || total + length > limit || total + length > MAX_PAYLOAD
                    || sequence > MAX_PAYLOAD / CHUNK + 1) {
                throw new IOException("Invalid backup record length");
            }
            byte[] encrypted = new byte[length + TAG];
            input.readFully(encrypted);
            start(cipher, Cipher.DECRYPT_MODE, key, header, sequence, length);
            byte[] plain = cipher.doFinal(encrypted);
            if (length == 0) {
                if (input.read() != -1) throw new IOException("Unexpected data after backup");
                return;
            }
            try {
                staged.write(plain);
            } finally {
                Arrays.fill(plain, (byte) 0);
            }
            total += length;
        }
    }
}
