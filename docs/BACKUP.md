# Encrypted local backup

Open **Settings → Import and export → Create encrypted backup**, choose a
destination in Android's file picker, and enter the same passphrase twice.
Use at least 12 characters and keep the passphrase somewhere you can retrieve
it. WAView does not store it. The picker may include cloud document providers.
Choose an on-device folder if you want the encrypted file to stay on the phone.

Use **Restore encrypted backup** and select the `.wvb` file. Restore requires
empty WAView history and preserves saved preview text, timestamps, sources,
and available attachment bytes. Shared attachments remain shared. The file
does not include permissions, folder grants, archive baselines, or app
preferences. Limits are 250,000 saved items, 100 MiB per attachment, and 2 GiB
of unencrypted contents. Restore needs space for private staging and the
restored files.

## Format and recovery

Format version 1 starts with `WAVIEWB1`, a fresh 16-byte salt, and a fresh
8-byte nonce prefix. PBKDF2-HMAC-SHA-256 uses 600,000 iterations to derive a
256-bit AES key. Each record has a 4-byte big-endian length, ciphertext, and
a 16-byte AES-GCM tag. Its nonce uses the prefix and the 4-byte record number.
Its authenticated data includes the header, record number, and record length.
An authenticated zero-length record terminates the stream. The app uses
Android's JCA implementation for these primitives.
[Android cryptography guidance](https://developer.android.com/privacy-and-security/cryptography)
· [OWASP PBKDF2 guidance](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html)

The encrypted payload contains length-prefixed preview fields and numbered
attachments. Device-specific file paths are never serialized. Restoration
authenticates the entire stream into private cache before opening a database
transaction. The transaction publishes the rows only after the payload parses
and attachment writes succeed. Failed restoration rolls back rows and removes
its new files. Startup recovery handles staging and orphaned files left by
process termination. This protects the exported backup. WAView's live SQLite
store and private staging use Android app-private storage.

## Verification

`bash tests/check-media.sh` covers round trips, wrong passphrases, tampered
headers and chunks, truncation, trailing data, size limits, and a failed staging
write. The isolated Android probe compares restored row counts and
attachment hashes, checks shared references and nonempty-store rejection,
and injects a storage failure after a restore transaction begins. The
system picker with real document providers and real disk exhaustion still
require manual verification.
