# Nine remaining completion areas

This document separates source work from claims that require data, training, a build, or the physical target device. A checkbox is not marked complete merely because a prototype exists.

## 1. Active 90 GiB neural graph storage
**Current state:** the Android shard store writes and verifies 64 MiB snapshot chunks under a 90 GiB logical quota. The native graph checkpoint is still monolithic and capped at 256 MiB; the live graph is resident in RAM.
**Required for completion:** versioned graph-page records, stable neuron/synapse page IDs, incremental dirty-page writes, transactional root-manifest commits, page-level loading/eviction, crash recovery, migration from native state v1-v6, and memory-pressure tests. Snapshot chunking alone is not active graph paging.
**Status:** not complete.

## 2. Phoneme discovery and recognition
**Current state:** unsupervised acoustic change-point segmentation and user-labelled temporal prototypes exist. Segment boundaries are candidate signal changes, not guaranteed phonemes.
**Required for completion:** speaker/noise robust boundary learning, self-supervised unit clustering, stable unit identity across repetitions, confidence calibration, and independently labelled speech-corpus evaluation. The system must not silently call every detected segment a phoneme.
**Status:** prototype only; not complete.

## 3. Letter/grapheme learning
**Current state:** the user can explicitly map a learned sound unit to a written grapheme; recognized units can be concatenated.
**Required for completion:** many-to-many sound/grapheme alignment, correction and ambiguity handling, word-boundary learning, held-out evaluation, and a user-visible distinction between a directly taught mapping and a generalized mapping. Automatic alphabet discovery cannot be inferred from manually entered labels.
**Status:** supervised mapping exists; generalized grapheme learning is not complete.

## 4. Natural speech synthesis
**Current state:** a procedural vowel and approximate spectral/pitch reconstruction of learned units exist.
**Required for completion:** voiced/unvoiced excitation, trainable time-varying spectral envelope, consonant transitions, coarticulation, prosody, duration modelling, and listening evaluation across speakers and unseen taught phrases. Concatenating units is not natural TTS.
**Status:** sound prototype only; not complete.

## 5. Free-form reasoning and novel dialogue
**Current state:** exact text recall and context-conditioned retrieval of user-taught dialogue turns exist.
**Required for completion:** a learned compositional representation, explicit inference operators, contradiction handling, uncertainty calibration, correction-driven updates, and held-out tasks where the answer was not stored verbatim. Retrieval or concatenation must not be called reasoning.
**Status:** retrieval only; not complete.

## 6. Semantic visual understanding
**Current state:** normalized low-level image descriptors, connected regions, short-lived tracks and user-labelled visual prototypes exist.
**Required for completion:** object-level part/whole representations, multi-view examples, motion continuity, occlusion handling, scale/rotation/lighting robustness, and held-out scene evaluation. No pretrained labels or hidden image classifier may be introduced without changing the project's from-scratch requirement.
**Status:** low-level user-labelled appearance matching only; not complete.

## 7. Full memory browser
**Current state:** the UI now has search and 50-row pagination over the native neural-memory summary (neural engrams, temporal sound engrams, temporal responses and direct associations). Individual neural engrams can be relabelled/deleted. LearningCortex sound, phrase, visual and dialogue sidecar collections are not yet included in that browser.
**Required for completion:** unified typed memory index spanning both native and LearningCortex stores, source/modality and confidence metadata, safe edit/delete actions for each supported type, undo/recovery path, and bounded-memory paging rather than materializing every summary line at once.
**Status:** searchable paginated native-memory browser implemented in source; unified all-store browser remains incomplete.

## 8. Controlled performance and energy benchmarks
**Current state:** live CPU/RAM/thermal/battery telemetry and native stage timing counters exist. A host benchmark harness is provided in `tests/neurocore_benchmark.cpp`.
**Required for completion:** run repeated host and target-device experiments, report median/p95 and hardware/compiler metadata, measure persistence and audio/vision paths, and compare energy using a controlled baseline. The harness is not evidence until run.
**Status:** source harness only; measurements pending.

## 9. Build, automated tests, update and HONOR device verification
**Current state:** source-level test targets exist and static inspection has been performed. No Gradle/CMake/NDK build, test execution, APK install/update, microphone/camera runtime test, or HONOR device validation has been performed.
**Required for completion:** explicit user authorization to build/test; compile and fix failures; execute host tests; build signed APK with the original signing key; test in-place update with populated learning data; test backup recovery; then validate microphone, CameraX, performance and thermal behavior on the HONOR ELI-NX9.
**Status:** not verified. Do not ask the user to uninstall the existing app or risk its training data.

## Non-negotiable safety and honesty rules
- Do not claim any of these nine areas is complete based only on documentation or a stub.
- Do not run builds or tests until the user explicitly authorizes them.
- Keep `applicationId=org.neurocore.app`, the production signing certificate, and monotonically increasing versionCode for in-place updates.
- Never clear the app's private data as an update workaround.
- Preserve the no-pretrained-ASR/LLM and no-raw-audio-storage requirements.
