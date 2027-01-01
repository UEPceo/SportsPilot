# Android signing identity

SportsPilot's installable CI APKs use one persistent Android signing identity. The private keystore is never stored in Git.

## GitHub Actions repository secrets

Configure these in **Settings → Secrets and variables → Actions → New repository secret**:

- `SPORTSPILOT_KEYSTORE_BASE64`: base64 encoding of `sportspilot-release.jks`.
- `SPORTSPILOT_KEYSTORE_PASSWORD`: the keystore/key password supplied with the private key backup.

The key alias is `sportspilot`.

PowerShell command to produce the base64 secret value:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes('sportspilot-release.jks'))
```

Do not paste the keystore or password into source control, issues, pull requests, or chat. Keep at least one encrypted offline backup of the JKS. Loss of the private key prevents future APK updates under this application identity.

## Certificate pin

The CI workflow verifies the APK's signer certificate against this pinned SHA-256 fingerprint and fails closed on mismatch:

`35528EC86768F104AC84A9C0E560A755029E40BCB84040DD7E60BE80F687D344`

## Build invariants

- Application ID remains `com.sportspilot.app`.
- CI uses the stable key for the debug APK variant distributed for installation.
- CI verifies signer certificate and monotonically increasing repository-wide Actions `run_number` as `versionCode`.
- The APK is published only after Android unit tests, signature/version verification, and emulator instrumentation tests pass.
- Local builds without CI signing environment continue to use Android's normal local debug signing key and are not update-compatible with the distributed CI APK.

The first APK signed with this identity requires uninstalling an installation signed by a different certificate. Every subsequent APK signed with this same key can update it without uninstalling.
