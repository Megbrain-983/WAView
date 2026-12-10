# Stage 1A media baseline

WAView can copy a readable attachment URI exposed by a notification or a file in a user-authorized archive folder. These sources have different timing and access constraints. A preview with no readable media stays available as text when the notification supplies text.

## Reproduction matrix

| Scenario | Reproduction and expected result | Classification |
|---|---|---|
| Readable notification URI | The device probe builds a MessagingStyle notification, parses it through WAView, and copies known bytes through a synthetic content provider. The saved bytes must match. | Supported path |
| Omitted URI | The same notification fixture omits its URI. Text remains available without a media path. | Platform input limit |
| Denied or unavailable content | The provider throws a permission or file-not-found error. WAView returns a preview without a saved file. | Provider access or availability limit |
| Empty content | A provider returns a zero-byte file. The notification copy is rejected. The archive test also checks the explicit empty outcome. | Incomplete input |
| Archive content changes during copy | The host check exercises the production length and post-copy metadata guards with synthetic values. The candidate is rejected as changed. | Retryable input |
| Expiration behind bulk work | The device probe holds the same executor used by import and export with a latch, enqueues eight notification copies, expires the provider content, and releases the queue. The same URI works before expiration, and all queued attempts return unavailable. | Reproduced queue coupling. The fixture controls expiration. Real grant duration is still unmeasured. |
| Actual notification grant and folder picker | Use a synthetic conversation in WhatsApp and WhatsApp Business and a test-only folder. Record the diagnostic outcomes after delivery, dismissal, grant revocation, and restart. | Physical integration still pending |

## Running checks

- `bash tests/check-dashboard.sh` and `bash tests/check-media.sh` run host checks.
- `bash tests/check-device-media.sh [adb-serial]` builds, signs, and installs the isolated `dev.waview.probe` package and runs Android instrumentation. The probe has its own storage and disposable signing key. It exercises the Android parser and provider read path without posting into the live listener, changing its app allowlist, touching WAView data, or granting notification access to the fixture.
- The provider simulates denial and expiration. The bulk task simulates queue occupancy so test timing does not depend on the size of a real ZIP or export.

The dashboard and media host checks, signed APK build and verification, and
Android probe passed for Stage 1A. On the Moto G84 running API 35, the last
copy in the eight-item burst waited 152 ms in a run with a deliberate 150 ms
bulk-task hold. This measures the synthetic queue, whose hold and expiration
were controlled by the test. The production installation was untouched.

## Diagnostics

`WAViewMedia` structured records contain source, fixed outcome code, and monotonic durations in milliseconds. They exclude messages, sender and chat names, raw URIs, paths, and exception text. For notifications, `wait_ms` includes time before the individual copy begins on the shared executor. For the archive it includes scheduling and debounce. Archive elapsed time is measured from the start of the scan. Notification `COPIED` describes copying the attachment bytes. A later database failure is reported separately.

## Stage 1B regression

Notification media uses a dedicated copy worker with eight outstanding
attachments, including copies waiting to be saved. The newest attachments
within a notification take priority. Overflow keeps the text preview and
records `QUEUE_FULL`. Complete copies are staged privately and published
through the existing serialized database writer. When the writer sees a copy
already saved for an exact replay, it discards the staged duplicate.

The Android probe now expects eight copies to read the fixture while the
storage queue is still held. It verifies text fallback at capacity, distinct
rows for changed timestamps, exact replay deduplication, cancellation before
publication, and successful capture in a new session. A second instrumentation
run after force-stopping only the probe verifies stored media and removal of an
interrupted staging file. The host suite checks cancellation during an archive
copy. Archive scans check the active folder session and grant at publication.
An Android job stop invalidates job-only work while independent requests can
continue.

The probe simulates grant loss and delivery. Actual WhatsApp and WhatsApp
Business listener grants, the Android folder picker, physical-device reboot,
and OS-driven job stops still need manual verification.

## Stage 1C recovery

Startup and Refresh reconcile the private media and archive directories on the
serialized storage executor. Recovery checks every database file reference,
preserves shared files and unknown filenames, and removes recognized WAView
orphans and abandoned import ZIPs. The notification and archive workers own
their separate staging directories. Cleanup does not edit history rows.

The gallery distinguishes an unavailable attachment, a missing saved file,
and an empty saved file. The viewer reports incomplete or malformed photos
when Android identifies them, and gives a separate unsupported-video message
when the platform reports that condition. Existing file bytes remain
exportable when the viewer cannot decode them.

Reimporting the identical ZIP can repair missing or empty copies while
preserving original messages and their timestamps. A repair matches the
original rows and rolls back as a batch on failure. The archive can retry
a missing or empty saved file when the same source document is still eligible.

The synthetic Moto G84 probe exercises failed ZIP publication, retry with a
shared attachment, archive row repair, startup orphan cleanup, and retrying
Clear data after a file deletion failure. All destructive cases run inside
the isolated probe package. Device codec behavior on real media and live
folder-provider retries still need manual verification.
