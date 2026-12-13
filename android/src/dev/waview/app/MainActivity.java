package dev.waview.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.Date;

public final class MainActivity extends Activity {
    private static final int EXPORT = 1;
    private static final int IMPORT = 2;
    private static final int SAVE_MEDIA = 3;
    private static final int ARCHIVE_FOLDER = 4;
    private static final int BACKUP_CREATE = 5;
    private static final int BACKUP_RESTORE = 6;
    private static final int EXPORT_CONVERSATION = 7;
    private Dashboard dashboard;
    private boolean resumed;
    private String pendingMediaPath;
    private String[] pendingConversationExport;

    private final Runnable changed = () -> dashboard.refresh();

    @Override
    public void onCreate(Bundle savedInstanceState) {
        AppAppearance appearance = AppAppearance.selected(this);
        appearance.apply(this);
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            pendingMediaPath = savedInstanceState.getString("pending_media_path");
            pendingConversationExport = savedInstanceState.getStringArray("pending_conversation_export");
        }
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarContrastEnforced(false);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        CalmUi ui = new CalmUi(this);
        LinearLayout root = ui.column();
        View statusInset = ui.headerInset(root);
        root.setFocusableInTouchMode(true);
        root.setBackgroundColor(appearance.background);
        dashboard = new Dashboard(this, root, savedInstanceState);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsets.Type.ime());
            view.setPadding(safe.left, 0, safe.right, Math.max(safe.bottom, ime.bottom));
            ui.setInsetHeight(statusInset, safe.top);
            dashboard.setImeVisible(insets.isVisible(WindowInsets.Type.ime()));
            return insets;
        });
        setContentView(root);
        root.requestFocus();
        // The content view must exist before asking for its insets controller.
        root.post(() -> appearance.applySystemBars(root));
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, () -> {
                        if (!dashboard.goBack()) finish();
                    });
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        dashboard.save(state);
        state.putString("pending_media_path", pendingMediaPath);
        state.putStringArray("pending_conversation_export", pendingConversationExport);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        CaptureService.STORAGE.execute(() -> {
            MessageStore.get(this).recoverMedia(false);
            StorageRetention.ensureJob(this);
            StorageRetention.runIfDue(this, System.currentTimeMillis());
        });
        startDashboard();
        checkArchive();
    }

    @Override
    protected void onPause() {
        resumed = false;
        stopDashboard();
        super.onPause();
    }

    private void startDashboard() {
        UiUpdates.subscribe(changed);
        dashboard.start();
    }

    private void stopDashboard() {
        dashboard.stop();
        UiUpdates.unsubscribe(changed);
    }

    @Override
    public void onBackPressed() {
        if (!dashboard.goBack()) super.onBackPressed();
    }

    void notificationAccess() {
        new AlertDialog.Builder(this)
                .setTitle("Allow notification capture?")
                .setMessage("Android notification access can deliver notifications from other apps. "
                        + "WAView only reads message previews and available attachments from WhatsApp "
                        + "and WhatsApp Business. It saves chat and sender names, text, timestamps, "
                        + "and available copies privately on this device, even when WAView is closed. "
                        + "WAView does not upload this data. You can pause capture or revoke access under "
                        + "Settings → Privacy. Previously saved history stays available until you delete it.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Agree and open settings", (dialog, which) -> openNotificationSettings())
                .show();
    }

    private void openNotificationSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        } catch (android.content.ActivityNotFoundException | SecurityException failure) {
            toast("Open notification access manually in Android settings");
        }
    }

    void revokeNotificationAccess() {
        Intent detail = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                        new ComponentName(this, CaptureService.class).flattenToString());
        try {
            startActivity(detail);
        } catch (android.content.ActivityNotFoundException | SecurityException failure) {
            openNotificationSettings();
        }
    }

    void toggleCapturePause() {
        boolean pause = !CapturePrivacy.paused(this);
        CaptureService.STORAGE.execute(() -> {
            if (!CapturePrivacy.setPaused(this, pause)) {
                runOnUiThread(() -> toast("Could not save the capture setting"));
                return;
            }
            if (!pause) checkArchive();
        });
    }

    void showPrivacyInformation() {
        new AlertDialog.Builder(this)
                .setTitle("Privacy")
                .setMessage("WAView saves WhatsApp previews and copies on this device. "
                        + "Pause capture to stop automatic saving. Use Android settings to revoke "
                        + "notification access, or Media archive to revoke access to the chosen folder.\n\n"
                        + "Existing history stays available when capture is paused or access is revoked. "
                        + "Use Clear data to remove WAView's saved history and copies.")
                .setPositiveButton("Done", null)
                .show();
    }

    void chooseAppearance() {
        AppAppearance current = AppAppearance.selected(this);
        AppAppearance[] choices = AppAppearance.values();
        CharSequence[] labels = new CharSequence[choices.length];
        for (int index = 0; index < choices.length; index++) labels[index] = choices[index].label;
        new AlertDialog.Builder(this)
                .setTitle("Theme")
                .setSingleChoiceItems(labels, current.ordinal(), (dialog, index) -> {
                    dialog.dismiss();
                    if (choices[index] == current) return;
                    choices[index].save(this);
                    recreate();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    void updateCaptureStatus() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        boolean granted = manager.isNotificationListenerAccessGranted(
                new ComponentName(this, CaptureService.class));
        dashboard.setCapture(granted, CaptureService.connected);
    }

    void refreshDashboard() {
        CaptureService.STORAGE.execute(() -> MessageStore.get(this).recoverMedia(true));
        dashboard.refresh();
        checkArchive();
    }

    void refreshSetupStatus() {
        dashboard.refresh();
    }

    private void checkArchive() {
        if (!MediaArchive.configured(this) || CapturePrivacy.paused(this)) return;
        CaptureService.STORAGE.execute(() -> {
            if (CapturePrivacy.paused(this)) return;
            MediaArchive.ensureJob(this);
            MediaArchive.request(this, 0, null);
        });
    }

    String archiveSummary() {
        SharedPreferences settings = MediaArchive.settings(this);
        if (!MediaArchive.configured(this)) return "Archive off";
        if (CapturePrivacy.paused(this)) return "Archive paused";
        if (settings.getBoolean("access_lost", false)) return "Archive paused · folder access lost";
        return settings.getBoolean("ready", false) ? "Archive active" : "Preparing media archive";
    }

    void confirmClear() {
        new AlertDialog.Builder(this)
                .setTitle("Clear all saved previews?")
                .setMessage("This permanently removes WAView history and archived copies, "
                        + "and turns off the media archive.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear", (dialog, which) -> {
                    CaptureService.STORAGE.execute(() -> {
                        try {
                            CaptureService.clearSavedData(this);
                            runOnUiThread(() -> {
                                dashboard.cleared();
                            });
                        } catch (RuntimeException failure) {
                            runOnUiThread(() -> {
                                dashboard.cleared();
                                toast("Could not clear all saved data. Try Clear data again.");
                            });
                        }
                    });
                }).show();
    }

    void confirmDeleteConversation(String source, String app, String key, String fallback) {
        confirmDeletion("Delete saved conversation?",
                "This removes all saved previews in this conversation, including items hidden by search.",
                store -> store.deleteConversation(source, app, key, fallback));
    }

    void confirmDeletePreview(MessageStore.Preview preview, boolean attachmentOnly) {
        confirmDeletion(attachmentOnly ? "Delete saved attachment?" : "Delete saved preview?",
                attachmentOnly ? "This removes the attachment from your WAView archive and keeps any saved chat text."
                        : "This removes this saved preview and its attachment from WAView.",
                store -> store.deletePreview(preview, attachmentOnly));
    }

    private interface Deletion {
        boolean run(MessageStore store) throws IOException;
    }

    private void confirmDeletion(String title, String detail, Deletion deletion) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(detail + " WhatsApp messages and exported copies stay as they are.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (dialog, which) -> CaptureService.STORAGE.execute(() -> {
                    String result;
                    try {
                        result = deletion.run(MessageStore.get(this)) ? "Deleted from WAView" : "Already removed";
                    } catch (IOException | RuntimeException failure) {
                        result = "Could not complete deletion";
                    }
                    String feedback = result;
                    runOnUiThread(() -> {
                        if (!isDestroyed()) {
                            dashboard.dropThumbnailCache();
                            toast(feedback);
                        }
                        UiUpdates.changed();
                    });
                })).show();
    }

    void showArchiveSettings() {
        SharedPreferences settings = MediaArchive.settings(this);
        boolean configured = MediaArchive.configured(this);
        boolean paused = CapturePrivacy.paused(this);
        String message = "Choose the WhatsApp Media folder to start the archive.";
        if (configured) {
            message = paused ? "Capture is paused. Resume capture in Settings to check the folder."
                    : settings.getBoolean("access_lost", false) ? "Archive paused · folder access lost"
                    : settings.getBoolean("ready", false) ? "Archive active" : "Preparing media archive";
            if (!settings.getBoolean("all_attachment_types", false)) {
                message += "\nChoose the folder again to include documents, voice notes, GIFs, and stickers.";
            }
            long lastCheck = settings.getLong("last_check", 0);
            if (lastCheck > 0) {
                message += "\nLast successful check: " + DateFormat.getDateTimeInstance().format(new Date(lastCheck));
            }
        }
        String issue = settings.getString("issue", "");
        if (!issue.isEmpty()) message += "\n\n" + issue;
        if (configured && settings.getBoolean("job_failed", false)) {
            message += "\n\nBackground checks could not be scheduled.";
        }
        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
                .setTitle("Media archive")
                .setMessage(message)
                .setPositiveButton("Choose folder", (ignored, which) -> chooseArchiveFolder());
        if (configured) {
            dialog.setNegativeButton("Revoke folder access", (ignored, which) ->
                    CaptureService.STORAGE.execute(() -> {
                        try {
                            MediaArchive.disable(this);
                            runOnUiThread(() -> toast("Archive folder access revoked"));
                        } catch (RuntimeException failure) {
                            runOnUiThread(() -> toast("Could not finish turning off the media archive"));
                        }
                    }));
            if (!paused) {
                dialog.setNeutralButton("Check now", (ignored, which) ->
                        MediaArchive.request(this, 0, () -> runOnUiThread(() -> {
                            if (!isFinishing() && !isDestroyed() && resumed) showArchiveSettings();
                        })));
            }
        } else {
            dialog.setNegativeButton("Close", null);
        }
        dialog.show();
    }

    void chooseArchiveFolder() {
        new AlertDialog.Builder(this)
                .setTitle("Choose a WhatsApp Media folder")
                .setMessage("WAView saves new photos, videos, documents, audio, voice notes, GIFs, "
                        + "and stickers from the folder you choose. Files already there are skipped.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Choose folder", (dialog, which) -> openArchiveFolderPicker())
                .show();
    }

    private void openArchiveFolderPicker() {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try {
            startActivityForResult(picker, ARCHIVE_FOLDER);
        } catch (android.content.ActivityNotFoundException | SecurityException failure) {
            toast("No folder picker is available");
        }
    }

    void chooseExport() {
        openExportPicker(EXPORT, "waview-previews.jsonl");
    }

    void chooseConversationExport(String source, String app, String key, String fallbackChat) {
        if (source == null || app == null || key == null || fallbackChat == null || pendingConversationExport != null) {
            toast("Select the conversation again");
            return;
        }
        pendingConversationExport = new String[]{source, app, key, fallbackChat};
        if (!openExportPicker(EXPORT_CONVERSATION, "waview-conversation.jsonl")) {
            pendingConversationExport = null;
        }
    }

    private boolean openExportPicker(int request, String filename) {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/x-ndjson");
        intent.putExtra(Intent.EXTRA_TITLE, filename);
        try {
            startActivityForResult(intent, request);
            return true;
        } catch (android.content.ActivityNotFoundException | SecurityException failure) {
            toast("No file picker is available");
            return false;
        }
    }

    void chooseImport() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES,
                new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"});
        try {
            startActivityForResult(intent, IMPORT);
        } catch (android.content.ActivityNotFoundException | SecurityException failure) {
            toast("No file picker is available");
        }
    }

    void chooseBackup(boolean restore) {
        Intent picker = new Intent(restore ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(restore ? "*/*" : "application/octet-stream");
        if (!restore) picker.putExtra(Intent.EXTRA_TITLE, "waview-backup.wvb");
        try {
            startActivityForResult(picker, restore ? BACKUP_RESTORE : BACKUP_CREATE);
        } catch (android.content.ActivityNotFoundException | SecurityException failure) {
            toast("No file picker is available");
        }
    }

    void chooseMediaDestination(MessageStore.Preview preview) {
        if (pendingMediaPath != null) return;
        pendingMediaPath = preview.mediaPath;
        try {
            String filename = MediaArchive.SOURCE.equals(preview.source) ? preview.body : null;
            startActivityForResult(MediaExport.destination(preview.mediaMime, preview.messageTime, filename), SAVE_MEDIA);
        } catch (android.content.ActivityNotFoundException | SecurityException failure) {
            pendingMediaPath = null;
            toast("No file picker is available");
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        String mediaPath = request == SAVE_MEDIA ? pendingMediaPath : null;
        if (request == SAVE_MEDIA) pendingMediaPath = null;
        String[] conversation = request == EXPORT_CONVERSATION ? pendingConversationExport : null;
        if (request == EXPORT_CONVERSATION) pendingConversationExport = null;
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        handleDocument(request, uri, mediaPath, conversation);
    }

    private void handleDocument(int request, Uri uri, String mediaPath, String[] conversation) {
        if (request == SAVE_MEDIA) {
            if (mediaPath == null) toast("Select the attachment again");
            else MediaExport.save(this, mediaPath, uri);
            return;
        }
        if (request == BACKUP_CREATE || request == BACKUP_RESTORE) {
            new BackupSettings(this).show(uri, request == BACKUP_RESTORE);
            return;
        }
        if (request == ARCHIVE_FOLDER) {
            if (!DocumentsContract.isTreeUri(uri)) {
                toast("Choose the WhatsApp Media folder");
                return;
            }
            CaptureService.STORAGE.execute(() -> {
                try {
                    MediaArchive.enable(this, uri);
                    runOnUiThread(() -> toast(CapturePrivacy.paused(this)
                            ? "Folder selected. Resume capture to start archiving." : "Checking the media folder"));
                } catch (SecurityException failure) {
                    runOnUiThread(() -> toast("Android did not grant access to that folder"));
                }
            });
            return;
        }
        if (request == IMPORT) {
            CaptureService.STORAGE.execute(() -> {
                try {
                    ChatImport.Result imported = ChatImport.read(this, uri);
                    runOnUiThread(() -> {
                        String message = imported.restoredMedia > 0
                                ? "Restored " + imported.restoredMedia + " attachments"
                                : imported.messages == 0 ? "This ZIP was already imported"
                                : "Imported " + imported.messages + " messages";
                        if (imported.missingMedia > 0) {
                            message += " · " + imported.missingMedia + " attachments missing";
                        }
                        toast(message);
                        dashboard.refresh();
                    });
                } catch (Exception failure) {
                    runOnUiThread(() -> toast(ChatImport.userError(failure)));
                }
            });
            return;
        }
        if (request != EXPORT && request != EXPORT_CONVERSATION) return;
        if (request == EXPORT_CONVERSATION && (conversation == null || conversation.length != 4)) {
            toast("Select the conversation again");
            return;
        }
        CaptureService.STORAGE.execute(() -> {
            try (OutputStream stream = getContentResolver().openOutputStream(uri, "wt")) {
                if (stream == null) {
                    throw new IllegalStateException("No export stream");
                }
                writePreviewExport(MessageStore.get(this), stream, conversation);
            } catch (IOException | JSONException | RuntimeException failure) {
                runOnUiThread(() -> toast("Export failed"));
                return;
            }
            runOnUiThread(() -> toast("Export saved"));
        });
    }

    static void writePreviewExport(MessageStore store, OutputStream stream, String[] conversation)
            throws IOException, JSONException {
        BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(stream, StandardCharsets.UTF_8));
        for (MessageStore.Preview row : conversation == null ? store.find("", 0)
                : store.conversationHistory(conversation[0], conversation[1], conversation[2],
                        conversation[3], "", null, -1)) {
            JSONObject object = new JSONObject();
            object.put("app", row.packageName);
            object.put("chat", row.chat);
            object.put("sender", row.sender);
            object.put("text", row.body);
            object.put("message_time_ms", row.messageTime);
            object.put("captured_at_ms", row.capturedAt);
            object.put("source", row.source);
            if (row.mediaPath != null || row.mediaMime != null) {
                object.put("media_mime", row.mediaMime == null
                        ? "application/octet-stream" : row.mediaMime);
                object.put("media_available",
                        row.mediaPath != null && new File(row.mediaPath).isFile());
            }
            writer.write(object.toString());
            writer.newLine();
        }
        writer.flush();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

}
