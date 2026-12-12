# Security policy

Security fixes are provided for the latest stable WAView release. Install APKs
from the [official GitHub Releases page](https://github.com/Megbrain-983/WAView/releases).
Each release provides `SHA256SUMS.txt` and uses the production signing certificate
published in [signing/release-cert.sha256](signing/release-cert.sha256).

## Report a vulnerability

Use [GitHub private vulnerability reporting](https://github.com/Megbrain-983/WAView/security/advisories/new).
Include the WAView and Android versions, expected and observed behavior, and
steps using synthetic data. Leave out private messages, media, backups, and
credentials. Use [GitHub issues](https://github.com/Megbrain-983/WAView/issues)
for ordinary install or compatibility reports with redacted screenshots.

See the [privacy policy](PRIVACY.md) and [threat model](docs/THREAT_MODEL.md) for
how WAView handles notification data, media grants, backups, and exports.
