# NeuroCore release build — mandatory workflow

This is the repository's build-location rule. Follow it for every Android APK release.

## The only approved APK release workflow

Use the existing, established GitHub Actions workflow:

**Build and publish NeuroCore release**

It is the older numbered release workflow the project owner already uses. Keep using that workflow and its existing release/version numbering sequence.

## Do not build APKs anywhere else

- Do not run `:android:app:assembleDebug` or `:android:app:assembleRelease` from PR validation workflows.
- Do not add a replacement APK workflow.
- Do not trigger APK builds from feature branches or pull-request validation.
- Do not use a new workflow just because it is easier to access.

PR workflows may run tests only (for example, native C++ and Python unit tests); they must not package APKs.

## Before a release build

1. Confirm the intended changes have been merged into `main`.
2. Confirm the existing release workflow is the one being selected.
3. Preserve the established application ID, release signing key, and version numbering behavior. Never generate a replacement signing key for an update.
4. Start the release workflow only when the project owner explicitly asks to build/publish.

## Data-safe updates

Do not ask the owner to uninstall the existing app or clear its storage to install an update. A release must retain the existing `applicationId` and be signed with the same persistent signing key as the installed app. If either cannot be verified, stop and report the blocker instead of publishing an incompatible APK.
