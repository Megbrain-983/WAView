# WAView verification

## Stage 6A automated suite

Run these commands from the app source directory. The device command accepts
an ADB serial if more than one target is connected.

```bash
bash tests/check-dashboard.sh
bash tests/check-media.sh
bash tests/check-device-media.sh [serial]
```

| Area | Checks |
|---|---|
| Host dashboard | Conversation identity, literal substring search, cursor paging, gallery filters, setup states, and theme contrast |
| Host media and backup | File validation and copy limits, encrypted backup round trip, wrong password, tamper, truncation, and staging failure |
| Android persistence | Synthetic SQLite versions 1–3 migrate to version 4. Retention preserves shared files. Recovery removes interrupted staging and safely retries a failed clear. |
| Android capture | Synthetic notifications and provider reads cover denied and expired URIs, burst overflow, duplicate replay, cancellation, pause, and restart. |
| Android interface | Notification access required state, search, gallery filters, theme recreation, saved video play/pause/resume, and direct launch after updating an installation with the legacy app-lock setting enabled. |
| Signed Android update | The runner seeds the isolated package, installs a signed APK with its version code increased by one, and checks that rows, attachment bytes, and privacy settings survive. |

The fixture uses the production Java code, generates synthetic data, and runs
as `dev.waview.probe` with a disposable local signing key. The standard run
updates between fixture version codes using the current source. Pass
`--from-ref` to seed data with an older source revision and then update to the
current source. The older revision must compile with the current probe.

```bash
bash tests/check-device-media.sh [serial] --from-ref d6d5242
```

Legacy SQLite migrations are exercised separately. The production package and
its saved history are outside this runner. A release-to-release update with
the production signing key remains a separate check.

The six-second silent H.264 fixture is generated from a GStreamer test pattern.
To regenerate it from the repository root, use the command below.

```bash
gst-launch-1.0 -q videotestsrc pattern=ball num-buffers=60 ! \
  video/x-raw,format=I420,width=96,height=64,framerate=10/1 ! \
  x264enc speed-preset=ultrafast tune=zerolatency ! \
  video/x-h264,profile=baseline ! mp4mux ! \
  filesink location=tests/probe/assets/playback.mp4
```

## Stage 6B compatibility matrix

| Runtime | Automated status |
|---|---|
| Android 11 (API 30), minimum supported | Pending device or emulator |
| Android 15 (API 35), Moto G84 5G | Host checks, Android suite, real MP4 playback, and signed synthetic update passed, including an update from source revision `d6d5242` |
| Android 17 QPR2 (SDK 37.2), latest stable as of December 2026 | Pending device or emulator. [Android Developers release announcement](https://developer.android.com/blog/posts/android-17-qpr-2-is-live-in-aosp) |

Run the same device command on each runtime and record its model, SDK, and
pass/fail result. The current host has the Android SDK build tools and a USB
Moto G84. It has no installed AVD images or KVM device, which the supported
hardware-accelerated emulator configuration on Linux requires.
[Android Emulator acceleration on Linux](https://developer.android.com/studio/run/emulator-acceleration)

### Manual checks still open for this stage

Use a consenting contact and synthetic test messages and media.

1. Grant notification access, send a test preview, revoke the permission,
   verify that WAView's status changes, and confirm a new preview only saves
   after access is restored.
2. Select an archive folder in Android's picker. Check capture with the screen
   off, then revoke folder access and confirm existing copies still open.
3. Reboot the phone and verify the listener reconnects and retains previous
   previews. Check that the next live preview arrives.
4. Save a synthetic file through the system picker and verify the output.
5. With TalkBack and enlarged text, navigate Chats, Media, Settings, and the
   viewer. Check focus order and control labels for search, playback, and
   permission actions.

## WAView 0.3.8 release verification

- The host dashboard, media and encrypted backup suites passed.
- The Android probe passed on a Moto G84 5G (Android 15, API 35), including
  synthetic notification capture, media recovery, archive and privacy
  behavior, and a signed fixture upgrade from source revision `f380b97`.
  The setup probe verified that Cancel stays in WAView and Agree opens the
  Android notification settings path.
- On the Moto G84, Android accepted a production-signed in-place upgrade
  from WAView 0.3.7 (version code 12) to 0.3.8 (version code 13). The existing
  app data directory was retained and the app launched.
- The production APK passed alignment, APK Signature Scheme v3, certificate
  fingerprint, signing lineage, package, permission and version checks.
  The verification script rejected a development signer and a mismatched tag.
- Install and launch passed on fresh Android 13 (API 33) and Android 15 (API 35)
  emulators using the exact signed draft APK. The draft checksums matched for
  both filenames. [GitHub Actions run](https://github.com/Megbrain-983/WAView/actions/runs/48996985771)

A live WhatsApp test message and photo were captured and archived on the
Moto G84 using the production-signed candidate. Real notification and media
folder revocation still need the manual checks above. On a separate Android
16 phone, a user reported that Play Protect blocked installation of the
published 0.3.8 APK downloaded from GitHub. The exact warning and installer
app are pending for that device. A separate reinstall of the verified APK
from Chrome Downloads on the Android 15 Moto G84 reproduced the Play Protect
sensitive-data block before installation completed. [Play Protect appeal](PLAY_PROTECT.md)

## WAView 0.3.9 candidate

Host dashboard, media and backup checks passed. The Android probes compiled,
and the local APK passed production signature verification. The Android
suite also passed on the Moto G84 5G with Android 15 (API 35), using a signed
upgrade of the isolated fixture from source revision `e0e8fa9`. The
runtime checks included preserving the bytes of a corrupted SQLite
database. [Release readiness and manual checks](RELEASE_READINESS_0.3.9.md)
