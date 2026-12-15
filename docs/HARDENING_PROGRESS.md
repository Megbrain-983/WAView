# WAView 0.3.9 hardening progress

- Phase 1 reviewed the manifest, listener, consent, storage and backup.
  Preserve corrupt database files so Android cannot replace them and trigger
  deletion of their attachments during orphan recovery. Added a device probe.
  Official Play Protect appeal evidence is in [PLAY_PROTECT.md](PLAY_PROTECT.md).
- Phase 2 and Phase 3 pending. ADB currently reports no connected device.
