# WAView 0.3.9 release readiness

**Hold public release.** The local candidate passes host and signing checks.
The isolated Android suite passed on the Moto G84 5G. Play Protect blocked
the production candidate during an attempted upgrade on that phone.
Production clean installation and upgrade compatibility remain unverified.

## Verification

| Status | Check | Evidence |
| --- | --- | --- |
| Passed | Dashboard regression suite | Conversation identity, search and paging, media filters, storage totals, and setup states. |
| Passed | Media and backup host suites | Copy limits and stored-file states. Encrypted round trip, wrong passphrase, tampering, truncation, and injected staging write failure. |
| Passed | Android probe compilation | All instrumentation sources compiled against API 35, including the damaged-database test. |
| Passed | Production signing and static upgrade compatibility | Version code 14 follows 13. Package `dev.waview.app`, target SDK 35, min SDK 30. Both APKs verified at API 30 with the pinned production certificate and signing lineage. Candidate alignment, v3 signature, manifest, tag version, permissions and non-debuggable status passed. |
| Passed | Source and APK security audit | Only the launcher is exported. Only boot-completion permission is requested. The listener filters for WhatsApp and WhatsApp Business before reading previews. Android consent, pause, revoke and folder access controls remain in place. |
| Failed on 0.3.8 | Public APK from Chrome Downloads | Confirmed Play Protect block on Android 15. An Android 16 block was also reported. See [Play Protect evidence and appeal](PLAY_PROTECT.md). |
| Passed | Android regression probes and isolated upgrade | Moto G84 5G, Android 15 (API 35). Both instrumentation runs exited successfully with an upgrade from source revision `e0e8fa9`. Coverage included database corruption preservation, duplicate replay, media decode and playback, interrupted copies, permission disclosure, pause and resume, process restart, and persisted synthetic data. The first UI attempt could not see the app. The notification shade had focus when checked, and the full rerun passed after closing it. |
| Failed on 0.3.9 | Play Protect check from Files → Downloads | Tester reported “App blocked to protect your device” on the Moto G84. ADB verified the candidate file and confirmed 0.3.8 (code 13) remained installed. [Appeal evidence](PLAY_PROTECT.md) |
| Unverified | Candidate clean install and production upgrade data retention | The attempted upgrade stopped at Play Protect. The installed 0.3.8 APK hash differed from the public 0.3.8 artifact. Minimum and latest supported runtime checks are still pending. |
| Unverified | Live capture lifecycle | Low free space, reboot, screen-off, ordinary process death and actual OS permission revocation still need live WhatsApp verification. |
| Measured | Device performance | Cold launch, PSS, query latency, search layout and synthetic capture CPU measured on Android 15. Battery drain, frame timing and long-running ANR behavior remain unverified. |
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

### Moto G84 5G comparison

Compared with Stage 5B on the same device model using the existing probe.
The phone was USB-powered at 31.9 °C. The signed APK measured 278,828 bytes.
Times are p50 / p95 in ms, except resident memory.

| Metric | Stage 5B, 10k | 0.3.9, 10k | Stage 5B, 100k | 0.3.9, 100k |
| --- | ---: | ---: | ---: | ---: |
| Cold initial display | 528.5 / 700 | 343.5 / 467 | 374 / 549 | 334.5 / 363 |
| Resident PSS, median MiB | 63.4 | 65.7 | 63.3 | 66.0 |
| Home query | 6.62 / 6.76 | 6.53 / 7.17 | 29.33 / 29.71 | 29.42 / 30.39 |
| Search query | 20.06 / 20.43 | 20.12 / 20.45 | 90.95 / 95.43 | 88.73 / 90.26 |
| First history page | 0.60 / 0.63 | 0.53 / 0.60 | 0.73 / 0.84 | 0.56 / 0.67 |
| Deep history page | 0.61 / 0.66 | 0.56 / 0.64 | 0.74 / 0.82 | 0.60 / 0.66 |
| Search input to pre-draw | 248.84 / 301.33 | 217.22 / 244.32 | 298.74 / 372.75 | 300.75 / 318.59 |

The two 15-second capture bursts used 221 and 203 ms of process CPU versus
410 and 289 ms in Stage 5B. Idle windows used 50 and 0 ms versus 9 and 2 ms.
This single run spans intervening changes and cannot isolate their effects.
The resident-memory medians rose by 2.3–2.7 MiB. Instrumentation verified
swipe behavior but did not measure frame timing or battery drain.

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
5. Record frame timing while swiping during search and media loads, and
   measure ANRs and battery drain in a longer unplugged session. The device
   benchmark above covers the synthetic workload.
