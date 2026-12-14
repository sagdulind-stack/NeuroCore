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
- [x] Add source-level relabel and confirmed deletion controls for individual neural engrams; a full searchable memory browser remains outstanding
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
- [x] Add two-frame speech-start hysteresis, adaptive RMS gating and a hard 2.56-second utterance bound; robust VAD calibration and phoneme/syllable labels remain outstanding
- [x] Basic live sound-recall panel and one-word teaching workflow
- [ ] Full interactive conversation, context tracking, user corrections and response-generation learning
- [ ] More biologically grounded auditory processing and temporal plasticity
- [x] Add user-controlled CameraX permission and foreground-activity grayscale frame pipeline
- [x] Feed sparse visual contrast/motion events into the native neural network and clear frame history when camera is disabled
- [ ] Add background camera foreground service only if Android policy and user experience permit; current camera stops outside foreground activity
- [x] Add initial audio/visual co-occurrence association using a separate visual context frame (low-level only)
- [ ] Learn semantic visual concepts and generalize beyond low-level region-shape descriptors; brightness normalization and simple region descriptors are now present
- [x] Add a live zoomable/pannable neuron-synapse visualizer and individual engram editing; richer memory browsing and learning diagnostics remain outstanding
- [x] Add live app-process CPU/RAM, native heap, battery/thermal, estimated whole-device power/energy and native step/audio/vision latency diagnostics
- [ ] Run controlled repeatable throughput, per-stage latency and energy benchmarks; live timing estimates are present but are not a benchmark
- [x] Archive both neural-graph checkpoints and LearningCortex snapshots in the append-only 90 GiB shard store with verification, paired-generation manifests and recovery; [ ] replace the 256 MiB native whole-payload checkpoint with a true streaming/sharded graph serializer and transactional restore
- [ ] Cross-platform state-format tests and later desktop front ends

## First user-learning phase

The current source is prepared for an initial supervised and autonomous learning session. The main word-learning action stores a neural temporal engram and, when an acoustic candidate segment is available, also stores the temporal acoustic sequence with an optional written form. Anonymous listening does not require text. The synthesizer now reconstructs learned temporal acoustic frames, composes a recent utterance, and can pronounce an optional typed word only from user-taught grapheme mappings.

The visual path stores eight-frame temporal patterns containing whole-frame descriptors and tracked-region geometry. When microphone and camera are simultaneously enabled, completed utterances are linked to the current visual prototype and recognized sound units. LearningCortex sidecar v4 persists these traces and remains backward-compatible with v1-v3.

This is a first-learning foundation: teach and reinforce sounds, optionally map written forms, test approximate pronunciation, observe visual changes and collect audiovisual co-occurrence examples. It does not claim natural TTS, semantic scene understanding, causal reasoning or free-form language understanding.

**The source has not been built or tested.** Do not install an update until a signed build using the original production signing key is explicitly authorized and verified. Preserve the existing app data and export a backup before any update experiment.

## Completion tracking for the nine remaining areas
See [NINE_REMAINING_ITEMS.md](NINE_REMAINING_ITEMS.md) for the exact acceptance criteria and honest status of active graph paging, phoneme discovery, grapheme generalization, natural TTS, generative reasoning, semantic vision, unified memory browsing, controlled benchmarks, and build/device verification. A manual host benchmark source target is now available in `tests/neurocore_benchmark.cpp`; it has not been built or run. Protocol: [BENCHMARK_PROTOCOL.md](BENCHMARK_PROTOCOL.md).

No Gradle, CMake, NDK, APK or desktop build has been run. No host test or target-device test has been executed.


## User-taught learning cortex and large memory
- [x] Add source prototype for user-supervised acoustic prototypes and sound-to-written-form associations (no built-in alphabet or phoneme dictionary)
- [x] Add ordered user-taught phrase traces over learned sound IDs
- [x] Add whole-frame and user-labelled 27-value visual-region descriptor learning; semantic category recognition remains outstanding
- [x] Add bounded voice-profile adaptation statistics from user-provided samples
- [x] Add separate Android append-only 90 GiB learning shard store with 64 MiB chunks, SHA-256 verification, free-space checks, content-hash deduplication, paired neural/learning snapshot records, primary pair hash commit markers and atomic versioned manifest publication
- [x] Expose LearningCortex teaching/recall and sidecar persistence methods through JNI and the Kotlin bridge
- [x] Add Android teaching controls for user-labelled acoustic segments, visual prototypes and multi-word phrase traces
- [ ] Build a semantic visual descriptor producer; current 8x8 appearance and 27-value region descriptors remain low-level
- [x] Archive the existing native neural checkpoint as 64 MiB verified shard chunks and restore a verified snapshot if local copies fail; [ ] replace the 256 MiB native checkpoint format with a truly streaming/sharded graph serializer and transactional restore
- [x] Add temporal acoustic sequence alignment, explicit user-taught grapheme mapping and branch-aware multi-turn retrieval; [ ] add validated phoneme/letter alignment, self-supervised learning and generative reasoning
- [x] Add grayscale connected-component region segmentation, centroid/shape tracking and user-labelled 27-value region prototypes; [ ] add semantic object recognition and robust tracking across angle, lighting and occlusion
- [ ] Implement a full trainable neural vocoder/TTS; current voice profile is only adaptation metadata


## Additional learning systems added in source
- [x] Add an ordered dialogue-context graph: each learned turn links to the previous learned turn and stores user-provided text, sound-unit IDs and response
- [x] Add branch-aware response retrieval over all recognized acoustic units in the current utterance, plus exact user-text recall
- [x] Upgrade LearningCortex sidecar format to v3 with temporal acoustic prototypes while retaining v1/v2 loading
- [x] Expose dialogue-turn teaching and recall in JNI, Kotlin and Android UI
- [x] Keep transient acoustic feature segments discovered by change-point detection and allow user-labelled learning of the most recent segment
- [x] Add spatial visual descriptors from 8x8 luminance, horizontal/vertical edge maps and a global intensity histogram
- [x] Use learned voice-profile pitch, formant and breathiness parameters in the procedural vowel generator
- [x] Replace segment-level average-only matching with DTW-like temporal feature-sequence alignment; [ ] validate true phoneme/syllable identity and boundary quality on real speech
- [x] Add approximate synthesis from a user-taught segment's spectral/pitch prototype and concatenation of recognized learned units; [ ] implement natural consonant articulation, coarticulation and general word-level TTS
- [x] Add explicit dialogue parent-turn selection, branch continuation and reset-to-root controls; the selected branch pointer is persisted across app restarts and validated against the loaded dialogue graph
- [x] Archive neural graph and LearningCortex snapshots in verified shards; [ ] persist and restore the active full neural graph incrementally without loading a monolithic checkpoint (the current native payload remains capped at 256 MiB)
- [ ] Improve region segmentation and track continuity under occlusion, camera motion, rotation and strong lighting changes

## Newly completed source work (not yet built or runtime-tested)
- [x] Temporal acoustic prototypes retain up to 64 per-frame feature vectors, use duration-tolerant DTW-like matching and reinforce repeated samples by aligned frame averaging; sidecar format v3 loads v1/v2.
- [x] Separate written-form input lets the user map each learned sound/segment to a letter or grapheme; the app can concatenate recognized graphemes from the current utterance. This is user-supervised, not automatic alphabet discovery.
- [x] The segmenter now feeds temporal feature sequences into LearningCortex instead of reducing every segment to one average vector.
- [x] Add approximate spectral/pitch-based synthesis for a learned sound unit and concatenation of recent recognized learned words. It is not natural TTS and does not model full coarticulation.
- [x] Add grayscale connected-component region segmentation, region descriptors and centroid/shape track IDs; user can teach a label to a tracked region.
- [x] Normalize whole-frame visual descriptors by global contrast to reduce exposure variation; this does not provide rotation/scale/semantic invariance.
- [x] Add a zoomable/pannable live graph view for neurons, synapses and coarse activity, plus relabel/delete controls for individual neural engrams.
- [x] Add exact user-text dialogue recall and use all recognized current-utterance acoustic units for branch-aware dialogue turn matching.
- [x] Add basic battery current, estimated whole-device power/energy and native stage latency readouts.
- [x] Add source tests for temporal acoustic sequence persistence, region tracking, learned sound synthesis and engram editing; tests remain unexecuted.
- [ ] Full 90 GiB active neural-graph streaming, natural phoneme/word synthesis, semantic object recognition, free-form reasoning, controlled benchmarks and device validation remain incomplete.

