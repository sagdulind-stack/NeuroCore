# NeuroCore GitHub Releases

NeuroCore APK builds are published in the repository's **Releases** tab. Each successful signed build creates a prerelease containing the installable Android APK and `SHA256SUMS.txt`.

GitHub Actions Artifacts are not used for distributing APKs.

## Persistent release signing key

Android only accepts an in-place update when the new APK is signed with the same signing key as the installed APK. Never publish the keystore or its passwords in a release, repository file, issue, or chat.

A standalone Android key generator is included in the `:keygen` module. Build and install that utility, enter an alias (default `neurocore`) and a strong password of at least 12 characters, then create and save `neurocore-release.p12`. The app also displays the single-line Base64 representation.

The generator creates an exportable RSA-2048 key pair and a self-signed X.509 certificate in a PKCS#12 container. It does not use Android Keystore because private keys held there are not exportable. Keep the .p12 file and password in separate secure backups. Do not regenerate the key for later releases.

## GitHub Actions secrets

Open **Settings → Secrets and variables → Actions** in this repository and add these four repository secrets:

- `NEUROCORE_KEYSTORE_BASE64`: Base64 text shown by NeuroCore Key Generator.
- `NEUROCORE_KEYSTORE_PASSWORD`: the password entered in the generator.
- `NEUROCORE_KEY_ALIAS`: the alias entered in the generator (default `neurocore`).
- `NEUROCORE_KEY_PASSWORD`: the same password entered in the generator.

The workflow decodes the PKCS#12 file and explicitly configures Gradle to use the PKCS12 store type. Until all four secrets exist, release creation is skipped instead of using a temporary signing key.

## Versioning

The Android `versionCode` increases with each GitHub Actions run, while the application ID remains `org.neurocore.app`. Keep the same keystore for every subsequent release.


## Re-running a release after adding secrets

After all four repository Actions secrets have been saved, push a commit to `main` or run the **Build and publish NeuroCore release** workflow from the Actions tab. The workflow publishes an APK only when the persistent signing key is available.
