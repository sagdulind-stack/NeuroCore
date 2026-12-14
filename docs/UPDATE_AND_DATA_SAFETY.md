# Application updates and learned-data safety

## Non-negotiable update contract

- Keep Android `applicationId` fixed at `org.neurocore.app`.
- Deliver updates as in-place APK updates. Never instruct the user to uninstall first.
- Every release must use the same signing certificate as the installed app. A different signing key is not an update and Android will reject it. The Gradle release signing configuration reads `NEUROCORE_KEYSTORE_PATH`, `NEUROCORE_KEYSTORE_PASSWORD`, `NEUROCORE_KEY_ALIAS`, and `NEUROCORE_KEY_PASSWORD` from the build environment. Keep the keystore and passwords private; never commit them to Git. A release must not be distributed until the original signing key is configured and verified.
- Increase `versionCode` monotonically for every distributed APK. The current source version is `versionCode = 9`, `versionName = 0.9.0-dev`.
- Do not clear app data, delete the state directory, or run destructive migrations during an update.
- Keep the learned brain state separate from replaceable application code in the app's private files directory.

## Brain-state persistence

The native state file has its own format version, independent of the Android app version. The C++ loader accepts native brain-state formats 1 through 6. Version 4 added direct response associations, version 5 added temporal response associations, and version 6 added ordered temporal sound engrams. The separate LearningCortex sidecar now uses format v4, adding temporal acoustic prototypes, temporal visual sequences and cross-modal visual/audio associations while retaining v1-v3 loading. New formats must remain append-only or provide explicit migration paths, and the previous file must be retained until the migrated file has been validated.

Android storage currently:
- Writes the active checkpoint to `files/neurocore-state.bin`.
- Retains three rolling generations: `.bak1`, `.bak2`, and `.bak3`.
- Writes each backup through a temporary file, syncs it to storage, then atomically renames it. The primary checkpoint is also synced after the native save.
- Saves after successful teaching, periodically while the service is running, and after the simulation thread has stopped during service shutdown.
- Serializes all JNI access to the brain behind one lock so a checkpoint cannot race a simulation step or a teaching operation.
- Archives both neural-graph checkpoints and LearningCortex sidecars in the 90 GiB logical shard store using 64 MiB chunks and SHA-256 verification; duplicate latest snapshots are skipped.
- Publishes a checkpoint-pair record only after both archive snapshots exist. Recovery uses the pair record and checks that the neural hash matches the local/restored checkpoint before restoring its learning sidecar.
- Writes both primary file hashes to an atomically replaced metadata commit marker. If an update/save is interrupted between writing the neural checkpoint and sidecar, the mismatched primary pair is rejected and the generation-matched backup is tried.
- Tries the main state and then each backup on startup. If local neural copies fail, it can restore a verified `neural-graph` shard snapshot. If the primary neural checkpoint is valid but the learning sidecar is missing/corrupt, it can restore a verified `learning-cortex` snapshot.
- If all existing copies are invalid, it refuses to start a fresh network over them and reports a recovery-required status instead.
- Validates an imported backup before replacing current data; the old state is retained as a backup.

## User-controlled backup

The Android UI provides export and restore through the system document picker. A `.ncr` backup is a ZIP container holding the neural checkpoint and the `LearningCortex` sidecar together; restore validates both parts before installing them. The current import code limits the combined extracted archive to 512 MiB, so very large future archives will need a streaming import/export path. Legacy raw neural checkpoints are still accepted only when they cannot silently replace an existing learning sidecar.

`android:allowBackup="false"` remains intentional for now: system cloud/device backup is not assumed to be available or appropriate for potentially large learned data. The user-controlled export is the recovery route before uninstalling, clearing app data, changing devices, or changing the signing identity.

## Release checklist

1. Confirm the application ID is unchanged.
2. Configure the original production keystore through the four `NEUROCORE_*` environment variables and confirm the APK is signed with the same certificate as the previous release.
3. Increase versionCode; never reset or decrease it.
4. Confirm the new C++ state loader reads all previously released state versions.
5. Add a migration before changing the persisted schema; never overwrite the only old copy.
6. Test an in-place update with a populated training state and verify memory count, IDs, synapses and recall after restart.
7. Test recovery from each backup generation and rejection of a corrupt import.
8. Test export on one install and restore on a clean install.
9. Only then publish the APK. Never require uninstall as the normal update procedure.

No APK, Gradle, CMake, NDK or runtime test has been executed for the current source changes. The signing key and actual in-place update compatibility still require verification before distribution.


## 90 GiB learning store
The learning-data quota is 90 GiB (not preallocated). The append-only store uses 64 MiB immutable shards, SHA-256 verification, a transactional version-2 manifest (with version-1 compatibility), and counts orphaned shard files against quota after interrupted writes. Both `neural-graph` and `learning-cortex` snapshots are archived by content hash. A `checkpoint-pair` record links their IDs and hashes, and the local metadata file records the committed primary pair. Recovery checks the pair rather than combining unrelated latest records. This is still snapshot archiving, not an active graph serializer: the native brain checkpoint remains limited to roughly 256 MiB, and the import archive currently has a 512 MiB aggregate limit. The 90 GiB value is a logical archive quota, not a promise that 90 GiB of active graph can be loaded into device RAM. Keep app ID and signing certificate unchanged for in-place upgrades; export a backup before uninstalling or clearing app data.
