# WAView privacy policy

WAView stores data on your Android device. It has no internet permission,
account service, analytics, advertising, or automatic upload. Android's app
backup is disabled for WAView. The data stays in WAView's app-private storage
until you explicitly export or save a copy.

## Data and permissions

- Android notification access can deliver notifications from multiple apps.
  WAView filters by the WhatsApp and WhatsApp Business packages before
  extracting previews or attachment URIs. Saved items can include chat and
  sender names, message text, timestamps, and copies of available attachments.
- The media archive is opt-in. It uses Android's read grant for the folder
  you choose. WAView scans supported photo and video directories inside it and
  saves its own copies. [Android document and folder access](https://developer.android.com/training/data-storage/shared/documents-files)
- Imports read the chat ZIP or encrypted backup you select. Exports and
  **Save media** write to the destination you choose with Android's picker.
  A selected provider may sync that destination. JSONL exports and individually
  saved media are readable files. WAView also offers passphrase-protected
  backups. [Encrypted backup guide](docs/BACKUP.md)

## Your controls

- **Settings → Privacy → Pause capture** stops automatic notification capture
  and media archiving. Existing history, manual imports and exports, and any
  retention policy you enabled remain available. The pause is remembered
  across restarts. After you resume, the archive may copy eligible files
  that are still in the authorized folder, and a new notification can contain
  earlier message previews.
- **Revoke notification access** opens Android's permission screen. Turn off
  access for WAView there. Archive permission is separate. Use **Settings →
  Media archive → Revoke folder access** to release that folder grant. Both
  actions preserve saved history. [Android notification listener settings](https://developer.android.com/reference/android/provider/Settings#ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
- **Turn on app lock** uses Android's supported biometrics or device screen
  lock to protect the dashboard, media viewer, and file exports. WAView stores
  the on/off setting. Android handles biometric and credential input. App lock
  leaves capture running and uses the same app-private storage as before.
- **Keep forever** is the default retention policy. You can preview and opt
  into age-based cleanup under **Settings → Storage**, or delete all local
  history and copies with confirmed **Clear data**. Files you exported
  separately are managed at their chosen destinations.

WAView's opt-in diagnostics use fixed outcome labels, counts, and durations.
For support, share a synthetic reproduction and your Android version through
[GitHub issues](https://github.com/Megbrain-983/WAView/issues).
