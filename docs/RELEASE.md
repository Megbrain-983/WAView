# Production release

The default build writes the development APK to `build/WAView.apk`. A release
build requires an explicit production keystore and writes to
`build/release/WAView.apk`. The private signing key stays outside the source
tree. Keep a protected offline backup of the keystore and its credentials.

## Build and verify

Run from the repository root after setting `WAVIEW_RELEASE_KEYSTORE` to the
absolute keystore path and securely exporting `WAVIEW_RELEASE_STORE_PASSWORD`.
If the key password differs from the store password, export
`WAVIEW_RELEASE_KEY_PASSWORD` too. The expected alias is `waview`.

```bash
bash build.sh --release
bash verify-release.sh build/release/WAView.apk v0.3.8
```

The checked-in lineage contains public certificates and their signed
proof of rotation. The first certificate, SHA-256
`30edc32306e51c56196f2eff6384145a925ab3a3c3976eba8a31c39d768b7c31`,
signed the original APK. The [production fingerprint](../signing/release-cert.sha256)
pins the new signer. Signature scheme v3 carries that rotation to all
supported devices (API 30+). The lineage grants the old signer the
installed-data capability for upgrades and leaves rollback disabled. APKs
signed with an unrelated development key require an encrypted backup and
restore to migrate existing history. [Android apksigner](https://developer.android.com/tools/apksigner)

## GitHub Actions

1. Restrict the `production` GitHub environment to version tags and the
   `main` branch for manual dispatch. Limit who can push to those refs. Set `WAVIEW_RELEASE_KEYSTORE_BASE64` and
   `WAVIEW_RELEASE_STORE_PASSWORD` as environment secrets. Set
   `WAVIEW_RELEASE_KEY_PASSWORD` if the key uses a separate password.
2. Update the manifest version name and increment its version code. Update
   [release notes](release-notes.md). Run the [regression suite](TESTING.md)
   and push the reviewed commit to `main` before pushing the matching
   `vMAJOR.MINOR.PATCH` tag. If GitHub misses a tag push, dispatch the workflow
   on `main` with the existing tag.
3. The workflow tests the source, signs and verifies the APK, and checks
   clean installation on Android 13 and 15 before creating a draft release
   with both a versioned APK and a stable `WAView.apk`
   download name. Download those assets into an empty directory and run
   `sha256sum --check SHA256SUMS.txt` there. From the matching checkout,
   run `bash verify-release.sh /path/to/WAView.apk vMAJOR.MINOR.PATCH`.
4. Test the draft APK on Android and record results and any restrictions.
   To rerun the clean-install checks on the exact draft files, dispatch the
   workflow with the tag and select **Test the existing draft APK**.
   Publish the draft as the latest release once signing and security checks
   pass. The stable README download URL follows the latest published release.

See [Play Protect appeal](PLAY_PROTECT.md) for permission rationale and the
procedure to review an installation block.
