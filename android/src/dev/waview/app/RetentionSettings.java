package dev.waview.app;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.text.format.Formatter;
import android.widget.Toast;

import java.io.IOException;
import java.text.DateFormat;
import java.util.Date;

final class RetentionSettings {
    private final MainActivity activity;

    RetentionSettings(MainActivity activity) {
        this.activity = activity;
    }

    void show() {
        int[] choices = StorageRetention.DAYS;
        String[] labels = new String[choices.length];
        int selected = 0;
        int current = StorageRetention.days(activity);
        for (int i = 0; i < choices.length; i++) {
            labels[i] = StorageRetention.label(choices[i]);
            if (choices[i] == current) selected = i;
        }
        activity.showPrivateDialog(new AlertDialog.Builder(activity)
                .setTitle("Storage retention")
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    dialog.dismiss();
                    int days = choices[which];
                    if (days == 0) apply(days, 0);
                    else preview(days);
                })
                .setNegativeButton("Cancel", null)
                .create());
    }

    private void preview(int days) {
        long cutoff = StorageRetention.cutoff(days, System.currentTimeMillis());
        AlertDialog dialog = activity.showPrivateDialog(new AlertDialog.Builder(activity)
                .setTitle(StorageRetention.label(days))
                .setMessage("Checking saved data…")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Enable and clean up", (view, which) -> apply(days, cutoff))
                .create());
        if (!dialog.isShowing()) return;
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setEnabled(false);
        CaptureService.STORAGE.execute(() -> {
            try {
                MessageStore.RetentionPreview result = MessageStore.get(activity).previewRetention(cutoff);
                activity.runOnUiThread(() -> {
                    if (activity.isDestroyed() || !dialog.isShowing()) return;
                    String date = DateFormat.getDateTimeInstance().format(new Date(cutoff));
                    dialog.setMessage("WAView will remove items saved before " + date
                            + " now, then clean up older items each day.\n\n"
                            + count(result.previews, "saved preview", "saved previews") + "\n"
                            + count(result.archiveEntries, "archive entry", "archive entries") + "\n"
                            + count(result.files, "attachment file", "attachment files") + " · "
                            + Formatter.formatShortFileSize(activity, result.attachmentBytes)
                            + "\n\nFiles still used by newer saved items are kept.");
                    dialog.getButton(DialogInterface.BUTTON_POSITIVE).setEnabled(true);
                });
            } catch (IOException | RuntimeException failure) {
                activity.runOnUiThread(() -> {
                    if (!activity.isDestroyed() && dialog.isShowing()) {
                        dialog.setMessage("Could not check saved data. Close this dialog and try again.");
                    }
                });
            }
        });
    }

    private void apply(int days, long cutoff) {
        CaptureService.STORAGE.execute(() -> {
            try {
                StorageRetention.setPolicy(activity, days);
            } catch (IOException | RuntimeException failure) {
                finish("Could not save the retention policy");
                return;
            }
            StorageRetention.ensureJob(activity);
            if (days == 0) {
                finish("Storage retention set to Keep forever");
                return;
            }
            try {
                MessageStore.RetentionPreview removed =
                        StorageRetention.prune(activity, cutoff, System.currentTimeMillis());
                finish("Retention enabled · " + count(removed.previews + removed.archiveEntries,
                        "item removed", "items removed"));
            } catch (IOException | RuntimeException failure) {
                finish("Retention enabled. WAView will retry incomplete cleanup.");
            }
        });
    }

    private void finish(String message) {
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            if (activity.hasContentAccess()) Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
            activity.refreshSetupStatus();
        });
    }

    private static String count(long value, String singular, String plural) {
        return value + " " + (value == 1 ? singular : plural);
    }
}
