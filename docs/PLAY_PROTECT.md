# Google Play Protect appeal

Play Protect blocked the verified WAView 0.3.8 GitHub APK on a Moto G84 5G
running Android 15 when it was opened from Chrome Downloads. The dialog
read **App blocked to protect your device** and cited sensitive-data access.
This matches Google's enhanced fraud protection warning below. A separate
Android 16 device also had a reported installation block.

Google lists notification-listener access as a trigger for enhanced fraud
protection when APKs are installed from online sources in affected markets.
WAView declares a notification-listener service protected by
`android.permission.BIND_NOTIFICATION_LISTENER_SERVICE`. It needs that service to
archive WhatsApp and WhatsApp Business previews after the user grants access.
The specific warning and device configuration are needed to identify the
reported block. Signing and developer verification do not remove the need
for Play Protect review. [Google's warning and appeal guidance](https://developers.google.com/android/play-protect/warning-dev-guidance)

Android Restricted Settings can separately limit notification access after
an otherwise successful install. Keep device protections enabled and record
which stage is blocked. Set up package registration in Android Developer
Console for distribution outside Google Play as Google expands developer
verification. [Android Restricted Settings](https://support.google.com/android/answer/12623953) · [Android developer verification](https://developer.android.com/developer-verification)

## Permission and data audit

| Declaration or data access | Purpose |
| --- | --- |
| `BIND_NOTIFICATION_LISTENER_SERVICE` service protection | Android binds to the private service after the user grants notification access. WAView filters `com.whatsapp` and `com.whatsapp.w4b` before reading notification contents, including after reconnect. |
| `RECEIVE_BOOT_COMPLETED` | Required by Android to schedule persisted archive and opt-in retention jobs that survive a reboot. |
| `BIND_JOB_SERVICE` service protection | Android invokes the private job services for archiving and retention. |
| Android document picker | Reads an explicitly chosen archive folder, import or backup. Writes only to export destinations chosen by the user. A selected provider may sync them. |

The APK requests only `RECEIVE_BOOT_COMPLETED`. It has no internet, SMS,
accessibility, all-files access, advertising, analytics, or third-party
runtime SDK. The user sees an in-app disclosure, can choose **Cancel**, and
must then grant access in Android settings. **Settings → Privacy** offers
pause and notification revocation. Media folder access can be revoked
separately. [Privacy policy](../PRIVACY.md) · [Google's disclosure guidance](https://support.google.com/googleplay/android-developer/answer/11150561) · [Mobile Unwanted Software policy](https://developers.google.com/android/play-protect/mobile-unwanted-software)

## Submit evidence

| Field | WAView 0.3.8 |
| --- | --- |
| Package and version | `dev.waview.app`, version code `13` |
| Signed APK | [WAView-v0.3.8.apk](https://github.com/Megbrain-983/WAView/releases/download/v0.3.8/WAView-v0.3.8.apk) |
| APK SHA-256 | `b4a70273a099cd937da116e674c7f39d9f8a500df04d67bd7748559381b97f14` |
| Signing certificate SHA-256 | `e37c4cbf4c2c36fdfc2b2a6f7de7216370ac5bb2f25ea505ff45a1a6e157970a` |
| Tagged source | [e1cabad](https://github.com/Megbrain-983/WAView/commit/e1cabad4e74a18e9a1c6fac87b69ab5e9600c144) |
| Privacy policy | [WAView privacy policy](https://github.com/Megbrain-983/WAView/blob/main/PRIVACY.md) |

1. Capture the full warning and a redacted screenshot on the affected device.
   Record its model, OS build, country, and the app that opened the APK. Use
   synthetic data in screenshots of WAView consent and revocation.
2. Enter the developer's contact email and the package name in Google's form.
   Include the affected device details, warning, APK hash, and release and
   privacy links. If the form asks for a VirusTotal SHA-256, use the public
   0.3.8 APK and check its hash against the table above. Identify 0.3.9 as an
   unpublished candidate in the supporting information.
   [Google's appeal form](https://support.google.com/googleplay/android-developer/contact/protectappeals)
3. Retest the same APK through the same installer on the affected device with
   Play Protect enabled before reporting a resolution.

## Appeal text

> Please review the Play Protect block during installation of WAView
> (`dev.waview.app`, 0.3.8, version code 13) from Chrome Downloads on a
> Moto G84 5G running Android 15. Play Protect showed “App blocked to
> protect your device” and cited access to sensitive data. The file was
> downloaded from GitHub Releases. There is also a report on Android 16.
> WAView is an offline, user-controlled
> archive for WhatsApp and WhatsApp Business notification previews on the
> owner's device. Android notification access is essential to this feature.
> The app discloses the data and purpose before opening Android settings
> and starts capture only after Android grants access. The listener ignores
> other packages before reading contents. The app has no internet permission
> or automatic transmission. Users can pause or revoke access and delete
> local copies. Please review the attached APK identity, warning, and consent
> flow.

## WAView 0.3.9 evidence

On 2026-12-15, the tester reported **App blocked to protect your device**
while opening the signed 0.3.9 candidate from Files → Downloads. ADB verified
the file SHA-256 and showed that version 0.3.8 (code 13) was still installed
after the attempt. This was an attempted in-place update. The separate 0.3.8
reproduction used Chrome Downloads.

A follow-up attempt opened the same candidate in Files by Google and used
the standard Android installer. Play Protect displayed the same title and
this warning body: “This app can request access to sensitive data. This can
increase the risk of identity theft or financial fraud.” The installed
version remained 0.3.8 (code 13). This retest records the device's behavior
at the time of the attempt. The outcome of the appeal is unknown.

| Field | WAView 0.3.9 candidate |
| --- | --- |
| Device | Moto G84 5G, Android 15 (API 35) |
| OS build and security patch | `V1TCS35H.88-16-9`, 2026-10-01 |
| Package and version | `dev.waview.app`, version code `14` |
| APK SHA-256 | `e59a603b6a6b285ebbb65ec9e55d2f676a1f2c147bdb716f5a7d7172423a948c` |
| Signing certificate SHA-256 | `e37c4cbf4c2c36fdfc2b2a6f7de7216370ac5bb2f25ea505ff45a1a6e157970a` |
| Source | `133f3ef` |
| Pending evidence | Country, redacted screenshot and case ID if one is available |

Add this paragraph to the appeal above when submitting the reproduction.

> The same warning title appeared during an attempted in-place update to
> the unpublished 0.3.9 candidate (code 14) from Files → Downloads on a Moto
> G84 5G with Android build V1TCS35H.88-16-9. The device remained on
> 0.3.8 after the attempt. The candidate uses the same production signing
> certificate and declares the same permissions. Its SHA-256 is
> e59a603b6a6b285ebbb65ec9e55d2f676a1f2c147bdb716f5a7d7172423a948c.

The source audit found one exported component, the launcher activity, which
does not process incoming content. The viewer, notification listener, and
job services are private. The manifest disables Android app backup. Live
history is app-private, and the user-initiated encrypted backup uses AES-256-GCM
with PBKDF2-HMAC-SHA256 (600,000 iterations), a random salt and nonce prefix,
and an authenticated end record. An exported JSONL or media file is readable
at the user-selected destination. No new permissions are required.
