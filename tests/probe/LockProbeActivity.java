package dev.waview.app;

import android.hardware.biometrics.BiometricPrompt;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.widget.TextView;

public final class LockProbeActivity extends ProtectedActivity {
    TextView specimen;
    BiometricPrompt.AuthenticationCallback challenge;
    boolean available = true;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        specimen = new TextView(this);
        specimen.setText("Synthetic private content");
        setProtectedContent(specimen);
    }

    @Override boolean androidAuthenticationAvailable() {
        return available;
    }

    @Override void showAndroidPrompt(String title, CancellationSignal session,
                                     BiometricPrompt.AuthenticationCallback callback) {
        challenge = callback;
    }
}
