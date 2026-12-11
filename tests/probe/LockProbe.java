package dev.waview.app;

import android.app.AlertDialog;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.hardware.biometrics.BiometricPrompt;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;

import java.util.concurrent.atomic.AtomicInteger;

final class LockProbe {
    private LockProbe() {}

    static boolean run(Instrumentation instrumentation) {
        Context context = instrumentation.getTargetContext();
        LockProbeActivity activity = (LockProbeActivity) instrumentation.startActivitySync(
                new Intent(context, LockProbeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            instrumentation.runOnMainSync(() -> verify(activity));
        } finally {
            instrumentation.runOnMainSync(() -> {
                activity.finish();
                context.getSharedPreferences(ProtectedActivity.LOCK_SETTINGS, Context.MODE_PRIVATE)
                        .edit().clear().commit();
            });
            instrumentation.waitForIdleSync();
        }
        verifyViewer(instrumentation, context);
        return verifyAndroidPrompt(instrumentation, context);
    }

    private static void verifyViewer(Instrumentation instrumentation, Context context) {
        writeFixtureSetting(context, true);
        MediaViewerActivity viewer = (MediaViewerActivity) instrumentation.startActivitySync(
                new Intent(context, MediaViewerActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            instrumentation.runOnMainSync(() -> {
                checkSecure(viewer);
                require(!viewer.hasContentAccess(), "Attachment viewer starts visible with app lock enabled");
                require(unlockButton(viewer.getWindow().getDecorView()).isShown(), "Viewer unlock action is hidden");
            });
        } finally {
            instrumentation.runOnMainSync(viewer::finish);
            instrumentation.waitForIdleSync();
        }
    }

    static void writeFixtureSetting(Context context, boolean enabled) {
        require(context.getSharedPreferences(ProtectedActivity.LOCK_SETTINGS, Context.MODE_PRIVATE).edit()
                .putBoolean(ProtectedActivity.LOCK_ENABLED, enabled).commit(), "Lock fixture did not save");
    }

    static void verifyRestart(Context context) {
        require(ProtectedActivity.lockEnabled(context), "App lock setting was lost on process restart");
        writeFixtureSetting(context, false);
    }

    private static boolean verifyAndroidPrompt(Instrumentation instrumentation, Context context) {
        MainActivity main = (MainActivity) instrumentation.startActivitySync(
                new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            instrumentation.runOnMainSync(() -> {
                checkSecure(main);
                require(!main.hasContentAccess(), "Dashboard starts visible with app lock enabled");
                if (main.androidAuthenticationAvailable(main.primaryAuthenticator())) {
                    require(unlockButton(main.getWindow().getDecorView()).performClick(),
                            "Dashboard did not open Android authentication");
                }
            });
            boolean available = main.androidAuthenticationAvailable(main.primaryAuthenticator());
            if (available) {
                UiAutomation automation = instrumentation.getUiAutomation();
                long deadline = SystemClock.elapsedRealtime() + 5000;
                boolean prompt = false;
                while (SystemClock.elapsedRealtime() < deadline) {
                    AccessibilityNodeInfo root = automation.getRootInActiveWindow();
                    if (root != null && root.getPackageName() != null
                            && root.getPackageName().toString().startsWith("com.android.systemui")) {
                        prompt = true;
                        break;
                    }
                    SystemClock.sleep(60);
                }
                require(prompt, "Android authentication sheet did not appear");
                require(automation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK),
                        "Android authentication could not be dismissed");
                instrumentation.waitForIdleSync();
                instrumentation.runOnMainSync(() ->
                        require(!main.hasContentAccess(), "Dismissing Android authentication unlocked the dashboard"));
            }
            return available;
        } finally {
            instrumentation.runOnMainSync(() -> {
                main.finish();
                context.getSharedPreferences(ProtectedActivity.LOCK_SETTINGS, Context.MODE_PRIVATE)
                        .edit().clear().commit();
            });
            instrumentation.waitForIdleSync();
        }
    }

    private static void verify(LockProbeActivity activity) {
        require(activity.hasContentAccess(), "App lock must default to off");
        activity.available = false;
        activity.toggleAppLock();
        require(activity.challenge == null && !ProtectedActivity.lockEnabled(activity),
                "Unavailable authentication enabled the lock");

        activity.available = true;
        activity.toggleAppLock();
        require(!ProtectedActivity.lockEnabled(activity), "Lock enabled before authentication");
        activity.challenge.onAuthenticationSucceeded(null);
        require(ProtectedActivity.lockEnabled(activity), "Authenticated setting was not saved");
        checkSecure(activity);

        AlertDialog dialog = activity.showPrivateDialog(new AlertDialog.Builder(activity)
                .setMessage("Synthetic private dialog").create());
        require(dialog.isShowing(), "Protected dialog did not open");
        require((dialog.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0,
                "Protected dialog accepts screenshots");

        AtomicInteger writes = new AtomicInteger();
        activity.afterPicker(true, writes::incrementAndGet);
        require(!dialog.isShowing(), "Lock left a private dialog visible");
        checkLocked(activity);
        require(writes.get() == 0, "Export started before authentication");

        BiometricPrompt.AuthenticationCallback canceled = unlock(activity);
        require(activity.requestedAuthenticator == android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL,
                "Default unlock did not go directly to the device credential");
        canceled.onAuthenticationError(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED, "");
        canceled.onAuthenticationSucceeded(null);
        checkLocked(activity);
        require(writes.get() == 0, "Canceled authentication started export");
        unlock(activity).onAuthenticationSucceeded(null);
        require(activity.hasContentAccess() && writes.get() == 0, "Canceled export ran on a later unlock");

        activity.afterPicker(true, writes::incrementAndGet);
        unlock(activity).onAuthenticationSucceeded(null);
        require(writes.get() == 1 && activity.hasContentAccess(), "Verified export did not run once");

        activity.onPause();
        activity.onStop();
        checkLocked(activity);
        activity.onStart();
        activity.onResume();
        checkLocked(activity);
        require(ProtectedActivity.lockEnabled(activity), "Backgrounding changed the setting");
        unlock(activity).onAuthenticationSucceeded(null);
        activity.toggleAppLock();
        activity.challenge.onAuthenticationError(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED, "");
        require(ProtectedActivity.lockEnabled(activity), "Canceled authentication disabled app lock");
        activity.toggleAppLock();
        activity.challenge.onAuthenticationSucceeded(null);
        require(!ProtectedActivity.lockEnabled(activity), "Authenticated disable was not saved");
    }

    private static BiometricPrompt.AuthenticationCallback unlock(LockProbeActivity activity) {
        Button button = unlockButton(activity.getWindow().getDecorView());
        require(button != null && button.isShown() && button.performClick(), "Unlock action was unavailable");
        return activity.challenge;
    }

    private static Button unlockButton(View view) {
        if (view instanceof Button && "Unlock WAView".contentEquals(((Button) view).getText())) {
            return (Button) view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                Button match = unlockButton(group.getChildAt(i));
                if (match != null) return match;
            }
        }
        return null;
    }

    private static void checkLocked(LockProbeActivity activity) {
        checkSecure(activity);
        require(!activity.hasContentAccess() && !activity.specimen.isShown(), "Private view is visible while locked");
    }

    private static void checkSecure(ProtectedActivity activity) {
        require((activity.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0,
                "App window accepts screenshots or Recents previews");
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
