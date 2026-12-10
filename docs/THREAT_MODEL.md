# WAView threat model

| Boundary | Protection |
|---|---|
| Other apps on the device | Saved previews, attachment copies, and staging use app-private Android storage. UI refreshes stay in the WAView process. |
| Notification delivery | WAView checks the source package before parsing extras. Capture checks its permission, connection, and pause state before saving. Pause invalidates queued publication. |
| Document and archive providers | Reads and writes use Android's user-granted URI access. Archive scans check the current folder session and grant before publication. Raw provider exception text stays out of the UI and diagnostics. |
| Malformed ZIPs, oversized media, and interrupted restores | File and entry limits, staged copies, and SQLite transactions bound imports and prevent partial history publication. Encrypted backups authenticate all records before restoring. |
| Exports and backups | Users choose the destination. JSONL and individual media files carry their contents in readable form. Encrypted backups protect their contents with a passphrase. |
| Signing and distribution | APKs are signed with the existing local identity. The signing key and real user data stay out of Git. Android checks signing identity for app updates. |

WAView relies on Android's device lock and app isolation for live data. Someone
with access to the unlocked app can read saved history. Root, operating-system
compromise, or an enabled accessibility service can expose data depending on the
access available. The privacy pause applies to future automatic capture. It
preserves already saved data and can be resumed. [Android app privacy guidance](https://developer.android.com/privacy-and-security/security-tips)

Stage 4A tests cover persisted pause across a process restart, queued-work
cancellation, resume, internal-only refresh delivery, and redaction of raw
provider error messages using the isolated test app. Live Android revocation
and folder-provider behavior still require a device check with the user's
permission grants.
