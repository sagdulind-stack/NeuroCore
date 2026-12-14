# NeuroCore GitHub Releases

NeuroCore APK builds are published in the repository's **Releases** tab. Each successful signed build creates a prerelease containing:

- The installable Android APK.
- `SHA256SUMS.txt`, for verifying the APK download.

GitHub Actions Artifacts are not used for distributing APKs. This avoids the Actions artifact-storage quota that blocked previous uploads.

## Required persistent signing key

Android only accepts an in-place update when the new APK is signed with the same signing key as the installed APK. Never publish the keystore or its passwords in a release, repository file, issue, or chat.

In the repository, open **Settings → Secrets and variables → Actions** and add these repository secrets:

- `NEUROCORE_KEYSTORE_BASE64`: Base64 contents of the persistent JKS/keystore file.
- `NEUROCORE_KEYSTORE_PASSWORD`: keystore password.
- `NEUROCORE_KEY_ALIAS`: key alias.
- `NEUROCORE_KEY_PASSWORD`: key password.

Create the signing key once on a trusted computer and keep a separate encrypted backup. Example (run only once; do not regenerate this key for later releases):

```powershell
keytool -genkeypair -v -keystore neurocore-release.jks -alias neurocore -keyalg RSA -keysize 2048 -validity 10000
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$PWD/neurocore-release.jks"))
```

Copy the Base64 output directly into the `NEUROCORE_KEYSTORE_BASE64` secret. Set the other three secrets to the values chosen during key creation. Do not send the keystore or passwords to ChatGPT.

Until all four secrets exist, the workflow deliberately skips release creation instead of publishing an APK with a temporary key that could prevent future in-place updates and risk app data.

## Versioning

The Android `versionCode` increases with each GitHub Actions run, while the application ID remains `org.neurocore.app`. Keep the same keystore for every subsequent release.

## What Releases contain

Release assets are distributable build outputs, not a replacement for the source repository. Source code, documentation, and project history remain in the repository; GitHub also provides source archives for each release tag.
