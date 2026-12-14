# Architecture

Android UI and lifecycle live in Kotlin. The portable C++ core owns neural simulation, synaptic transmission and plasticity. JNI is a narrow boundary. Python is reserved for offline analysis and experiments, never one call per spike.

The initial neural model is a leaky-integrate-and-fire approximation with a simple pair-based STDP rule. The auditory front end produces sparse frequency-channel events from transient PCM frames. It has no pretrained ASR, vocabulary, Russian phonemes or scripted dialogue.

Speech learning will require a user-guided association layer: repeated acoustic patterns are linked to labels, letters and words only after teaching. The system must represent uncertainty and must not claim unsupported recognition.

The visual encoder is a low-level grayscale contrast/frame-change scaffold connected to CameraX. It emits sparse visual events into the neural network; it is not object recognition, OCR or scene understanding.

The C++ core must remain independent of Android APIs so it can later be reused by Windows, Linux and macOS.

## Neural memory model

A memory is not represented as a single database row or assumed to require one brand-new neuron. NeuroCore has an experimental neural-engram prototype:

1. An incoming cue is represented by a sparse set of sensory neuron IDs.
2. On first teaching, the core allocates a small assembly of four neurons.
3. Cue neurons connect to the assembly; assembly neurons receive recurrent links.
4. The human-provided label is metadata attached to the engram. It is not a pretrained vocabulary.
5. Repeated sufficiently similar cues find the existing engram and strengthen its cue-to-assembly synapses and repetition strength instead of creating a duplicate assembly.
6. A sufficiently different cue can form a new assembly.
7. The engram, cue signature, neuron IDs, repetition count, strength and synapses are saved with the neural state.

The original engram matching method uses Jaccard overlap over cue-neuron sets. The additional LearningCortex uses nearest-prototype acoustic matching, ordered sound-ID phrase recall, and cosine-like visual descriptor matching. These are research baselines, not biologically complete perception or language understanding mechanisms. LearningCortex methods are exposed through JNI and the Kotlin bridge; they are not yet presented in a dedicated Android teaching UI.

## Auditory perception pipeline

The JNI boundary segments incoming microphone frames into utterances using an adaptive RMS noise-floor gate with separate start/stop thresholds and a 450 ms silence finalization window. Each utterance is encoded relative to its own start across eight 320 ms temporal bins; utterances longer than 2.56 seconds saturate into the final bin. Each of the 24 auditory channels maps to a distinct feature-neuron ID per bin, yielding up to 192 spectral/time feature IDs. Segmentation is based on PCM sample counts, not AudioRecord read-call count. The current utterance cue is visible while speaking; after silence, the last finalized utterance remains available for teaching. Up to eight finalized utterance cues are also kept transiently in a short queue. NeuroChat looks up each cue against user-taught engrams and displays the resulting sequence of known labels; unknown segments are shown as an ellipsis. This is a sequence of independently recognized taught units, not free-form language understanding or response generation.

The 24-channel encoder currently calculates:
- per-frame RMS level for signal normalization;
- Goertzel-style energy estimates across 24 frequency channels;
- per-channel energy history and positive spectral-flux/onset strength;
- a coarse autocorrelation pitch estimate and its confidence for voiced frames.

Pitch confidence and onset strength modulate the amplitude of input spikes. The persistent cue combines the original 192 spectral/time IDs with 32 coarse pitch-contour IDs (192..223) and 32 onset-class IDs (224..255), for up to 256 auditory IDs. Optional visual events occupy IDs 256..511, giving a combined cue of up to 512 unique feature IDs. Pitch is smoothed across consecutive frames before quantization. Existing learned cues retain their original IDs and remain readable; new teaching examples can include all 256 sensory feature IDs. The added pitch/onset dimensions are deliberately coarse and are not phoneme or syllable labels.

This is low-level acoustic feature extraction, not phoneme detection, word recognition, or calibrated speech understanding. A 20 ms frame also limits pitch-estimation precision; the estimate is coarse and needs empirical validation with real voices and noise.

PCM samples are copied only into transient processing buffers and are not written to audio files by this pipeline. Utterance segmentation uses a simple adaptive RMS gate with hysteresis, not a robust voice activity detector: quiet speech, music, background noise and long pauses can still cause missed or split utterances. The 450 ms silence threshold and adaptive bounds require device testing and may need calibration.

## Confidence-aware recall

Legacy unordered word engrams use Jaccard overlap over feature sets. Current user-taught sound labels and spoken-response associations use dynamic time warping over frame-level Jaccard distances. Both use an experimental 0.65 cutoff and return unknown below it. Neither score is a calibrated probability; both are similarity heuristics.

## Procedural voice prototype

The first voice milestone adds a native C++ source-filter synthesizer. It generates an open-vowel-like sound from a periodic excitation and three broad formant bands, then returns temporary PCM samples to Android AudioTrack for playback. No pretrained TTS model, recorded voice, cloud service or stored raw speech is used.

This is only the first sound generator, not yet a learned speaking voice. The next learning stage must associate user-taught acoustic patterns with controllable vocal parameters and sequence those units into syllables and words. The generated vowel is a procedural demonstration, not a word NeuroCore has learned.


## User-taught phrase-to-response association

The response-learning UI stores user-written answers separately from word engrams. Response recall now uses a temporal sequence matcher over up to eight utterance-relative acoustic frames rather than comparing only one unordered set. The matcher uses dynamic time warping over per-frame Jaccard distances, so frame order and coarse duration variation contribute to the score. It remains a small supervised memory system: it does not infer grammar, generate novel language, or understand arbitrary questions.


## Dedicated association memory and state formats v4-v6

Spoken-cue → response learning now has a separate `AssociationTrace` collection rather than reusing a word engram's label. Each record stores an independent cue signature, response text, repetition count and reinforcement time. Matching uses the same experimental Jaccard baseline and 0.65 cutoff as the early engram matcher. This is still direct cue retrieval, not context-aware dialogue.

State format version 5 appends temporal response associations after the version-4 association collection. Version 6 appends ordered temporal sound engrams after those response associations. The loader continues to accept versions 1 through 5; older states load with empty newer collections. On the next successful save they are written in version 6. Existing neuron, synapse and engram records retain their prior field order. Android metadata now reports schema 6. The migration path and source-level round-trip tests are implemented, but the tests have not been compiled or executed.


## Multi-dimensional auditory signatures

Newly taught auditory patterns may contain up to 256 sensory IDs: the original 24-channel × 8-bin spectral/time map, a four-part utterance-relative smoothed pitch contour with eight pitch bands per part, and four onset-strength classes per original temporal bin. These extra dimensions are stored in the existing cue-ID arrays, so the version-4 binary layout does not change and legacy memories are not rewritten. Pitch tracking is a smoothed coarse autocorrelation estimate; it is not a robust fundamental-frequency tracker. Similarity remains Jaccard overlap and can still confuse different sounds. No phoneme or syllable segmentation is claimed.


## Temporal response memory (state format v5)

Each response association stores an ordered sequence of up to eight sparse acoustic frames. The JNI adapter reconstructs frame groups from the existing utterance-relative spectral, pitch and onset feature IDs and, when the camera is enabled, appends the current visual feature set as a separate ninth context frame. The core compares two sequences using dynamic time warping with per-frame Jaccard distance. This allows limited timing variation while retaining coarse order. The matcher also requires the visual modality to agree: a sequence taught with a visual context is not treated as an audio-only match. Teaching a sufficiently similar sequence updates the existing response and reinforcement count; a dissimilar sequence creates a separate record. This is temporal pattern matching, not phoneme recognition or a language model.

The v5 state appends temporal response associations after the v4 association records. The v6 state appends user-taught temporal sound engrams after those. Loaders for v1-v5 remain supported; old states start with empty newer collections and are upgraded on their next save. Existing engrams and v4 response associations retain their data.

## Visual perception input

When the user explicitly enables the camera and grants permission, CameraX supplies Y-plane luminance frames. The app downsamples each frame to 96×96 and sends it to the native visual encoder. The encoder extracts sparse local contrast and frame-to-frame change events, stimulates neural units 256..511, and exposes the latest visual feature set to the cue snapshot used for multimodal teaching. Only the current frame and previous grayscale frame are held in memory; no photo or video file is written. Turning the camera off resets the visual encoder. Camera processing is currently tied to the foreground activity; it does not continue after the app leaves the foreground. This stage is not object recognition, OCR, face recognition or semantic scene understanding.


## Temporal acoustic engrams

Word/sound teaching now uses an ordered temporal engram collection. The user can teach isolated sounds, syllable-sized samples, or whole words by speaking each unit and entering its label. Each trace stores up to nine sparse frames, reinforcement count, strength and timestamp, and is linked to a neural engram assembly created or reinforced from the flattened cue. Similarity uses the same dynamic-time-warping frame matcher as spoken responses, so order is retained and moderate timing variation is tolerated. A corrected label reinforces and relabels a sufficiently similar trace. This is user-supervised pattern learning: the system does not yet discover phoneme boundaries automatically inside continuous speech, and it does not come with a phoneme inventory.


## Current persistence capacity boundary

The current binary checkpoint loader limits a single state payload to 256 MiB, and Android import limits the full file to approximately 257 MiB. This is a deliberate safety cap for the current whole-payload in-memory serializer; it is not the planned 50 GB learning-storage quota. Sharded/streaming state files, quota enforcement, compaction and long-running storage benchmarks have not been implemented. Do not claim the current build can safely hold 50 GB of learned data.


## Streaming sub-word boundary discovery

A bounded C++ segmenter now receives one acoustic feature frame per 20 ms audio chunk while speech is active. It detects change points from normalized 24-band spectral-shape distance, reliable voiced-pitch movement and onset change. Candidate boundaries are injected into the live neural input as boundary-class events. The segmenter has no phoneme labels, word inventory, language model or pretrained recognizer.

This only discovers candidate acoustic regions. It does not yet learn stable phoneme identities, syllable structure, spelling, or coarticulation rules. A completed segment is currently used to emit a boundary event; the segment contents are not yet stored as a separate persistent learned-unit record. Thresholds and minimum segment duration need target-device validation.


## User-taught learning cortex (source prototype)
- `LearningCortex` stores user-labelled acoustic prototypes, explicit sound-to-writing associations, ordered phrase traces, visual feature prototypes and a small adaptive voice profile.
- The system has no built-in alphabet, phoneme inventory, dictionary, grammar, object labels or pretrained speech model. A user must provide every label and correction.
- Acoustic recognition compares a 24-band feature signature, pitch confidence and onset. It is a nearest-prototype research baseline; it does not yet infer phonemes from arbitrary speech.
- Phrase traces are ordered sequences of already learned sound IDs. This is phrase recall, not generative language understanding.
- Visual recognition compares supplied numeric descriptors only. The existing camera encoder still does not produce semantic object descriptors; a dedicated feature-learning pipeline and UI integration remain required.
- Voice adaptation currently learns bounded pitch/formant control statistics from user-provided measurements. It is not a voice clone or complete speech synthesizer.

## 90 GiB learning-data store
- The Android `LearningShardStore` keeps large learned-data records separately from the compact native checkpoint.
- Logical quota: 90 GiB, with 64 MiB immutable chunks, SHA-256 verification, fsynced temporary writes and an atomically replaced manifest.
- It checks free disk space before each chunk and never silently deletes old learning data.
- The current native checkpoint loader remains capped at 256 MiB; the shard store is a generic append-only large-record facility and is not yet wired to serialize the live neural graph or LearningCortex snapshots. It does not automatically migrate existing checkpoint bytes or make the entire neural graph streamable. Integration of sharded records into neural-state loading, compaction, backup/export and restore remains outstanding.


## Dialogue context and segmented sound units
- Change-point segments are retained only as compact acoustic feature summaries (24 spectral bands, pitch estimate/confidence and onset); raw PCM is not stored.
- A user may label the latest segment as a sound/sub-word unit. The detected boundary is a signal-change candidate, not a guaranteed phoneme boundary.
- Dialogue turns form a directed chain: previous learned turn ID, current recognized sound ID, user-provided text and user-provided response. Retrieval is conditioned on the previous turn.
- The current Android flow follows the latest stored dialogue turn. Branch selection and explicit conversation reset are not yet implemented.
- LearningCortex sidecar format v2 stores dialogue turns and continues to load v1 sidecars.
- Visual exemplars now use a 256-value descriptor: 8x8 average luminance, 8x8 horizontal-gradient magnitude, 8x8 vertical-gradient magnitude and a 64-bin intensity histogram. This is a simple appearance descriptor, not semantic object understanding.
- The procedural voice generator applies learned pitch/formant/breathiness controls, but still generates only an open-vowel-like sound; it cannot yet synthesize arbitrary learned phonemes or words.
