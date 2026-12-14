# Tests

These are source-level host tests. They have **not** been compiled or executed; no Gradle, CMake, NDK, APK or device test has been run.

## Registered C++ tests

- neurocore_association_tests: brain association and temporal-memory persistence, visual-modality gating, legacy native state migration and individual engram relabel/delete.
- neurocore_auditory_tests: synthetic voiced tone extraction and silence rejection.
- neurocore_visual_tests: contrast/motion extraction, reset, normalized 256-value descriptors, connected-region detection and stable short-term track IDs.
- neurocore_subword_segmenter_tests: unsupervised acoustic change-point behavior.
- neurocore_learning_cortex_tests: user-labelled sound and grapheme associations, temporal acoustic sequence matching, phrase/dialogue recall, visual prototypes, temporal visual sequence matching, cross-modal association, user-taught written-form composition and sidecar save/load including format v4.
- neurocore_voice_synth_tests: open-vowel generator and approximate learned voiced/unvoiced sound-unit synthesis and temporal-frame sequence synthesis with overlap smoothing.

The targets are registered in tests/CMakeLists.txt. They must only be run after the user explicitly authorizes build/test execution.

## Important limits not covered by host tests

- Speech segmentation and acoustic similarity still require real-device calibration; change points are not guaranteed phoneme boundaries.
- Semantic object recognition, natural speech synthesis and free-form dialogue reasoning are not implemented. Temporal video matching and cross-modal traces remain low-level co-occurrence learning, not scene semantics or causal reasoning.
- The 90 GiB Android shard store archives checkpoint snapshots; it is not yet a streaming active neural-graph serializer.
- Android backup/restore, in-place update signing, CameraX, microphone foreground-service behavior, thermal/power readings and the UI have not been tested on the target HONOR device.
