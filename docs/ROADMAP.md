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

## Next implementation milestone — user-taught sound memories
- [ ] Connect the recent auditory event sequence to the new engram API
- [ ] Add a teaching panel: listen, enter the word/label, teach, repeat with varied pronunciations
- [ ] Compare later sound patterns against stored engrams; show confidence and ask when uncertain
- [ ] Add explicit user correction and association editing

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
