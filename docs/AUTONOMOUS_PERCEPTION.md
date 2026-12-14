# Autonomous perception and optional teaching

## First learning phase

- With the user explicitly enabling the microphone, the foreground service receives transient 20 ms PCM frames and passes them to the native acoustic encoder. PCM is not written to files.
- At each completed utterance, the native layer stores compact temporal acoustic feature sequences as anonymous prototypes. No label, letter, dictionary entry, or written form is required.
- Similar repeated samples reinforce an existing prototype. A later user-provided sound label and optional written form can attach meaning and grapheme information to that acoustic prototype.
- The observer loop checkpoints learning after each completed utterance through the existing protected state store.
- Camera input remains an independent control. CameraX processes reduced grayscale frames while the app's Activity is in the foreground. The app does not save photos or video.
- While the camera is enabled, the app samples a normalized whole-frame descriptor at a throttled interval and clusters it without a label. Later user labels can be attached without replacing the underlying visual prototype. Automatic visual storage is bounded to 4,096 prototypes; matching examples continue to reinforce existing prototypes.
- Anonymous auditory storage is bounded to 8,192 acoustic prototypes. At capacity, only sufficiently similar existing prototypes are reinforced; unrelated new samples are not silently added.
- Self-speech is a separate opt-in control. After a learned acoustic unit has been observed at least three times, the service may make one automatic vocalization attempt for that unit. The microphone is paused during playback to avoid training on the app's own echo.

## Important boundaries

- This first autonomous voice action is a procedural approximation generated from the learned acoustic prototype. It is not natural TTS and does not prove that the system has discovered a human word or its meaning.
- A true word-level utterance can be vocalized only to the extent that the current acoustic segmenter yields stable units. Automatic phoneme discovery, linguistic composition and natural coarticulation remain future work.
- Camera observation is foreground-only in this implementation. Android restricts background camera access; the camera stops when the Activity is no longer in the foreground. The microphone can continue in its user-started foreground service, subject to Android and device-vendor policies.
- Turning off microphone stops new audio capture. Turning off camera unbinds CameraX and resets the transient visual encoder. Turning off self-speech prevents automatic playback. None of these controls deletes learned memories.
- Raw PCM frames and camera frames are transient processing buffers. Only derived acoustic/visual features and explicitly taught associations are retained.
- These source changes have not been built or run on a device. No build or test command was executed.
