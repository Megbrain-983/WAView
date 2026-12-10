# WAView threat model

| Boundary | Protection |
|---|---|
| Other apps on the device | Saved previews, attachment copies, and staging use app-private Android storage. UI refreshes stay in the WAView process. |
| Access on an unlocked phone | Optional app lock gates history and media with Android biometrics or device credentials. Protected windows use Android’s secure flag to suppress screenshots and Recents previews. |
| Notification delivery | WAView checks the source package before parsing extras. Capture checks its permission, connection, and pause state before saving. Pause invalidates queued publication. |
| Document and archive providers | Reads and writes use Android's user-granted URI access. Archive scans check the current folder session and grant before publication. Raw provider exception text stays out of the UI and diagnostics. |
| Malformed ZIPs, oversized media, and interrupted restores | File and entry limits, staged copies, and SQLite transactions bound imports and prevent partial history publication. Encrypted backups authenticate all records before restoring. |
| Exports and backups | Users choose the destination. App lock requires authentication before an export starts. JSONL and individual media files are readable at their destination. Encrypted backups protect their contents with a passphrase. |
| Signing and distribution | APKs are signed with the existing local identity. The signing key and real user data stay out of Git. Android checks signing identity for app updates. |

WAView relies on Android's device lock and app isolation for live data. App lock
adds a UI boundary between other users of an unlocked phone and saved history.
It uses Android's existing credential, so anyone who knows that credential
can unlock WAView. Root, operating-system compromise, or an enabled
accessibility service can expose data depending on the access available.
Pause capture separately to stop future automatic saving. [Android app privacy guidance](https://developer.android.com/privacy-and-security/security-tips)

Stage 4A tests cover persisted pause across a process restart, queued-work
cancellation, resume, internal-only refresh delivery, and redaction of raw
provider error messages using the isolated test app. Live Android revocation
and folder-provider behavior still require a device check with the user's
permission grants.

## App lock and encryption at rest

App lock is optional. WAView retains an authenticated session while its
activities are in the foreground and invalidates it when the app backgrounds
or the screen turns off. A fresh process starts locked. JSONL export, saving
individual media, and creating a backup require authentication after selecting
a destination. A write already authorized can finish in the background. A
document provider may create an empty file when the destination is selected.

Stage 4B keeps history and attachments in Android app-private storage and
defers app-managed encryption for live data. A key usable only after an app
unlock would prevent existing background capture from writing through that
key. A separate ingestion store would need its own protection and migration
plan. Encrypted backups remain available for files that leave the app.
[Android biometric prompt](https://developer.android.com/reference/android/hardware/biometrics/BiometricPrompt.Builder)
