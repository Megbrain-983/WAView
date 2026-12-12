## WAView 0.3.8

- First production-signed GitHub release. Existing builds signed with the
  original WAView certificate can upgrade in place through signing-key rotation.
- WAView explains what notification access reads and saves before opening
  Android settings.
- WAView also includes tab and media swipes, photo zoom, and deletion
  of individual saved entries.

### Install

On Android 11 or newer, tap **WAView.apk** under **Assets**, open the downloaded
file, then tap **Install**. Install over a compatible copy to keep your history.
Android may ask permission for the browser or file manager to install the file.
If Play Protect blocks the installation, leave it enabled and report the
warning with your phone model and Android version. [Install guide](https://github.com/Megbrain-983/WAView#install-on-your-phone)

`WAView-v0.3.8.apk` contains the same bytes as `WAView.apk`.
`SHA256SUMS.txt` contains both SHA-256 checksums.

### Known installation issue

Play Protect blocked the GitHub APK on a Moto G84 running Android 15.
A separate Android 16 device also had a reported block. Keep
Play Protect enabled and send the exact warning, phone model, and installer
app when reporting this issue.
[Play Protect appeal and status](https://github.com/Megbrain-983/WAView/blob/main/docs/PLAY_PROTECT.md)
