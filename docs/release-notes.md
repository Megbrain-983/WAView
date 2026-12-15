## WAView 0.3.9

- Preserves damaged history database files for recovery and prevents
  automatic orphan cleanup from treating the corresponding attachments
  as unreferenced after database replacement.
- Skips dashboard reads that become stale while queued, reducing
  unnecessary work on the executor that saves new messages.
- Includes the updated interface and WhatsApp media archive support
  for documents, audio, voice notes, GIFs, and stickers.

### Install

On Android 11 or newer, tap **WAView.apk** under **Assets**, open the downloaded
file, then tap **Install**. Install over a compatible copy to keep your history.
Android may ask permission for the browser or file manager to install the file.
If Play Protect blocks the installation, leave it enabled and report the
warning with your phone model and Android version. [Install guide](https://github.com/Megbrain-983/WAView#install-on-your-phone)

`WAView-v0.3.9.apk` contains the same bytes as `WAView.apk`.
`SHA256SUMS.txt` contains both SHA-256 checksums.

### Known installation issue

Play Protect blocked the GitHub APK on a Moto G84 running Android 15.
A separate Android 16 device also had a reported block. Keep
Play Protect enabled and send the exact warning, phone model, and installer
app when reporting this issue.
[Play Protect appeal and status](https://github.com/Megbrain-983/WAView/blob/main/docs/PLAY_PROTECT.md)
