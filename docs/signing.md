# Release signing with GitHub Secrets

Android only installs an APK over an existing install when both are signed with the **same key**. The key lives in a keystore
file (`wds.jks`); it must never be committed. CI reads it from four repository secrets.

## Secrets
Repository → **Settings → Secrets and variables → Actions → New repository secret**:

| Secret name | Value |
|---|---|
| `KEYSTORE_BASE64` | the whole `wds.jks` file encoded as Base64 (one line) |
| `KEYSTORE_PASSWORD` | the keystore (store) password |
| `KEY_ALIAS` | the key alias |
| `KEY_PASSWORD` | the key password |

Make the Base64 yourself from a keystore file:

```sh
base64 -w0 wds.jks        # Linux / Codespaces / Git Bash (macOS: base64 -i wds.jks)
```

Paste the single line of output as the value of `KEYSTORE_BASE64`.

## What the workflow does
`.github/workflows/build-apk.yml` decodes `KEYSTORE_BASE64` into a temporary file, passes the file path and passwords to
Gradle through the environment variables `WDS_KEYSTORE_FILE`, `WDS_KEYSTORE_PASSWORD`, `WDS_KEY_ALIAS` and
`WDS_KEY_PASSWORD`, and fails with a clear message if any secret is missing. Secrets are masked in logs.

## Local builds
Put the keystore and a git-ignored `app/keystore/keystore.properties` next to each other:

```properties
storeFile=wds.jks
storePassword=...
keyAlias=...
keyPassword=...
```

`app/keystore/`, `*.jks` and `keystore.properties` are in `.gitignore`.

## Checking the key
```sh
keytool -list -keystore wds.jks      # prints the SHA-256 fingerprint of the certificate
```
The fingerprint of a build must stay the same across releases. Verify an APK with `apksigner verify --print-certs app-release.apk`.

## Notes
- Removing the file from the repository does not remove it from the Git history. If the repository was ever public, treat
  the old key as exposed: purge the history (for example with `git filter-repo`) or move to a new key. A new key means every
  user must uninstall and reinstall (export an encryption-key backup first).
- Back the keystore up somewhere private (password manager). If you lose it you can never update installed copies.
- Do not store the passwords in the repository, in `gradle.properties`, or in workflow files.
