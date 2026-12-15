# WAView 0.3.9 release readiness

**Hold public release.** The local candidate passes host and signing checks.
Production installation, upgrade, and the Play Protect outcome remain open.

## Verification

| Status | Check | Evidence |
| --- | --- | --- |
| Passed | Dashboard regression suite | Conversation identity, search and paging, media filters, storage totals, and setup states. |
| Passed | Media and backup host suites | Copy limits and stored-file states. Encrypted round trip, wrong passphrase, tampering, truncation, and injected staging write failure. |
| Passed | Android probe compilation | All instrumentation sources compiled against API 35, including the damaged-database test. |
| Passed | Production signing and static upgrade compatibility | Version code 14 follows 13. Package `dev.waview.app`, target SDK 35, min SDK 30. Both APKs verified at API 30 with the pinned production certificate and signing lineage. Candidate alignment, v3 signature, manifest, tag version, permissions and non-debuggable status passed. |
| Passed | Source and APK security audit | Only the launcher is exported. Only boot-completion permission is requested. The listener filters for WhatsApp and WhatsApp Business before reading previews. Android consent, pause, revoke and folder access controls remain in place. |
| Failed on 0.3.8 | Public APK from Chrome Downloads | Confirmed Play Protect block on Android 15. An Android 16 block was also reported. See [Play Protect evidence and appeal](PLAY_PROTECT.md). |
| Unverified | Candidate clean install, production in-place upgrade and affected-device Play Protect retest | ADB reported no connected device, and the host has no emulator images or KVM. Historical 0.3.8 results are in [TESTING.md](TESTING.md). |
| Unverified | Android regression probes and capture lifecycle | Runtime corruption preservation, duplicate replay, media decode, concurrent operation, low space, reboot, screen-off, process death and OS revocation need device verification. |
| Unverified | Device memory, ANRs, frame timing, battery and swipe jank | No new device measurements. |
| Unverified | Hosted CI | The main and pull request workflow was added. Its host commands passed locally. |

The candidate is under `build/release/WAView.apk` (local only). Its SHA-256
is `e59a603b6a6b285ebbb65ec9e55d2f676a1f2c147bdb716f5a7d7172423a948c`.
A future build may have a different APK digest. The signing certificate
SHA-256 is `e37c4cbf4c2c36fdfc2b2a6f7de7216370ac5bb2f25ea505ff45a1a6e157970a`.

## Benchmark comparison

Host SQLite 3.45.1, 20 warm samples per query. Times are p50 / p95 in ms.
The historical columns compare against Stage 3A in [BENCHMARKS.md](BENCHMARKS.md).
The comparison spans intervening SQL changes. v0.3.9 skips stale dashboard
requests before SQL starts, which this harness does not measure.

| Dataset and query | Stage 3A | 0.3.9 |
| --- | ---: | ---: |
| 10k Home | 13.42 / 13.98 | 6.53 / 6.58 |
| 10k search | 5.59 / 7.15 | 10.64 / 11.26 |
| 10k first history page | 0.13 / 0.14 | 0.25 / 0.28 |
| 10k deep history page | 0.13 / 0.14 | 0.25 / 0.26 |
| 100k Home | 141.34 / 143.97 | 7.91 / 8.28 |
| 100k search | 16.60 / 19.24 | 31.40 / 32.59 |
| 100k first history page | 0.13 / 0.14 | 0.26 / 0.29 |
| 100k deep history page | 0.13 / 0.14 | 0.26 / 0.28 |

## Device verification before release

1. With Play Protect enabled, try the APK through the normal installer on
   the minimum and latest supported Android versions available for testing.
   Repeat on the phone that showed the original warning. If blocked, record
   its OS build, region, installer, warning and candidate hash for the appeal.
2. On a test device with WAView 0.3.8, seed a synthetic chat and attachment,
   create an encrypted backup, and install over the existing app. Verify
   history, attachment bytes and privacy settings. Keep the existing
   installation if Android rejects the update.
3. Run `bash tests/check-device-media.sh <serial>` for the isolated Android
   regression suite. On a spare device or emulator, repeat with low free
   space and confirm failed operations preserve existing previews and files.
4. Grant notification access and select a synthetic media folder. With
   consent, send test WhatsApp and WhatsApp Business previews and media.
   Repeat with the screen off and after reboot and ordinary process death.
   Revoke notification access and folder access separately. Verify new
   records stop through the revoked source and saved records still open.
5. Run `bash tests/check-device-media.sh <serial> --benchmark` on the Moto G84.
   Compare with Stage 5B. Record frame timing while swiping during search
   and media loads, plus PSS, ANRs and battery behavior.
