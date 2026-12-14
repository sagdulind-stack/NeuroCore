# Autonomous perception and optional teaching

## First-stage learning pipeline

- With the user explicitly enabling the microphone, the foreground service receives transient 20 ms PCM frames and passes them to the native acoustic encoder. PCM is not written to files.
- At each completed utterance, the native layer stores compact temporal acoustic feature sequences as anonymous prototypes. No label, letter, dictionary entry, or written form is required. Similar repeated samples reinforce an existing prototype.
- The user may later attach an optional sound label and written form to a learned acoustic unit. Written forms are not a prerequisite for listening or anonymous learning.
- When self-speech is independently enabled, the service may attempt to pronounce a new utterance after all its recognized acoustic units have reached three observations. It uses stored temporal acoustic frames, not a pretrained voice model, and pauses the microphone during playback to avoid echo reinforcement.
- The synthesizer also supports a user-entered word made from already taught written forms. It uses longest-match composition of the user's own grapheme-to-sound mappings; if any part is unknown, it returns no audio rather than inventing a pronunciation.
- Camera input remains an independent control. CameraX processes reduced grayscale frames while the Activity is in the foreground. No photo or video file is saved.
- The visual encoder detects up to 16 heuristic regions and assigns short-lived track IDs between frames. Every eighth-frame temporal sample stores a sequence of normalized whole-frame descriptors plus region position/size/area features. This lets the learner compare short visual changes and coarse object movement patterns over time.
- When both camera and microphone are enabled, each completed utterance is linked to the most recently observed visual prototype and the recognized sound-unit IDs. These cross-modal traces are checkpointed in the LearningCortex sidecar.
- Anonymous auditory storage is bounded to 8,192 acoustic prototypes, visual storage to 4,096 frame prototypes, temporal visual storage to 2,048 traces, and cross-modal traces to 16,384. At capacity, only sufficiently similar existing prototypes are reinforced; unrelated new samples are not silently added.
- The observer loop checkpoints learning after each completed utterance through the existing protected state store.

## Persistence and migration

- LearningCortex sidecar format v4 appends temporal visual sequences and cross-modal associations. Its loader retains support for v1, v2 and v3 sidecars.
- The existing Android application ID is unchanged. The source version is 0.9.0-dev / versionCode 9. Do not uninstall or clear app data as an update workaround.
- The native graph checkpoint format is separate from the LearningCortex sidecar version. The 90 GiB shard quota remains a historical snapshot archive, not a 90 GiB active graph.

## Scientific boundaries

- Acoustic change points are not guaranteed phoneme boundaries. A learned unit may be a sound, syllable, or whole utterance depending on segmentation.
- Temporal synthesis preserves approximate changes in spectrum, pitch and onset and smooths joins. It is not natural TTS: consonant articulation, coarticulation, prosody and speaker identity remain limited.
- The written-form composer can pronounce only sequences whose grapheme chunks the user has explicitly taught. It does not infer an alphabet, spell unseen words, or understand grammar.
- Temporal video memory learns low-level appearance changes and region trajectories. Track IDs are heuristic and can break under occlusion, camera movement, scale, rotation or complex backgrounds. It is not semantic object recognition, OCR, or scene understanding.
- Cross-modal associations record visual/audio co-occurrence. They do not establish causal relationships, object identity, or human-like understanding.
- Camera observation is foreground-only. Android restricts background camera access; the camera stops when the Activity is no longer in the foreground. The microphone can continue in its user-started foreground service, subject to Android and device-vendor policies.
- Turning off microphone, camera or self-speech stops that function without deleting learned memories. Raw PCM and camera frames remain transient buffers; only derived features and associations are retained.
- These source changes have not been built or run on a device. No build or test command was executed.
