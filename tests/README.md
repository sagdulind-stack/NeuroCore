# Tests

Algorithm tests and deterministic fixtures will live here. Tests should cover neuron integration, synaptic transmission, STDP timing, auditory feature extraction, unknown speech patterns, state-file integrity and cross-platform memory compatibility.

Source-level review is not a substitute for running tests. No test binaries or build tasks have been run in this milestone.


## Temporal memory/state format v6 test

- `brain_association_roundtrip.cpp` checks ordered temporal sound-memory teaching/recall, temporal response associations, correction/reinforcement, full 512-ID cue persistence, visual-modality gating, v6 save/load, and synthetic v1/v2/v3/v4/v5 migration fixtures.
- `CMakeLists.txt` provides a standalone host test target. Run it only when build/test execution is explicitly authorized.
- This test source has been added but has not been compiled or executed. Android backup/restore and target-device tests remain outstanding.


The auditory signature contains up to 256 IDs (spectral/time, pitch-contour and onset classes). When camera input is enabled, up to 256 visual feature IDs are added, for a combined maximum of 512. The version-5 state appends temporal response associations after the version-4 records; version 6 appends ordered temporal sound engrams. The round-trip test includes the full 512-ID multimodal cue, ordered-frame matching, visual-modality gating, and v3/v4/v5 migration. This test source has not been executed.


`auditory_encoder_test.cpp` checks that a synthetic 220 Hz tone produces voiced pitch events and that silence produces no events. It is registered as `neurocore_auditory_tests`. Neither C++ test target has been built or executed.


`visual_encoder_test.cpp` checks sparse contrast extraction, frame-change events, and clearing the previous-frame buffer on reset. It is registered as `neurocore_visual_tests`. The visual encoder test, auditory encoder test and brain state tests have not been built or executed. Android backup/restore and target-device tests remain outstanding.


The CameraX analyzer path and live device performance panel are source-implemented but have not been built or tested on a phone.
\n\n`learning_cortex_test.cpp` covers user-taught sound labels/written forms, ordered phrase traces, visual prototype matching, voice-profile sample accumulation and sidecar save/load. It is registered as `neurocore_learning_cortex_tests`; source only, not compiled or executed. JNI declarations and exported names were compared statically, but no ABI/device test was run.\n

Additional source-level coverage is included for dialogue graph persistence. Tests are registered but have not been compiled or executed.
