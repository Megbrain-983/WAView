package dev.waview.app;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Random;

public final class BackupChecks {
    public static void main(String[] args) throws Exception {
        byte[] payload = new byte[150_000];
        new Random(42).nextBytes(payload);
        char[] password = "synthetic test passphrase".toCharArray();
        byte[] backup = encrypt(payload, password);
        require(Arrays.equals(payload, decrypt(backup, password, payload.length)), "Round trip changed bytes");
        require(!Arrays.equals(backup, encrypt(payload, password)), "Backups reused randomness");
        reject(backup, "different fixture password".toCharArray(), payload.length, "wrong password");
        byte[] damaged = backup.clone();
        damaged[70_000] ^= 1;
        reject(damaged, password, payload.length, "tampered chunk");
        damaged = backup.clone();
        damaged[12] ^= 1;
        reject(damaged, password, payload.length, "tampered header");
        reject(Arrays.copyOf(backup, backup.length - 20), password, payload.length, "missing end record");
        reject(Arrays.copyOf(backup, backup.length + 1), password, payload.length, "trailing data");
        reject(backup, password, payload.length - 1, "size limit");
        try {
            BackupCipher.decrypt(new ByteArrayInputStream(backup), new OutputStream() {
                @Override public void write(int value) throws IOException {
                    throw new IOException("Synthetic storage failure");
                }
            }, password, payload.length);
            throw new AssertionError("Failed staging write was accepted");
        } catch (IOException expected) {
            require("Synthetic storage failure".equals(expected.getMessage()), "Wrong staging error");
        }
        Arrays.fill(password, '\0');
        System.out.println("Backup encryption passed: round trip, wrong passphrase, tamper, truncation and staging failure");
    }

    private static byte[] encrypt(byte[] payload, char[] password) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (BackupCipher.Writer writer = new BackupCipher.Writer(output, password)) {
            writer.write(payload);
            writer.finish();
        }
        return output.toByteArray();
    }

    private static byte[] decrypt(byte[] backup, char[] password, long limit) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        BackupCipher.decrypt(new ByteArrayInputStream(backup), output, password, limit);
        return output.toByteArray();
    }

    private static void reject(byte[] backup, char[] password, long limit, String scenario) throws Exception {
        try {
            decrypt(backup, password, limit);
            throw new AssertionError("Accepted " + scenario);
        } catch (IOException | GeneralSecurityException expected) {}
    }

    private static void require(boolean valid, String label) {
        if (!valid) throw new AssertionError(label);
    }
}
