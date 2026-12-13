# Tests

Algorithm tests and deterministic fixtures will live here. Tests should cover neuron integration, synaptic transmission, STDP timing, auditory feature extraction, unknown speech patterns, state-file integrity and cross-platform memory compatibility.

Source-level review is not a substitute for running tests. No test binaries or build tasks have been run in this milestone.


## Association/state format v5 test

- `brain_association_roundtrip.cpp` checks cue-to-response teaching, correction/reinforcement, distinct cue creation, v5 save/load, and loading a synthetic version-3 state, synthetic version-4 state and v5 save/load.
- `CMakeLists.txt` provides a standalone host test target. Run it only when build/test execution is explicitly authorized.
- This test source has been added but has not been compiled or executed. Version-1 and version-2 binary fixtures and Android backup/restore/device tests remain outstanding.


The auditory cue signature contains up to 256 IDs: spectral/time features plus coarse smoothed pitch-contour and onset-class features. The version-5 state appends temporal response associations after the version-4 records. The round-trip test includes feature IDs 192..255 and ordered-frame matching. This test source has not been executed.


`auditory_encoder_test.cpp` checks that a synthetic 220 Hz tone produces voiced pitch events and that silence produces no events. It is registered as `neurocore_auditory_tests`. Neither C++ test target has been built or executed.


`visual_encoder_test.cpp` checks sparse contrast extraction, frame-change events, and clearing the previous-frame buffer on reset. It is registered as `neurocore_visual_tests`. The visual encoder test, auditory encoder test and brain state tests have not been built or executed. Version-1 and version-2 binary fixtures and Android backup/restore/device tests remain outstanding.
