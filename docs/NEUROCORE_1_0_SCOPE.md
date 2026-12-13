# NeuroCore 1.0 — complete architecture scope

## Product goal

NeuroCore is a locally running, user-taught experimental artificial neural system. It starts without a pretrained language model, vocabulary, phoneme inventory, object labels, or scripted dialogue. The owner supplies examples and corrections. Android on ARM64 is the first target; the portable C++ core is designed for later desktop front ends.

This document defines the full intended first architecture. A checked item means source exists, not that it has passed a device test. A source-only scaffold must never be described as a working capability.

## Non-negotiable data and privacy rules

- Raw microphone PCM and camera frames are transient processing inputs. Do not write them to disk by default.
- Persist learned feature representations, user labels, associations, neural state, and model parameters.
- Camera and microphone have independent controls. Full brain stop stops simulation and sensors but does not erase learned state.
- Keep the Android application ID and release signing certificate stable. Every update increments versionCode.
- Keep state format versioned and checksummed. Migrate old formats losslessly; never initialize a blank brain over an unreadable existing state.
- Keep rolling local checkpoints and user-controlled export/import. Do not make uninstall or reinstall a required update procedure.
- Do not run Gradle, CMake, NDK, APK, or desktop builds without explicit owner approval.

## System layers

### 1. Neural simulation core (C++)

- Neuron populations and configurable neuron models.
- Membrane integration, thresholds, refractory state, electrical input and output spikes.
- Excitatory and inhibitory synapses, sparse connectivity and local circuit motifs.
- Pair-based and later triplet/eligibility-based plasticity.
- Event-driven simulation scheduling and bounded queues.
- Population activity, firing-rate and stability diagnostics.
- Deterministic seeded experiments and resource limits for mobile devices.

Current source: LIF-like neuron, sparse starter topology, event propagation and pair-based STDP. This is a research prototype, not a biologically complete brain.

### 2. Sensory systems

**Audition**
- Transient PCM ingestion, amplitude/noise handling and utterance segmentation.
- Multi-resolution spectral, onset, pitch-contour and temporal features.
- Learnable sub-word acoustic units, syllables, words and longer sequences.
- User correction and uncertainty-aware retrieval.

Current source: 24 frequency channels, coarse pitch/onset features, eight utterance-relative time bins and a simple RMS/silence gate. Stable phoneme and syllable learning is not implemented.

**Vision**
- Camera lifecycle independent of microphone.
- Transient frame preprocessing, luminance/contrast, edges, motion and spatial features.
- Learnable visual primitives, object-part assemblies and temporal object tracking.
- Audio/visual binding and user-taught object labels.

Current source: early low-level visual encoder scaffold only; camera capture and visual learning are not connected.

### 3. Memory and association

- Working memory for active sensory sequences and current task context.
- Long-term engram assemblies with rehearsal, reinforcement and forgetting controls.
- Episodic sequence memory and semantic/concept associations.
- Explicit user correction, conflict handling and provenance of taught facts.
- Cue-to-label, cue-to-response, concept-to-concept and cross-modal associations.
- Confidence, ambiguity and unknown states.

Current source: persistent engram memories with cue signatures, assembly neurons, repetition strength and Jaccard-based recall. Android now exposes an initial spoken-cue-to-user-written-response teaching mode by storing the response in the existing engram label field. This preserves the version-3 state schema but is only direct retrieval: it is not contextual dialogue, compositional language understanding, or reasoning.

### 4. Learning and cognition

- Supervised learning from user examples and corrections.
- Temporal sequence learning for sub-word units and phrases.
- Associative recall and competition between candidate memories.
- Concept formation from repeated cross-context examples.
- Rule/causal hypothesis formation with evidence tracking and correction.
- Goal/task state and working-context management.

These capabilities require dedicated implementations and experiments; they are not implied by the presence of the neuron simulator.

### 5. Language and communication

- Learn sound-to-unit, unit-to-letter, word-to-concept mappings from scratch.
- Learn user-taught phrase/response pairs and multi-turn context.
- Compose responses only from learned units and associations; expose unknown gaps rather than fabricate knowledge.
- Learn controllable vocal parameters and sequence them into learned pronunciations.
- NeuroChat text/voice interface and listen-without-speaking mode.

Current source: one-word cue recall, sequence display, initial phrase-to-response storage/retrieval, and a procedural open-vowel sound generator. Full language, dialogue and learned TTS are not implemented.

### 6. Android application and observability

- Independent microphone and camera controls with explicit permission state.
- Foreground service for allowed background microphone use and clear persistent notification.
- Full stop, safe checkpoint, backup/restore and recovery status.
- Brain visualizer with pan/zoom, neuron populations, synapses and live spike events.
- Memory/association browser with inspect, correct and reinforce actions.
- Performance panel: CPU, memory, temperature, battery, event throughput and latency.
- User-visible logs and diagnostic export without raw sensor recordings.

Current source: Compose controls, microphone foreground service, memory teaching/recall, state export/import, and a basic live perception panel. Visualizer, camera integration and performance telemetry remain unfinished.

### 7. Python research tools

Python is for offline experiment orchestration, analysis, plotting and reproducible evaluation. It must not be called for every neural spike and must not become a hidden pretrained-language dependency.

### 8. Portability

The C++ core and state format must remain platform-neutral. Android is first. Linux, Windows and macOS front ends come only after the core interfaces and state migrations are stable.

## Implementation order

1. Stabilize and statically review current state persistence, JNI synchronization and the existing Android workflow.
2. Add dedicated versioned association records and a lossless migration from state formats 1, 2 and 3; retain old engrams unchanged.
3. Build temporal auditory learning: stable multi-frame descriptors, sub-word units, syllable sequences, correction and calibration.
4. Add working memory, episodic sequence memory and context tracking.
5. Add learned phrase-response retrieval and multi-turn dialogue without preloaded scripts or a pretrained LLM.
6. Connect camera lifecycle and visual feature learning; add audio/visual associations.
7. Add visualizer, memory browser, performance diagnostics and user controls.
8. Add learned vocal-unit sequencing and evaluate speech intelligibility.
9. Add repeatable automated tests and target-device measurements; only then prepare a release build after explicit approval.

## Verification language

- “Implemented in source” means code has been written.
- “Statically reviewed” means source was inspected for consistency; it does not prove compilation.
- “Build verified” requires an authorized build.
- “Device verified” requires actual runtime testing on the target phone.
- Do not mark a feature complete merely because a UI control or interface exists.
