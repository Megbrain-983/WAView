# WAView implementation plan

## Project baseline

WAView 0.3.7 is a Java Android app for API 30 and newer. It uses API 35 tooling, shell scripts, SQLite schema v3, app-private attachment files, and the system document picker. The dashboard, search, conversation history, gallery, viewer, setup checks, notification listener, opt-in folder archive, ZIP import, and JSONL export are implemented. The APK has no internet permission.

The audit at `d973eb7` verified the existing host tests, a signed 152,047-byte APK, the existing public GitHub remote, and exact replay deduplication. Earlier Moto G84 checks covered launch, navigation, search, rotation, and large text. Real provider grants, device restart, database migration, and TalkBack need dedicated coverage.

The notification listener and folder archive are separate sources. Notifications may omit attachment URIs or expose them temporarily. Long imports, exports, and queries share the notification copy queue. The archive depends on a live folder grant, background timing, and file stability. Current risks also include orphaned files after interrupted writes, full-history export memory, and query cost as history grows.

## Architecture and dependencies

Keep `dev.waview.app`, Android 11 support, the native Java UI, and the shell toolchain. Split time-sensitive provider reads from bulk work after measuring the existing queue. Serialize final database mutations and keep media staging recoverable. Preserve existing rows, file references, ZIP imports, and JSONL exports. Introduce additive migrations with upgrade tests.

P0 is critical, P1 important, P2 enhancement, and P3 optional. Start test infrastructure with 1A, start privacy controls with the reliability work, and record Stage 5 measurements before indexing, pagination, or other optimization. Use synthetic data. Seek approval before destructive operations, a signing-identity change, or adding app network access.

## Substages

| Substage | Priority and effort | Scope and acceptance |
|---|---|---|
| **1A Capture baseline** | P0, medium | Use a synthetic Android notification fixture and content provider to exercise notification parsing and copy outcomes. Measure queue wait and simulate expiration during a burst. Exercise archive file stability separately. Use source, outcome, and monotonic durations in opt-in diagnostics. Classify reproduced defects, platform limits, and remaining device checks in the [baseline matrix](MEDIA_BASELINE.md). |
| **1B Capture reliability** | P0, high | Use the 1A results to separate and bound time-sensitive copies in `CaptureService`. Invalidate work after grant loss or archive changes and handle process death and restart. Exact replays store one row. Distinct identical messages remain separate. A proven stable source identifier is required to deduplicate across changed timestamps. |
| **1C File recovery** | P0, medium | In `MessageStore`, archive, import, and viewer code, reconcile app-owned staging and orphan files. Distinguish missing, corrupt, incomplete, and unsupported attachments. Retry and fault-injection tests must preserve every referenced file, discard incomplete staging, and avoid duplicate rows. |
| **2A Dashboard and gallery** | P1, medium | Add real storage and capture summaries, filters by attachment availability and type, and loading, error, and permission states. Search, filters, and scroll position must survive recreation. |
| **2B Themes and accessibility** | P2, medium | Add persisted light, dark, and AMOLED palettes. Use consistent spacing and subtle transitions that respect system animation preferences. Test TalkBack, 48dp targets, large text, compact layouts, and contrast in each theme. |
| **3A Queries and migrations** | P1, high | After 1C and 5A, test upgrades from synthetic database versions 1, 2, and 3. Add indexed cursor pagination. Evaluate full-text indexing against current substring search before enabling it. Verify row and media preservation and gap-free paging over 100k synthetic rows. |
| **3B Retention and storage** | P1, medium | Report database, attachment, and cache usage. Default to keeping history and preview the effect of optional retention. Keep any file still referenced by a retained row. |
| **3C Encrypted backup** | P2, high | Use a versioned, authenticated, passphrase-protected local format through the document picker. Stream backups and verify staged restores before import. Initial restore targets an empty store. Compare row counts and file hashes, and test wrong passwords, tampering, low space, and interruption. |
| **4A Privacy controls** | P0, medium | Persist pause, offer explicit revoke controls, restrict internal broadcasts on older Android, and replace raw provider exception text with safe errors. Publish the policy and threat model. Verify no writes while paused and no private fields in diagnostics. |
| **4B App lock** | P2, medium | Use Android biometrics or device credentials. Verify that locked screens, recents, and export flows protect access. Retain Android app-private storage for background capture. Record the app-managed encryption evaluation in the [threat model](THREAT_MODEL.md#app-lock-and-encryption-at-rest). |
| **5A Performance baseline** | P1, medium | Use repeatable 10k and 100k datasets for at least 20 startup and query runs each. Record memory, APK size, search UI timing, and two matched idle/burst sessions. Record process CPU and identify the conditions needed for direct battery measurements. See the [device benchmark](BENCHMARKS.md#stage-5a-device-benchmark). |
| **5B Measured optimization** | P1, medium | Choose changes using Stage 5A results. Repeat the workloads, require measured gains, and investigate regressions above 10%. Verify idle and burst battery drain with an unplugged measurement or an external meter. |
| **6A Automated verification** | P0, medium | Run the host checks and isolated Android suite for SQLite upgrades, capture interruptions, recovery, permission UI, playback, UI recreation, and a signed in-place fixture update. Verify preserved rows, attachment bytes, and settings. |
| **6B Device compatibility** | P1, medium | Run the same suite on API 30, API 35, and the latest stable Android runtime. Record separate manual results for system permissions, reboot, export picker, app unlock, and TalkBack in the [testing matrix](TESTING.md). |
| **7A–7B CI and signed releases** | P1, medium | Use the existing public repository. Add pinned toolchain CI with compile, shell lint, and tests, using a disposable key for CI. Audit release key custody and compare certificates before publishing. Tag versions, increment `versionCode`, and publish release notes, signed APKs, and SHA-256 checksums. Require a synthetic-data signed upgrade test. |
| **8A–8B Maintenance** | P2–P3, low to medium | Document install, troubleshooting, compatibility, and privacy-safe bug reports. Provide a link to releases and a locally previewable diagnostic workflow. Review release and Android compatibility regularly. Defer an in-app network checker until approved. |

## Release milestones

1. **Reliability candidate.** Complete 1A–1C, 4A, and the corresponding verification.
2. **Public beta APK.** Add CI, privacy documentation, verified signing, and a successful signed upgrade.
3. **Stable release.** Complete dashboard and storage gates. Release backup and app lock independently after their checks pass. Defer custom PIN, app-wide database encryption, and in-app update checking pending a defined need.

Run applicable regressions and review each staged diff before committing. Publish verified milestones with ordinary Git pushes. Maintain the README and AGENTS instructions, add architecture, project state, testing, and benchmark notes alongside the relevant work, and prepare the changelog and security policy before beta.
