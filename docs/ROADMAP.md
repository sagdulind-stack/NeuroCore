# Development roadmap

## Implemented in source (not yet built or runtime-tested)
- [x] Repository and Android application skeleton
- [x] Kotlin Android activity and user-visible foreground brain service
- [x] C++ leaky-integrate-and-fire neural simulation prototype
- [x] Deterministic sparse sensory-to-association starter topology
- [x] Pair-based STDP prototype
- [x] Microphone PCM capture into transient 20 ms frames
- [x] Cochlea-inspired 24-channel auditory event encoder (not a pretrained ASR)
- [x] JNI path from PCM frames to neural input spikes
- [x] Versioned, checksummed local brain-state serialization and periodic checkpoints
- [x] Neural engram memory model: repeated cues reinforce existing assemblies; novel cues create small neuron assemblies and synaptic links
- [x] Memory cue signatures, repetition strength and assembly topology included in version-2 saved state (version-1 state files remain readable)
- [x] Early grayscale contrast/motion visual encoder source scaffold (camera not connected)

## App update and learned-data safety
- [x] Keep Android application ID stable and increment the package version code for the next update
- [x] Add serialized JNI access so saves cannot race simulation or teaching
- [x] Add three rolling local brain-state backup generations
- [x] Save immediately after teaching, periodically during service operation, and after the simulation thread stops
- [x] Recover from a valid backup; refuse to overwrite data when all existing state files are invalid
- [x] Add validated user-controlled backup export and restore
- [x] Document same-signing-key, same-package, monotonic-versionCode release requirements
- [ ] Runtime-test in-place APK update and backup restore with a populated brain state after build authorization

## Next implementation milestone — user-taught sound memories
- [x] Connect a rolling 2.56-second auditory cue window to the engram API using eight temporal bins
- [x] Add an Android teaching panel: listen, capture cue, enter a label, teach, and inspect learned memory summaries
- [x] Add a preliminary recall lookup action and explicit cue-window reset
- [ ] Validate that repeated pronunciations produce stable enough acoustic signatures
- [x] Compare later sound patterns against stored engrams and expose similarity score plus candidate label
- [x] Show an explicit unknown/uncertain result below the experimental match threshold
- [ ] Add explicit user correction and association editing

## Voice and richer auditory processing
- [x] Add an initial native procedural voice source-filter generator for an open-vowel-like sound
- [x] Add Android playback control for the first generated vowel sound
- [x] Add per-channel energy history and spectral-flux contribution to auditory event strength
- [ ] Learn vocal parameters from user-taught sounds without retaining raw PCM recordings
- [ ] Build a sequence model that joins learned sound units into syllables and words
- [ ] Add pitch-contour and duration features with stable timing across audio frames
- [ ] Allow the user to teach/correct a generated pronunciation and reinforce its acoustic units

## Later milestones
- [ ] User-guided acoustic pattern teaching and word association (empty at first; no preloaded vocabulary)
- [ ] Utterance segmentation, confidence scoring and unknown-pattern handling
- [ ] Chat/teaching interface and correction workflow
- [ ] More biologically grounded auditory processing and temporal plasticity
- [ ] CameraX permissions, foreground camera service and visual frame pipeline
- [ ] Visual feature learning and audio/visual association
- [ ] Brain visualizer, memory browser and learning diagnostics
- [ ] CPU, RAM, thermal, latency and battery measurements
- [ ] Cross-platform state-format tests and later desktop front ends

No Gradle, CMake, NDK, APK or desktop build has been run.
