# WAView

**[Download APK for Android 11 and newer](https://github.com/Megbrain-983/WAView/releases/latest/download/WAView.apk)** · [Release notes and checksums](https://github.com/Megbrain-983/WAView/releases/latest)

A small, offline Android app that archives WhatsApp notification previews on your own phone.
It uses Android's notification listener and private SQLite storage. The system delivers
events when notifications change, so the phone can continue capturing while your laptop
is switched off. There is no cloud service, polling loop, root access or WhatsApp login.

## Install on your phone

Play Protect blocked the GitHub APK on a Moto G84 running Android 15.
A separate Android 16 device also had a reported block.
[Known limitation and appeal status](docs/PLAY_PROTECT.md)

1. Tap **Download APK** above from your Android phone. Open **WAView.apk** in your browser's downloads and tap **Install**. If Android asks for permission to install apps from that source, grant it for this installation and turn it off afterward.
2. If Play Protect blocks installation, stop and report the exact warning, phone model and Android version in [GitHub issues](https://github.com/Megbrain-983/WAView/issues). Keep Play Protect enabled. Some devices may also restrict notification access after installation. Capture requires Android to allow it. [Play Protect guidance](https://developers.google.com/android/play-protect/warning-dev-guidance)
3. Open WAView and tap **Check setup → Enable access**. Read the disclosure, choose **Agree and open settings** if you want capture, and enable **WAView message capture** in Android settings. Return to WAView and look for **Capture active**. You can also use the app for manual imports with capture off.

For an update, install the new APK over WAView. Version 0.3.8 carries signing lineage for the original WAView certificate. If Android rejects the update due to an incompatible certificate, keep your existing installation and make an [encrypted backup](docs/BACKUP.md) before considering a move. Uninstalling deletes the app’s private history.

WAView processes WhatsApp and WhatsApp Business previews and available attachments in private app storage. Use **Settings → Privacy** to pause capture or revoke notification access. See the [privacy policy](PRIVACY.md), [security reporting](SECURITY.md), and [threat model](docs/THREAT_MODEL.md).

## Behavior and limits

- WAView stores text exposed by notifications, including group-chat previews where available.
- When a WhatsApp notification exposes an attachment URI, WAView copies it into private app
  storage and displays image previews or a media type label. Android and WhatsApp do not
  expose every attachment to notification listeners.
- Use **Import ZIP** to load a WhatsApp chat export containing its transcript and media.
  Import accepts up to 250 MiB per archive, 20 MiB for the transcript and 25 MiB per attachment.
  WAView keeps its own copies of referenced attachments, reports missing files, and skips
  a ZIP that was already imported. If the date order is ambiguous throughout the transcript,
  import uses the phone's date order.
- It preserves saved previews when the notification disappears or is changed.
- It does not recover messages that were never exposed to the listener.
  Hidden previews, muted chats, foreground chats, missing notifications, media, and
  disconnected listeners may produce incomplete results.
- A notification disappearing does not establish that a sender deleted the message.
  The UI therefore labels every entry as a saved preview.
- Current visible notifications can be captured again on listener reconnect, including
  after a clear. A repeated notification with a different timestamp can create a duplicate.
- The listener normally reconnects under Android's control after a restart, but device
  power management and permission settings can affect availability.
- Chats shows the number of saved previews, space used by attachment files, and
  when WAView last saved a WhatsApp preview. Settings also shows archive entries.
- In **Media**, filter by type and choose **Saved files** or **Unavailable**.
  The filters use the current state of the files, including missing or empty
  copies. Tap **Load more** for older results. Export includes all saved rows.
- Choose **Light**, **Dark**, or **AMOLED** under **Settings → Appearance → Theme**.
  WAView remembers your choice. AMOLED uses a black background.
- **Settings → Storage** shows database, attachment, and cache sizes. Under
  **Storage retention**, **Keep forever** is the default. The 30-, 90-, and
  365-day policies preview the saved previews, archive entries, and attachment
  files affected before you confirm. Age is measured from when WAView saved
  each item, including when a chat was imported. A shared attachment stays
  while any retained item references it.
- An enabled policy removes eligible WAView copies immediately and checks daily
  as Android allows. WAView also checks on launch if cleanup is due. This
  changes WAView's own history and copies. Database pages freed by deletion can
  be reused by SQLite, so the database file size may stay the same.
- **Settings → Import and export** can create a passphrase-protected backup of
  saved history and media and restore it into empty WAView history. See the
  [encrypted backup guide](docs/BACKUP.md) for instructions and limits.
- The JSONL export is unencrypted text and includes media availability/type metadata; it does
  not bundle media files. Keep exports private and delete copies you no longer need.
- Tap **Save media** on an attachment to copy the file WAView stored to Downloads or
  another folder you choose. The saved file contains the bytes WhatsApp exposed
  or that you imported from a ZIP or archived from the media folder. A notification that supplied only a label
  has no file to save.
- Open a saved photo or video from **Media** or its conversation. The photo
  viewer fits the image to the screen. The video viewer opens paused and offers
  play, pause, and seeking. **Save media** copies the stored attachment as it is.

## Automatic media archive

Tap **Settings → Media archive → Choose folder**, then select the WhatsApp **Media** folder
that contains **WhatsApp Images** and **WhatsApp Video**. On many Android phones
this is under **Internal storage → Android → media → com.whatsapp → WhatsApp**.
The system folder picker must allow that folder. Wait for **Archive active**
before testing. WAView skips files already in the folder when you enable the
archive. It copies newly downloaded photos, videos, documents, audio and
voice notes, GIFs, and stickers from supported folders, skipping hidden
entries and **Sent** folders. If your archive was already enabled, choose
the same **Media** folder again to include the additional attachments.
Incoming WhatsApp
notifications prompt a check when notification access is enabled. Android also
schedules background checks, which can be delayed. You can check immediately
from **Media archive → Check now**.

Archived files appear under **WhatsApp media archive** and can be copied out
with **Save media**. Archived attachments keep their original file bytes.
GIFs may be stored by WhatsApp as MP4 clips. Saved documents and voice notes
can be opened in another app after export. The archive accepts up to 100 MiB per file and 1 GiB total.
The settings dialog shows the last check and any problem. Turning archiving off
retains copies already saved. **Clear** removes WAView history and copies and
turns archiving off. WAView must finish a copy before WhatsApp removes the file.

## Build from a terminal

On Ubuntu, install a JDK and basic tools once:

    sudo apt update
    sudo apt install openjdk-21-jdk unzip zip curl

Then run the build with automatic SDK provisioning:

    bash build.sh --setup

The script uses an existing SDK when available, or downloads the official Android
command-line tools, checks the published SHA-256 digest, and installs API 35,
build-tools 35.0.0 and platform-tools. Accept SDK licenses when prompted. SDK files
are placed in ANDROID_SDK_ROOT, ANDROID_HOME or ~/Android/Sdk (in that order).
Future builds only need:

    bash build.sh

If SDK setup fails, you can retry separately with `bash setup-sdk.sh`. A build
replaces the final APK only after compilation, signing and signature verification.

APK: build/WAView.apk

Install via USB (with USB debugging enabled) if desired:

    bash build.sh && adb install -r build/WAView.apk

The build script uses aapt2, javac, d8, zipalign and apksigner. It creates a local
development key unless you explicitly set `WAVIEW_KEYSTORE` to an existing development
keystore. Android requires compatible certificates for in-place updates. See
[production signing and release](docs/RELEASE.md) for the release build.

## Optional Ubuntu viewer

Tap Export in WAView, save the JSONL file to your device, and copy it to Ubuntu.
Use Python 3 with no additional packages:

    python3 tools/waview.py waview-previews.jsonl
    python3 tools/waview.py waview-previews.jsonl --search assignment --limit 50

The terminal reads the explicit export and reports available media metadata. The phone
captures independently.

## Verification

See the [testing matrix](docs/TESTING.md), [implementation roadmap](docs/IMPLEMENTATION_PLAN.md) and the
[media reliability baseline](docs/MEDIA_BASELINE.md) for test coverage,
the isolated Android probe, and remaining phone checks.

The build uses Android API 35 and verifies the signed package with apksigner.
Run `bash tests/check-media.sh` to check the copy limit and detect missing or empty
attachment files without a phone, and verify the viewer's file and image limits.
Run `bash tests/check-dashboard.sh` to exercise the conversation, search, history,
attachment and setup test queries against synthetic SQLite fixtures.
Add `--benchmark` to compare query latency on 10,000 and 100,000 synthetic rows.
Use `bash tests/check-device-media.sh --benchmark` for the synthetic phone
benchmark. The [benchmark results](docs/BENCHMARKS.md) describe the workloads,
measurements and limits.

Open **Check setup** from Home or Settings to see notification access, the
listener connection, folder access and the archive's latest check. Start a
text test, copy its phrase and have a consenting contact send it while the
WhatsApp chat is closed. WAView checks its own new notification previews for
the phrase. For the photo test, start the test before receiving and downloading
an ordinary photo, then tap **Check now** and confirm the expected archived
file. Visit **Media** after the sender deletes that test message and use
**Save media** to verify that the file remains available.

On a phone, check the three navigation tabs, open a conversation, and search
for a term from an older message. Rotate or recreate the activity and check
that the selected screen, search, and scroll position are restored. Test the
search keyboard on a small display, and try large text and TalkBack. Verify that
the status card distinguishes access disabled, enabled but waiting, and
connected, and that only Settings offers **Clear data**.

To check capture on a device, install with `adb install -r build/WAView.apk`, open
WAView and verify it says **Capture active**. With the WhatsApp chat closed, ask
a consenting contact to send a unique text message, a small photo with and
without a caption, a document, a short video and a voice note. For each, check
whether a notification appeared, what WAView saved and whether a photo thumbnail
appears. Check that a repeated notification can fill in a missing attachment
and that a saved image survives a notification dismissal and app restart.
Try a separate synthetic export ZIP to check import, photo display and repeat
import detection.

For the automatic archive, select the folder with an existing test photo
already present and check that it is skipped. Receive a new photo and video
from a consenting contact, wait until both appear in the archive, then delete
the messages for everyone and use **Save media** to verify the copies open.
Check that repeat scans and a reboot do not duplicate files. Revoke folder
access and verify the dialog reports it, then grant access to the same folder
and check that archiving resumes. Revoke folder access and confirm that prior
copies remain. Exercise **Clear** on a test installation where history can be
discarded.

If capture still fails, enable diagnostic messages from your Ubuntu terminal:

    adb shell setprop log.tag.WAViewMedia DEBUG
    adb logcat -v time -s WAViewMedia:D

Diagnostics report counts, attachment presence, copy results, and thumbnail
decoding. Use `adb shell setprop log.tag.WAViewMedia INFO` when finished. A
notification with no exposed attachment URI can still produce a saved text
preview. The diagnostic presence of a picture extra alone does not identify
an original WhatsApp attachment.
