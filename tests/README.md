# Tests

Algorithm tests and deterministic fixtures will live here. Tests should cover neuron integration, synaptic transmission, STDP timing, auditory feature extraction, unknown speech patterns, state-file integrity and cross-platform memory compatibility.

Source-level review is not a substitute for running tests. No test binaries or build tasks have been run in this milestone.


## Association/state format v4 test

- `brain_association_roundtrip.cpp` checks cue-to-response teaching, correction/reinforcement, distinct cue creation, v4 save/load, and loading a synthetic version-3 state followed by a v4 save/load.
- `CMakeLists.txt` provides a standalone host test target. Run it only when build/test execution is explicitly authorized.
- This test source has been added but has not been compiled or executed. Version-1 and version-2 binary fixtures and Android backup/restore/device tests remain outstanding.
