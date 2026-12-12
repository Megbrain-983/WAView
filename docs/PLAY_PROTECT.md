# Google Play Protect appeal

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

1. On the affected Android device, reproduce with the exact production APK
   and the usual browser download and Android installer. Record the exact
   warning and capture a redacted screenshot. Record the device model, Android
   version, market, installer and Play Protect status.
2. Prepare the signed APK or reviewer-accessible URL, version name and code,
   SHA-256 file digest, signing certificate fingerprint, source commit,
   privacy policy URL, and screenshots of disclosure, Android consent,
   and revocation. Use synthetic messages and attachments.
3. Open **File a Play Protect appeal** in Google's developer guidance. Record
   the case number and outcome. Retest the same APK and installer path on
   the affected device before reporting a resolution.
   [Google's appeal form](https://support.google.com/googleplay/android-developer/contact/protectappeals)

## Appeal text

> Please review the Play Protect warning shown when installing WAView
> (`dev.waview.app`, 0.3.8, version code 13). WAView is an offline, user-controlled
> archive for WhatsApp and WhatsApp Business notification previews on the
> owner's device. Android notification access is essential to this feature.
> The app discloses the data and purpose before opening Android settings
> and starts capture only after Android grants access. The listener ignores
> other packages before reading contents. The app has no internet permission
> or automatic transmission. Users can pause or revoke access and delete
> local copies. Please review the attached APK identity, warning, and consent
> flow.
