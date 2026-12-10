package dev.waview.app;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.GeneralSecurityException;
import java.util.Arrays;

final class BackupSettings {
    private final MainActivity activity;

    BackupSettings(MainActivity activity) {
        this.activity = activity;
    }

    void show(Uri document, boolean restore) {
        CalmUi ui = new CalmUi(activity);
        LinearLayout fields = ui.column();
        ui.pad(fields, 24, 8, 24, 12);
        EditText password = passwordField("Passphrase");
        fields.addView(password);
        EditText repeat = passwordField("Repeat passphrase");
        if (!restore) fields.addView(repeat);
        boolean[] submitted = {false};
        String detail = restore
                ? "WAView can restore into empty history. Use the passphrase from when you created the backup."
                : "Use 12 characters or more. Keep the passphrase somewhere safe so you can restore this backup.";
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(restore ? "Restore encrypted backup" : "Create encrypted backup")
                .setMessage(detail)
                .setView(fields)
                .setNegativeButton("Cancel", null)
                .setPositiveButton(restore ? "Restore" : "Create backup", null)
                .create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnDismissListener(ignored -> {
            password.getText().clear();
            repeat.getText().clear();
            if (!restore && !submitted[0]) {
                CaptureService.STORAGE.execute(() -> discardDocument(document));
            }
        });
        dialog.show();
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(button -> {
            if (password.length() < (restore ? 1 : 12)) {
                password.setError(restore ? "Enter the backup passphrase" : "Use at least 12 characters");
                return;
            }
            if (!restore && !TextUtils.equals(password.getText(), repeat.getText())) {
                repeat.setError("Passphrases do not match");
                return;
            }
            char[] secret = new char[password.length()];
            TextUtils.getChars(password.getText(), 0, secret.length, secret, 0);
            submitted[0] = true;
            dialog.dismiss();
            Toast.makeText(activity, restore ? "Checking encrypted backup…" : "Creating encrypted backup…",
                    Toast.LENGTH_SHORT).show();
            CaptureService.STORAGE.execute(() -> process(document, restore, secret));
        });
    }

    private EditText passwordField(String hint) {
        EditText field = new EditText(activity);
        field.setSingleLine(true);
        field.setHint(hint);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(1024)});
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        field.setSaveEnabled(false);
        return field;
    }

    private void process(Uri document, boolean restore, char[] secret) {
        String result;
        try {
            int rows;
            if (restore) {
                InputStream source = activity.getContentResolver().openInputStream(document);
                if (source == null) throw new IOException("Document unavailable");
                rows = EncryptedBackup.restore(activity, source, secret);
                activity.sendBroadcast(new Intent(CaptureService.CHANGED).setPackage(activity.getPackageName()));
            } else {
                try (OutputStream output = activity.getContentResolver().openOutputStream(document, "wt")) {
                    if (output == null) throw new IOException("Document unavailable");
                    rows = EncryptedBackup.write(activity, output, secret);
                }
            }
            result = restore ? "Restored " + rows + (rows == 1 ? " saved item" : " saved items")
                    : "Encrypted backup saved";
        } catch (EncryptedBackup.RequiresEmptyStore failure) {
            result = "Restore requires empty WAView history";
        } catch (GeneralSecurityException failure) {
            result = restore ? "The passphrase is incorrect or the backup is damaged" : "Could not encrypt backup";
            if (!restore) discardDocument(document);
        } catch (IOException | RuntimeException failure) {
            result = restore ? "Could not restore. Check the backup file and free storage."
                    : "Could not save the encrypted backup. Check free storage.";
            if (!restore) discardDocument(document);
        } finally {
            Arrays.fill(secret, '\0');
        }
        String message = result;
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
            activity.refreshSetupStatus();
        });
    }

    private void discardDocument(Uri document) {
        try {
            DocumentsContract.deleteDocument(activity.getContentResolver(), document);
        } catch (IOException | RuntimeException ignored) {
            // Some providers do not support deleting a newly created document.
        }
    }
}
