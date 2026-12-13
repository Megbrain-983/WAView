package dev.waview.app;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

final class SetupCheck {
    private final MainActivity activity;
    private final CalmUi ui;
    private final Runnable openMedia;
    private long textStarted, photoStarted;
    private String phrase = "", confirmedPhoto;
    private boolean textPassed;
    private int generation, scrollY;
    private boolean checking, captureReady, archiveReady;

    private ScrollView screen;
    private TextView captureStatus, archiveStatus, archiveDetail, textResult, marker, photoResult;
    private Button enableAccess, chooseFolder, checkArchive, startText, copy, startPhoto, review;
    private LinearLayout candidates;
    private List<String> displayedKeys = Collections.emptyList();

    SetupCheck(MainActivity activity, CalmUi ui, Bundle state, Runnable openMedia) {
        this.activity = activity;
        this.ui = ui;
        this.openMedia = openMedia;
        if (state != null) {
            textStarted = state.getLong("setup_text_started");
            photoStarted = state.getLong("setup_photo_started");
            phrase = state.getString("setup_phrase", "");
            confirmedPhoto = state.getString("setup_confirmed_photo");
            textPassed = state.getBoolean("setup_text_passed");
            scrollY = state.getInt("setup_scroll");
        }
    }

    void save(Bundle state) {
        if (screen != null) scrollY = screen.getScrollY();
        state.putLong("setup_text_started", textStarted);
        state.putLong("setup_photo_started", photoStarted);
        state.putString("setup_phrase", phrase);
        state.putString("setup_confirmed_photo", confirmedPhoto);
        state.putBoolean("setup_text_passed", textPassed);
        state.putInt("setup_scroll", scrollY);
    }

    void reset() {
        generation++;
        textStarted = photoStarted = 0;
        phrase = "";
        confirmedPhoto = null;
        textPassed = false;
        if (screen != null) renderTests(false, Collections.emptyList());
    }

    void pause() {
        generation++;
    }

    void hide() {
        pause();
        if (screen != null) scrollY = screen.getScrollY();
        screen = null;
    }

    View build() {
        ScrollView view = new ScrollView(activity);
        screen = view;
        LinearLayout content = ui.column();
        ui.pad(content, CalmUi.GUTTER, 12, CalmUi.GUTTER, 16);
        view.addView(content);

        LinearLayout capture = card(content, "Notification capture", "Bell");
        captureStatus = detail(capture, "Checking notification access…");
        enableAccess = button(capture, "Enable access", "Bell", activity::notificationAccess);

        LinearLayout archive = card(content, "Media archive", "Folder");
        archiveStatus = detail(archive, "Checking archive setup…");
        archiveDetail = detail(archive, "");
        archiveDetail.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        chooseFolder = button(archive, "Choose folder", "Folder", activity::chooseArchiveFolder);
        checkArchive = button(archive, "Check now", "Check", this::runArchiveCheck);
        checkArchive.setEnabled(false);

        LinearLayout text = card(content, "Test a message", "Chats");
        textResult = detail(text, "");
        textResult.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        marker = ui.heading("", 15);
        ui.pad(marker, 0, 6, 0, 2);
        marker.setTextIsSelectable(true);
        text.addView(marker);
        copy = button(text, "Copy test phrase", "Copy", this::copyPhrase);
        startText = button(text, "Start text test", "Play", this::startTextTest);
        startText.setEnabled(false);

        LinearLayout photos = card(content, "Test an archived photo", "Media");
        photoResult = detail(photos, "");
        photoResult.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        startPhoto = button(photos, "Start photo test", "Play", this::startPhotoTest);
        startPhoto.setEnabled(false);
        candidates = ui.column();
        photos.addView(candidates);
        review = button(photos, "Open Media", "Media", openMedia);
        displayedKeys = Collections.emptyList();
        renderTests(false, Collections.emptyList());
        view.post(() -> view.scrollTo(0, scrollY));
        return view;
    }

    private LinearLayout card(LinearLayout container, String title, String icon) {
        LinearLayout card = ui.column();
        TextView heading = ui.heading(title, 16);
        heading.setBackgroundColor(ui.palette.field);
        ui.pad(heading, 8, 8, 8, 8);
        heading.setCompoundDrawablePadding(ui.dp(8));
        heading.setCompoundDrawablesRelativeWithIntrinsicBounds(ui.glyph(icon, ui.palette.accent, 20), null, null, null);
        card.addView(heading);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = ui.dp(10);
        container.addView(card, params);
        return card;
    }

    private TextView detail(LinearLayout card, String value) {
        TextView text = ui.text(value, 14, ui.palette.muted);
        ui.pad(text, 0, 4, 0, 4);
        card.addView(text);
        return text;
    }

    private Button button(LinearLayout card, String label, String icon, Runnable action) {
        Button button = ui.button(label, ui.palette.tint);
        button.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
        button.setCompoundDrawablePadding(ui.dp(8));
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(ui.glyph(icon, ui.palette.accent, 20), null, null, null);
        button.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = ui.dp(5);
        card.addView(button, params);
        return button;
    }

    void refresh(boolean granted, boolean connected, boolean paused) {
        if (screen == null) return;
        captureReady = !paused && granted && connected;
        captureStatus.setText(captureStatus(granted, connected, paused));
        enableAccess.setVisibility(granted ? View.GONE : View.VISIBLE);
        startText.setEnabled(captureReady);

        int request = ++generation;
        long textTime = textStarted, photoTime = photoStarted;
        String testPhrase = phrase, confirmed = confirmedPhoto;
        boolean verifyText = textTime != 0 && !textPassed;
        CaptureService.STORAGE.execute(() -> {
            try {
                ArchiveStatus archive = readArchiveStatus(paused);
                MessageStore store = MessageStore.get(activity);
                boolean match = verifyText && store.setupTextCaptured(textTime, testPhrase);
                boolean photoSaved = confirmed != null && store.setupPhotoAvailable(photoTime, confirmed);
                List<MessageStore.Preview> files = photoTime != 0 && !photoSaved
                        ? store.setupPhotoCandidates(photoTime) : Collections.emptyList();
                activity.runOnUiThread(() -> {
                    if (!current(request)) return;
                    textPassed |= match;
                    if (!photoSaved) confirmedPhoto = null;
                    showArchiveStatus(archive);
                    renderTests(photoSaved, files);
                });
            } catch (RuntimeException failure) {
                activity.runOnUiThread(() -> {
                    if (!current(request)) return;
                    archiveReady = false;
                    archiveStatus.setText("Setup status unavailable");
                    archiveDetail.setText("Return to Check setup to retry.");
                    startPhoto.setEnabled(false);
                    checkArchive.setEnabled(false);
                });
            }
        });
    }

    private boolean current(int request) {
        return screen != null && request == generation && !activity.isDestroyed();
    }

    static String captureStatus(boolean granted, boolean connected, boolean paused) {
        if (paused) return "Capture paused";
        if (!granted) return "Notification access is off.";
        return connected ? "Capture active" : "Notification access is on. Waiting for Android to connect.";
    }

    static String archiveStatus(boolean configured, boolean grant, boolean ready, boolean accessLost) {
        if (!configured) return "Archive off";
        if (!grant || accessLost) return "Archive paused · folder access lost";
        return ready ? "Archive active" : "Preparing media archive";
    }

    private ArchiveStatus readArchiveStatus(boolean paused) {
        SharedPreferences settings = MediaArchive.settings(activity);
        String folder = settings.getString("tree", null);
        boolean configured = folder != null;
        boolean grant = configured && MediaArchive.hasReadGrant(activity.getContentResolver(), Uri.parse(folder));
        boolean accessLost = settings.getBoolean("access_lost", false);
        boolean ready = settings.getBoolean("ready", false);
        long last = settings.getLong("last_check", 0);
        String issue = settings.getString("issue", "");
        if (configured && !grant) issue = "Choose the WhatsApp Media folder again to renew access.";
        if (settings.getBoolean("job_failed", false)) {
            if (!issue.isEmpty()) issue += "\n";
            issue += "Background checks could not be scheduled.";
        }
        String detail = last > 0 ? "Last successful check: " + Dashboard.date(last) : "No successful check yet.";
        if (!issue.isEmpty()) detail += "\n" + issue;
        return new ArchiveStatus(configured && paused ? "Archive paused" : archiveStatus(configured, grant, ready, accessLost),
                detail, grant && !paused, grant && ready && !accessLost && !paused);
    }

    private void showArchiveStatus(ArchiveStatus status) {
        archiveReady = status.ready;
        archiveStatus.setText(status.label);
        archiveDetail.setText(status.detail);
        checkArchive.setEnabled(status.grant && !checking);
        checkArchive.setText(checking ? "Checking…" : "Check now");
        startPhoto.setEnabled(status.ready);
    }

    private void runArchiveCheck() {
        if (checking) return;
        checking = true;
        checkArchive.setEnabled(false);
        checkArchive.setText("Checking…");
        MediaArchive.request(activity, 0, () -> activity.runOnUiThread(() -> {
            checking = false;
            if (!activity.isDestroyed() && screen != null) activity.refreshSetupStatus();
        }));
    }

    private void startTextTest() {
        if (!captureReady) return;
        textStarted = System.currentTimeMillis();
        phrase = "WAView test " + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        textPassed = false;
        renderText();
        activity.refreshSetupStatus();
    }

    private void copyPhrase() {
        if (phrase.isEmpty()) return;
        activity.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("WAView test phrase", phrase));
        if (android.os.Build.VERSION.SDK_INT < 33) Toast.makeText(activity, "Test phrase copied", Toast.LENGTH_SHORT).show();
    }

    private void startPhotoTest() {
        if (!archiveReady) return;
        photoStarted = System.currentTimeMillis();
        confirmedPhoto = null;
        renderPhotos(false, Collections.emptyList());
        activity.refreshSetupStatus();
    }

    private void renderTests(boolean photoSaved, List<MessageStore.Preview> files) {
        renderText();
        renderPhotos(photoSaved, files);
    }

    private void renderText() {
        marker.setText(phrase);
        marker.setVisibility(phrase.isEmpty() ? View.GONE : View.VISIBLE);
        copy.setVisibility(phrase.isEmpty() ? View.GONE : View.VISIBLE);
        startText.setText(textStarted == 0 ? "Start text test" : "Start new text test");
        if (textPassed) {
            textResult.setText("Passed · WAView saved the test message.");
        } else if (textStarted != 0) {
            textResult.setText("Have a consenting contact send this exact phrase while your WhatsApp chat is closed. "
                    + "Return here to see the result.");
        } else {
            textResult.setText("Test whether WAView can save a new WhatsApp notification.");
        }
    }

    private void renderPhotos(boolean photoSaved, List<MessageStore.Preview> files) {
        startPhoto.setText(photoStarted == 0 ? "Start photo test" : "Start new photo test");
        review.setVisibility(photoStarted != 0 ? View.VISIBLE : View.GONE);
        if (photoSaved) {
            photoResult.setText("Passed · You confirmed the archived test photo. After the sender deletes the message, "
                    + "open Media and use Save media to verify that the file remains available.");
        } else if (photoStarted == 0) {
            photoResult.setText("Test whether WAView can copy a new photo from the selected WhatsApp folder.");
        } else if (files.isEmpty()) {
            photoResult.setText("Waiting for a new archived photo. Receive and download an ordinary photo in WhatsApp, "
                    + "then use Check now above.");
        } else {
            photoResult.setText("Select the photo you used for this test. Open Media first if you need to identify it.");
        }

        List<String> keys = new ArrayList<>();
        for (MessageStore.Preview file : files) keys.add(file.notificationKey);
        if (keys.equals(displayedKeys)) return;
        displayedKeys = keys;
        candidates.removeAllViews();
        for (MessageStore.Preview file : files) {
            button(candidates, file.body + "\n" + Dashboard.date(file.capturedAt), "Media", () -> confirm(file));
        }
    }

    private void confirm(MessageStore.Preview file) {
        long started = photoStarted;
        new AlertDialog.Builder(activity)
                .setTitle("Confirm test photo")
                .setMessage("Is " + file.body + " the photo you received for this test?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Confirm photo", (dialog, which) -> {
                    if (photoStarted != started) return;
                    confirmedPhoto = file.notificationKey;
                    activity.refreshSetupStatus();
                }).show();
    }

    private static final class ArchiveStatus {
        final String label, detail;
        final boolean grant, ready;

        ArchiveStatus(String label, String detail, boolean grant, boolean ready) {
            this.label = label;
            this.detail = detail;
            this.grant = grant;
            this.ready = ready;
        }
    }
}
