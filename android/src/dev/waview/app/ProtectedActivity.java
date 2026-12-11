package dev.waview.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Insets;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.HashSet;
import java.util.Set;

import static android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG;
import static android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL;

abstract class ProtectedActivity extends Activity {
    static final String LOCK_SETTINGS = "app_lock";
    static final String LOCK_ENABLED = "enabled";
    private static final long AUTH_TIMEOUT_MS = 45_000;
    // Activities in the same foreground visit share one authentication.
    private static final Set<ProtectedActivity> started = new HashSet<>();
    private static boolean authenticated;

    private View content, lockScreen;
    private TextView lockDetail;
    private Button unlockButton, biometricButton;
    private boolean contentAllowed, resumed;
    private CancellationSignal prompt;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable authTimeout = () -> {
        if (prompt == null) return;
        cancelPrompt();
        authError("Android authentication timed out. Try unlocking again.");
    };
    private Runnable confirmed, deferred;
    private AlertDialog dialog;
    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            cancelPrompt();
            lockVisit();
        }
    };

    static boolean lockEnabled(Context context) {
        return context.getSharedPreferences(LOCK_SETTINGS, MODE_PRIVATE).getBoolean(LOCK_ENABLED, false);
    }

    final void setProtectedContent(View view) {
        content = view;
        CalmUi ui = new CalmUi(this);
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(ui.palette.background);
        frame.addView(content, new FrameLayout.LayoutParams(-1, -1));
        ScrollView cover = new ScrollView(this);
        lockScreen = cover;
        cover.setFillViewport(true);
        cover.setBackgroundColor(ui.palette.background);
        LinearLayout panel = ui.column();
        panel.setGravity(Gravity.CENTER);
        ui.pad(panel, 24, 24, 24, 24);
        panel.addView(ui.heading("WAView is locked", 21));
        lockDetail = ui.text("Unlock to view your saved history.", 15, ui.palette.muted);
        lockDetail.setGravity(Gravity.CENTER);
        lockDetail.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ui.pad(lockDetail, 0, 10, 0, 16);
        panel.addView(lockDetail);
        unlockButton = ui.button("Unlock WAView", ui.palette.tint);
        unlockButton.setOnClickListener(button -> authenticate("Unlock WAView", primaryAuthenticator(), this::unlock));
        panel.addView(unlockButton);
        biometricButton = ui.button("Use biometrics", ui.palette.surface);
        biometricButton.setOnClickListener(button -> authenticate("Unlock WAView", BIOMETRIC_STRONG, this::unlock));
        panel.addView(biometricButton);
        cover.addView(panel, new ScrollView.LayoutParams(-1, -2));
        cover.setOnApplyWindowInsetsListener((ignored, insets) -> {
            Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            cover.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });
        frame.addView(cover, new FrameLayout.LayoutParams(-1, -1));
        renderLock();
        setContentView(frame);
        // SCREEN_OFF is a protected Android broadcast.
        registerReceiver(screenOff, new IntentFilter(Intent.ACTION_SCREEN_OFF));
    }

    private void unlock() {
        authenticated = true;
        updateStarted();
    }

    final boolean hasContentAccess() {
        return contentAllowed;
    }

    void onContentAccessChanged(boolean allowed) {}

    @Override protected void onStart() {
        super.onStart();
        started.add(this);
        renderLock();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        biometricButton.setVisibility(androidAuthenticationAvailable(DEVICE_CREDENTIAL)
                && androidAuthenticationAvailable(BIOMETRIC_STRONG) ? View.VISIBLE : View.GONE);
        if (!getSystemService(PowerManager.class).isInteractive()) lockVisit();
        else renderLock();
        if (confirmed != null) {
            Runnable result = confirmed;
            confirmed = null;
            result.run();
        }
        runDeferred();
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
    }

    @Override protected void onStop() {
        started.remove(this);
        if (started.isEmpty()) authenticated = false;
        renderLock();
        super.onStop();
    }

    @Override protected void onDestroy() {
        unregisterReceiver(screenOff);
        cancelPrompt();
        deferred = null;
        super.onDestroy();
    }

    final void toggleAppLock() {
        if (!contentAllowed || !resumed) return;
        boolean enable = !lockEnabled(this);
        authenticate(enable ? "Turn on WAView app lock" : "Turn off WAView app lock", primaryAuthenticator(), () -> {
            if (!getSharedPreferences(LOCK_SETTINGS, MODE_PRIVATE).edit()
                    .putBoolean(LOCK_ENABLED, enable).commit()) {
                toastLock("Could not save the app lock setting.");
                return;
            }
            authenticated = enable;
            updateStarted();
            onLockSettingChanged();
        });
    }

    void onLockSettingChanged() {}

    final void afterPicker(boolean reauthenticate, Runnable action) {
        if (!lockEnabled(this)) {
            action.run();
            return;
        }
        deferred = action;
        if (reauthenticate) lockVisit();
        if (!contentAllowed) lockDetail.setText("Unlock to continue the file operation.");
        runDeferred();
    }

    private void runDeferred() {
        if (!resumed || !contentAllowed || deferred == null) return;
        Runnable action = deferred;
        deferred = null;
        action.run();
    }

    final AlertDialog showPrivateDialog(AlertDialog next) {
        if (!contentAllowed) return next;
        if (dialog != null) dialog.dismiss();
        dialog = next;
        if (lockEnabled(this)) next.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        next.show();
        return next;
    }

    private static void lockVisit() {
        authenticated = false;
        updateStarted();
    }

    private static void updateStarted() {
        for (ProtectedActivity activity : started) activity.renderLock();
    }

    private void renderLock() {
        boolean enabled = lockEnabled(this);
        if (enabled) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        boolean allowed = !enabled || (authenticated && started.contains(this));
        content.setVisibility(allowed ? View.VISIBLE : View.GONE);
        lockScreen.setVisibility(allowed ? View.GONE : View.VISIBLE);
        if (!allowed && dialog != null) {
            dialog.dismiss();
            dialog = null;
        }
        if (!allowed && contentAllowed) {
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) controller.hide(WindowInsets.Type.ime());
            lockDetail.setText(deferred == null ? "Unlock to view your saved history."
                    : "Unlock to continue the file operation.");
        }
        if (contentAllowed != allowed) {
            contentAllowed = allowed;
            (allowed ? content : lockScreen).requestApplyInsets();
            onContentAccessChanged(allowed);
        }
    }

    int primaryAuthenticator() {
        return androidAuthenticationAvailable(DEVICE_CREDENTIAL) ? DEVICE_CREDENTIAL : BIOMETRIC_STRONG;
    }

    private void authenticate(String title, int authenticator, Runnable success) {
        if (!resumed || prompt != null) return;
        if (!androidAuthenticationAvailable(authenticator)) {
            authError("Android authentication is unavailable. Check your device screen lock and try again.");
            return;
        }
        CancellationSignal session = new CancellationSignal();
        prompt = session;
        unlockButton.setEnabled(false);
        biometricButton.setEnabled(false);
        mainHandler.postDelayed(authTimeout, AUTH_TIMEOUT_MS);
        Runnable onSuccess = () -> {
            if (!getSystemService(PowerManager.class).isInteractive()) return;
            success.run();
            runDeferred();
        };
        try {
            showAndroidPrompt(title, authenticator, session, new BiometricPrompt.AuthenticationCallback() {
                @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                    if (prompt != session) return;
                    finishPrompt();
                    if (resumed) onSuccess.run();
                    else confirmed = onSuccess;
                }

                @Override public void onAuthenticationError(int code, CharSequence reason) {
                    if (prompt != session) return;
                    finishPrompt();
                    authError("Authentication ended. Try again when you’re ready.");
                }
            });
        } catch (RuntimeException failure) {
            finishPrompt();
            authError("Could not open Android authentication. Try again.");
        }
    }

    boolean androidAuthenticationAvailable(int authenticator) {
        return getSystemService(BiometricManager.class).canAuthenticate(authenticator)
                == BiometricManager.BIOMETRIC_SUCCESS;
    }

    void showAndroidPrompt(String title, int authenticator, CancellationSignal session,
                           BiometricPrompt.AuthenticationCallback callback) {
        BiometricPrompt.Builder builder = new BiometricPrompt.Builder(this)
                .setTitle(title)
                .setAllowedAuthenticators(authenticator);
        if (authenticator == BIOMETRIC_STRONG) {
            builder.setNegativeButton("Cancel", getMainExecutor(), (dialog, which) ->
                    callback.onAuthenticationError(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED, ""));
        }
        builder.build().authenticate(session, getMainExecutor(), callback);
    }

    private void finishPrompt() {
        mainHandler.removeCallbacks(authTimeout);
        prompt = null;
        unlockButton.setEnabled(true);
        biometricButton.setEnabled(true);
    }

    private void cancelPrompt() {
        CancellationSignal session = prompt;
        finishPrompt();
        confirmed = null;
        if (session != null) session.cancel();
    }

    private void authError(String message) {
        if (deferred != null) {
            deferred = null;
            message += " Select the file again to retry.";
        }
        if (contentAllowed) toastLock(message);
        else lockDetail.setText(message);
    }

    private void toastLock(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
