# Development roadmap

## Implemented in source (not yet built or runtime-tested)
- [x] Repository and Android application skeleton
- [x] Kotlin Android activity and user-visible foreground brain service
- [x] C++ leaky-integrate-and-fire neural simulation prototype
- [x] Deterministic sparse sensory-to-association starter topology
- [x] Pair-based STDP prototype
- [x] Microphone PCM capture into transient frames
- [x] Cochlea-inspired 24-channel auditory event encoder (not a pretrained ASR)
- [x] Per-frame RMS normalization and per-channel energy history
- [x] Positive spectral-flux/onset feature extraction
- [x] Coarse autocorrelation pitch estimate and confidence for voiced frames
- [x] Smooth pitch estimates across consecutive frames to reduce frame-to-frame jitter
- [x] Pitch/onset modulation of neural input spike amplitudes
- [x] Sample-count-based advancement of the eight 320 ms auditory bins; partial AudioRecord reads no longer redefine bin timing
- [x] JNI path from transient PCM frames to neural input spikes
- [x] Versioned, checksummed local brain-state serialization and periodic checkpoints
- [x] Neural engram memory model: repeated cues reinforce existing assemblies; novel cues create small neuron assemblies and synaptic links
- [x] Memory cue signatures, repetition strength and assembly topology included in version-3 saved state (version-1 and version-2 state files remain readable)
- [x] Grayscale contrast/motion visual encoder connected to user-controlled CameraX frame analysis (low-level features only)

## App update and learned-data safety
- [x] Keep Android application ID stable and increment the package version code for the next update
- [x] Add serialized JNI access so saves cannot race simulation or teaching
- [x] Add three rolling local brain-state backup generations
- [x] Save immediately after teaching, periodically during service operation, and after the simulation thread stops
- [x] Recover from a valid backup; refuse to overwrite data when all existing state files are invalid
- [x] Add validated user-controlled backup export and restore
- [x] Document same-signing-key, same-package, monotonic-versionCode release requirements
- [ ] Runtime-test in-place APK update and backup restore with a populated brain state after build authorization

## User-taught sound memories
- [x] Connect a rolling 2.56-second auditory cue window to the engram API using eight temporal bins
- [x] Add an Android teaching panel: listen, capture cue, enter a label, teach, and inspect learned memory summaries
- [x] Add a preliminary recall lookup action and explicit cue-window reset
- [x] Expose candidate label, Jaccard similarity and explicit unknown state
- [ ] Validate that repeated pronunciations produce stable enough acoustic signatures on device
- [x] Add adaptive RMS noise-floor speech gating with start/stop hysteresis and 450 ms silence-based cue finalization; cue timing is relative to utterance start
- [x] Correct/reinforce an existing word label or temporal response by teaching a similar acoustic pattern with corrected text
- [ ] Add explicit browse/edit/delete controls for individual learned records
- [x] Add persistent coarse pitch-contour and onset-class IDs to the 256-ID auditory signature while retaining legacy 0..191 cue IDs
- [x] Add streaming unsupervised acoustic change-point segmentation over 20 ms feature frames and inject discovered boundary events into live neural input; this is not phoneme recognition and still requires device calibration

## Voice and temporal learning
- [x] Add an initial native procedural voice source-filter generator for an open-vowel-like sound
- [x] Add Android playback control for the first generated vowel sound
- [x] Add coarse pitch and onset cues to the live auditory feature path
- [ ] Learn vocal parameters from user-taught sounds without retaining raw PCM recordings
- [x] Add an ordered temporal response matcher using dynamic time warping over per-frame feature overlap; this is not phoneme or syllable recognition
- [x] Add user-taught ordered temporal sound engrams for isolated sound, syllable-sized and word-sized samples; automatic phoneme boundary discovery remains unimplemented
- [ ] Validate and extend candidate acoustic regions into stable user-taught sub-word units across repetitions, speakers and coarticulation
- [x] Add an Android teaching mode for spoken-cue → user-written-response associations (retrieval only; not free-form dialogue)
- [x] Add dedicated cue-to-response association records separate from word engram labels; serialize word associations in v4, temporal responses in v5 and temporal sound engrams in v6; loader retains v1-v5 compatibility
- [x] Add source-level host test for association correction, full 512-feature cue persistence, ordered temporal recall, visual-context gating, v6 round-trip and synthetic v1/v2/v3/v4/v5 migration
- [x] Add source-level auditory encoder test for a synthetic voiced tone and silence rejection
- [x] Add source-level visual encoder test for contrast, frame change and reset
- [ ] Execute host tests after explicit build/test authorization; Android backup/restore and target-device tests
- [ ] Extend temporal associations into a multi-turn context graph with correction and turn-boundary learning
- [x] Smooth coarse pitch estimates across multiple frames and encode pitch contours in persistent cues
- [ ] Validate pitch estimates and improve low-frequency / noisy-voice tracking
- [x] Track utterance boundaries using PCM sample counts independently of AudioRecord read sizes
- [ ] Calibrate speech gate and silence threshold on the target HONOR device; quiet speech/noise handling is not validated
- [ ] Allow the user to teach/correct a generated pronunciation and reinforce its acoustic units

## Later milestones
- [x] User-guided acoustic pattern teaching and word association (empty at first; no preloaded vocabulary)
- [x] Basic utterance segmentation and unknown-pattern handling
- [ ] Robust voice activity detection, phoneme/syllable sequence learning and confidence calibration
- [x] Basic live sound-recall panel and one-word teaching workflow
- [ ] Full interactive conversation, context tracking, user corrections and response-generation learning
- [ ] More biologically grounded auditory processing and temporal plasticity
- [x] Add user-controlled CameraX permission and foreground-activity grayscale frame pipeline
- [x] Feed sparse visual contrast/motion events into the native neural network and clear frame history when camera is disabled
- [ ] Add background camera foreground service only if Android policy and user experience permit; current camera stops outside foreground activity
- [x] Add initial audio/visual co-occurrence association using a separate visual context frame (low-level only)
- [ ] Learn stable visual concepts and generalize audio/visual associations beyond matching raw feature patterns
- [ ] Brain visualizer, memory browser and learning diagnostics
- [x] Add live app-process CPU, RAM PSS, native heap, battery and thermal-status diagnostics
- [ ] Benchmark neural simulation throughput, per-stage latency and energy use over controlled workloads
- [ ] Replace the current 256 MiB whole-payload checkpoint with sharded/streaming storage, safe compaction and an enforceable 90 GiB learning-data quota
- [ ] Cross-platform state-format tests and later desktop front ends

No Gradle, CMake, NDK, APK or desktop build has been run. No host test or target-device test has been executed.


## User-taught learning cortex and large memory
- [x] Add source prototype for user-supervised acoustic prototypes and sound-to-written-form associations (no built-in alphabet or phoneme dictionary)
- [x] Add ordered user-taught phrase traces over learned sound IDs
- [x] Add visual descriptor prototype learning API (requires a semantic descriptor producer before camera objects can be recognized)
- [x] Add bounded voice-profile adaptation statistics from user-provided samples
- [x] Add separate Android append-only 90 GiB learning shard store with 64 MiB chunks, SHA-256 verification, free-space checks, content-hash deduplication for LearningCortex snapshots, recovery of a missing/corrupt sidecar and atomic versioned manifest publication
- [x] Expose LearningCortex teaching/recall and sidecar persistence methods through JNI and the Kotlin bridge
- [x] Add Android teaching controls for user-labelled acoustic segments, visual prototypes and multi-word phrase traces
- [ ] Connect visual feature extraction to a stable semantic descriptor producer
- [ ] Replace the 256 MiB monolithic native checkpoint path with a streaming/sharded neural graph serializer and transactional restore
- [ ] Add robust phoneme/letter alignment, self-supervised representation learning and multi-turn generative dialogue
- [ ] Add semantic visual descriptor extraction and user-guided object segmentation/tracking
- [ ] Implement a full trainable neural vocoder/TTS; current voice profile is only adaptation metadata


## Additional learning systems added in source
- [x] Add an ordered dialogue-context graph: each learned turn links to the previous learned turn and stores user-provided text, sound-unit IDs and response
- [x] Add context-sensitive response retrieval over the current recognized sound unit
- [x] Upgrade LearningCortex sidecar format to v2 while retaining v1 loading
- [x] Expose dialogue-turn teaching and recall in JNI, Kotlin and Android UI
- [x] Keep transient acoustic feature segments discovered by change-point detection and allow user-labelled learning of the most recent segment
- [x] Add spatial visual descriptors from 8x8 luminance, horizontal/vertical edge maps and a global intensity histogram
- [x] Use learned voice-profile pitch, formant and breathiness parameters in the procedural vowel generator
- [ ] Replace the current coarse acoustic prototype with temporal feature-sequence alignment for robust phoneme/syllable recognition
- [ ] Learn and synthesize user-taught consonants, coarticulation and arbitrary words; current synthesizer still generates only an open-vowel-like sound
- [x] Add explicit dialogue parent-turn selection, branch continuation and reset-to-root controls; the selected branch pointer is persisted across app restarts and validated against the loaded dialogue graph
- [ ] Persist and stream the full neural graph, synapses, dialogue graph and visual exemplars through the 90 GiB shard store; LearningCortex snapshots are archived, but the native graph checkpoint remains capped at 256 MiB and is not yet sharded
- [ ] Add robust object segmentation, invariance across camera angle/lighting and multi-object tracking
