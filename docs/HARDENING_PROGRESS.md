# WAView 0.3.9 hardening progress

- Phase 1 reviewed the manifest, listener, consent, storage and backup.
  Preserve corrupt database files so Android cannot replace them and trigger
  deletion of their attachments during orphan recovery. Added a device probe.
  Official Play Protect appeal evidence is in [PLAY_PROTECT.md](PLAY_PROTECT.md).
- Phase 2 skips home, history, media and settings reads that become stale
  while queued on the capture/storage executor. Running SQL and query semantics
  are unchanged. ADB reported no device. Device benchmarks and runtime
  lifecycle checks remain open.
- Phase 3 added main and pull request CI. Host checks and probe compilation
  passed. The production-signed 0.3.9 candidate is built locally. See
  [release readiness](RELEASE_READINESS_0.3.9.md) for the hold and device checks.
