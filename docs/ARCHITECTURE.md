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

The original engram matching method uses Jaccard overlap over cue-neuron sets. The additional LearningCortex uses temporal acoustic-sequence matching, ordered sound-ID phrase recall, branch-aware dialogue retrieval, and cosine-like visual descriptor matching. The Android UI now exposes user teaching, grapheme mapping, tracked visual-region labels, dialogue branches, and approximate learned-unit playback. These remain research baselines, not biologically complete perception or language understanding mechanisms.

## Auditory perception pipeline

The JNI boundary segments incoming microphone frames using an adaptive RMS noise-floor gate, separate start/stop thresholds, a two-frame speech-start hysteresis and a 450 ms silence finalization window. An utterance is forcibly finalized at 2.56 seconds so the eight 320 ms temporal bins do not saturate indefinitely. Each of the 24 auditory channels maps to a distinct feature-neuron ID per bin, yielding up to 192 spectral/time feature IDs. Segmentation is based on PCM sample counts, not AudioRecord read-call count. The current utterance cue is visible while speaking; after silence, the last finalized utterance remains available for teaching. Up to eight finalized utterance cues are also kept transiently in a short queue. NeuroChat looks up each cue against user-taught engrams and displays the resulting sequence of known labels; unknown segments are shown as an ellipsis. This is a sequence of independently recognized taught units, not free-form language understanding or response generation.

The 24-channel encoder currently calculates:
- per-frame RMS level for signal normalization;
- Goertzel-style energy estimates across 24 frequency channels;
- per-channel energy history and positive spectral-flux/onset strength;
- a coarse autocorrelation pitch estimate and its confidence for voiced frames.

Pitch confidence and onset strength modulate the amplitude of input spikes. The persistent cue combines the original 192 spectral/time IDs with 32 coarse pitch-contour IDs (192..223) and 32 onset-class IDs (224..255), for up to 256 auditory IDs. Optional visual events occupy IDs 256..511, giving a combined cue of up to 512 unique feature IDs. Pitch is smoothed across consecutive frames before quantization. Existing learned cues retain their original IDs and remain readable; new teaching examples can include all 256 sensory feature IDs. The added pitch/onset dimensions are deliberately coarse and are not phoneme or syllable labels.

This is low-level acoustic feature extraction, not validated phoneme detection, automatic word recognition, or calibrated speech understanding. A temporal segmenter detects spectral change points, and the LearningCortex retains up to 64 per-frame acoustic feature vectors per user-labelled segment. It compares sequences with a DTW-like distance, uses a modest insertion/deletion penalty for speaking-duration variation, reinforces repeated examples by aligning and averaging their frames, and rejects close ambiguous matches with a score-margin check. The user still supplies the sound label and written grapheme; change points are not guaranteed phoneme boundaries. A 20 ms frame also limits pitch-estimation precision; the estimate is coarse and needs empirical validation with real voices and noise.

PCM samples are copied only into transient processing buffers and are not written to audio files by this pipeline. Utterance segmentation uses a simple adaptive RMS gate with hysteresis, not a robust voice activity detector: quiet speech, music, background noise and long pauses can still cause missed or split utterances. The 450 ms silence threshold and adaptive bounds require device testing and may need calibration.

## Confidence-aware recall

Legacy unordered word engrams use Jaccard overlap over feature sets. Temporal brain memories and response associations use dynamic time warping over sparse frame overlap. LearningCortex acoustic units use DTW-like alignment over 24-band spectral, pitch and onset feature frames, with a minimum score and a best-versus-runner-up margin. Visual descriptors use cosine-like similarity. None of these scores is a calibrated probability; all remain similarity heuristics that require target-device evaluation.


## Autonomous auditory observation and optional self-speech

When the user enables the microphone, the foreground service watches for completed utterances. Each utterance's candidate acoustic segments are added to LearningCortex with empty user label and empty written form. DTW-like matching clusters sufficiently similar sequences and reinforces their repetition counts. Later user teaching can attach a sound label and optional written form; anonymous reinforcement never erases a label already supplied by the user. The observer checkpoints the updated LearningCortex and neural state through BrainStateStore.

Self-speech is independently opt-in. After a learned acoustic unit reaches three observations, the service may synthesize the latest utterance from its learned units once per unit. It pauses AudioRecord during AudioTrack playback to prevent the microphone from capturing and reinforcing the application's own output. This is a rule-based first vocalization attempt, not independent linguistic intention, natural TTS, or proof of word-level understanding.

Camera input remains independently controlled and bound to the foreground Activity. The current app does not run camera capture in the background. Android background camera restrictions are respected; the camera stops when the Activity leaves the foreground. Audio capture can continue in the user-started microphone foreground service, subject to OS and vendor policies.

## Temporal learned speech composition

The voice synthesizer now accepts up to 64 stored acoustic frames and synthesizes each frame from its learned spectrum, pitch confidence, pitch and onset, with a short overlap crossfade between frames. JNI uses the stored temporal prototype when replaying a recognized learned unit and composes a recent utterance from its recognized units. An optional text composer performs longest-match lookup over written forms explicitly attached by the user, then concatenates the corresponding learned units. If any portion of the entered form is unknown, playback is rejected instead of guessed. This provides a first user-taught word-composition path without a pretrained alphabet or TTS model; it remains approximate and is not natural coarticulated speech.

## Procedural voice prototype

The first voice milestone adds a native C++ source-filter synthesizer. It generates an open-vowel-like sound from a periodic excitation and three broad formant bands, then returns temporary PCM samples to Android AudioTrack for playback. No pretrained TTS model, recorded voice, cloud service or stored raw speech is used.

The voice core now also creates an approximate sound unit from a user's learned spectral/pitch prototype and can concatenate recent recognized learned units with short pauses. This is not a natural phoneme synthesizer: consonant articulation, coarticulation, prosody, stable speaker identity and arbitrary text-to-speech are not solved. The open vowel remains a procedural demonstration.


## User-taught phrase-to-response association

The response-learning UI stores user-written answers separately from word engrams. Each dialogue turn is linked to a parent turn, so the user can select a branch or reset to the root. Turn cues can include all recognized learned acoustic units in the current utterance; exact user-text recall is also available. The active branch is persisted in app preferences and validated against the loaded graph. This is supervised retrieval, not free-form reasoning: it does not infer grammar, invent answers or understand arbitrary questions.


## Dedicated association memory and state formats v4-v6

Spoken-cue → response learning now has a separate `AssociationTrace` collection rather than reusing a word engram's label. Each record stores an independent cue signature, response text, repetition count and reinforcement time. Matching uses the same experimental Jaccard baseline and 0.65 cutoff as the early engram matcher. This is still direct cue retrieval, not context-aware dialogue.

State format version 5 appends temporal response associations after the version-4 association collection. Version 6 appends ordered temporal sound engrams after those response associations. The loader continues to accept versions 1 through 5; older states load with empty newer collections. On the next successful save they are written in version 6. Existing neuron, synapse and engram records retain their prior field order. Android metadata now reports schema 6. The migration path and source-level round-trip tests are implemented, but the tests have not been compiled or executed.


## Multi-dimensional auditory signatures

Newly taught auditory patterns may contain up to 256 sensory IDs: the original 24-channel × 8-bin spectral/time map, a four-part utterance-relative smoothed pitch contour with eight pitch bands per part, and four onset-strength classes per original temporal bin. These extra dimensions are stored in the existing cue-ID arrays, so the version-4 binary layout does not change and legacy memories are not rewritten. Pitch tracking is a smoothed coarse autocorrelation estimate; it is not a robust fundamental-frequency tracker. Similarity remains Jaccard overlap and can still confuse different sounds. No phoneme or syllable segmentation is claimed.


## Temporal response memory (state format v5)

Each response association stores an ordered sequence of up to eight sparse acoustic frames. The JNI adapter reconstructs frame groups from the existing utterance-relative spectral, pitch and onset feature IDs and, when the camera is enabled, appends the current visual feature set as a separate ninth context frame. The core compares two sequences using dynamic time warping with per-frame Jaccard distance. This allows limited timing variation while retaining coarse order. The matcher also requires the visual modality to agree: a sequence taught with a visual context is not treated as an audio-only match. Teaching a sufficiently similar sequence updates the existing response and reinforcement count; a dissimilar sequence creates a separate record. This is temporal pattern matching, not phoneme recognition or a language model.

The v5 state appends temporal response associations after the v4 association records. The v6 state appends user-taught temporal sound engrams after those. Loaders for v1-v5 remain supported; old states start with empty newer collections and are upgraded on their next save. Existing engrams and v4 response associations retain their data.

## Temporal visual memory and cross-modal episodes

The Android observer samples a normalized 256-value frame descriptor together with up to 16 tracked region position/size/area records. Eight sampled observations form a temporal visual sequence. LearningCortex v4 compares these sequences with a DTW-like cosine distance, reinforces similar sequences and persists them separately from static visual prototypes. This is a low-level temporal pattern representation, not semantic object recognition.

When an utterance completes while the camera is enabled, the native observer links the most recent visual prototype ID with the recognized acoustic unit IDs. These cross-modal traces are persisted in the LearningCortex sidecar and can be reinforced by repeated co-occurrence. They represent temporal co-occurrence only; no causal or semantic meaning is inferred automatically.

## Visual perception input

When the user explicitly enables the camera and grants permission, CameraX supplies Y-plane luminance frames. The app downsamples each frame to 96×96 and sends it to the native visual encoder. The encoder extracts sparse local contrast and frame-to-frame change events, stimulates neural units 256..511, and exposes the latest visual feature set to the cue snapshot used for multimodal teaching. A separate 8×8 luminance/gradient/histogram descriptor is normalized by global contrast. Connected-component segmentation produces up to 16 candidate regions per frame; a centroid/shape matcher assigns short-lived track IDs. The user can teach a label to a selected region using a 27-value descriptor containing normalized size, luminance histogram, edge-orientation histogram and relative spatial occupancy. Only the current frame and previous grayscale frame are held in memory; no photo or video file is written. Turning the camera off resets the visual encoder. Camera processing is currently tied to the foreground activity; it does not continue after the app leaves the foreground. This stage is not semantic object recognition, OCR, face recognition or scene understanding. Region IDs are heuristic tracks and can break under occlusion, camera motion, rotation, scale changes or complex backgrounds. Whole-frame and region prototypes are user-labelled appearance templates.


## Temporal acoustic engrams

Word/sound teaching now uses an ordered temporal engram collection. The user can teach isolated sounds, syllable-sized samples, or whole words by speaking each unit and entering its label. Each trace stores up to nine sparse frames, reinforcement count, strength and timestamp, and is linked to a neural engram assembly created or reinforced from the flattened cue. Similarity uses the same dynamic-time-warping frame matcher as spoken responses, so order is retained and moderate timing variation is tolerated. A corrected label reinforces and relabels a sufficiently similar trace. This is user-supervised pattern learning: the system does not yet discover phoneme boundaries automatically inside continuous speech, and it does not come with a phoneme inventory.


## Current persistence capacity boundary

The current native neural checkpoint writer/loader still limits one payload to 256 MiB and uses a whole-payload in-memory serializer. Android now archives both neural-graph checkpoint files and LearningCortex sidecars in a 90 GiB logical append-only store using 64 MiB verified chunks, versioned manifests and snapshot recovery. This provides additional historical checkpoint copies; it does not make the active neuron/synapse graph streamable or permit a single native checkpoint larger than 256 MiB. Android backup import remains bounded. Do not claim that 90 GiB of active neural graph can be loaded into RAM.


## Streaming sub-word boundary discovery

A bounded C++ segmenter receives one acoustic feature frame per 20 ms audio chunk while speech is active. It detects candidate change points from normalized 24-band spectral-shape distance, voiced-pitch movement and onset change. Completed segments are retained as feature-frame sequences (not PCM), can be labelled by the user, and are saved as temporal sound prototypes. DTW-like matching compares these sequences. The segmenter still has no phoneme labels, word inventory, language model or pretrained recognizer. Thresholds and minimum segment duration need target-device validation.


## User-taught learning cortex (source prototype)
- `LearningCortex` stores user-labelled acoustic prototypes, explicit sound-to-writing associations, ordered phrase traces, visual feature prototypes and a small adaptive voice profile.
- The system has no built-in alphabet, phoneme inventory, dictionary, grammar, object labels or pretrained speech model. A user must provide every label and correction.
- Acoustic recognition compares temporal sequences of 24-band spectral features, pitch confidence and onset with DTW-like alignment. Single-frame prototypes remain supported for legacy records. Ambiguous close matches are rejected. This is still not validated phoneme recognition from arbitrary speech.
- Phrase traces are ordered sequences of already learned sound IDs. This is phrase recall, not generative language understanding.
- Visual recognition compares supplied numeric descriptors only. The camera now supplies normalized whole-frame descriptors and heuristic region descriptors, with manual region-label teaching in the UI. No semantic object descriptor or category model is present.
- Voice adaptation learns bounded pitch/formant control statistics, and learned sound units can be approximated from stored spectral/pitch prototypes. This is not a voice clone or complete speech synthesizer.

## 90 GiB learning-data store
- The Android `LearningShardStore` keeps large learned-data records separately from the compact native checkpoint.
- Logical quota: 90 GiB, with 64 MiB immutable chunks, SHA-256 verification, fsynced temporary writes and an atomically replaced manifest.
- It checks free disk space before each chunk and never silently deletes old learning data.
- The current native checkpoint loader remains capped at 256 MiB. The shard store now archives both native neural checkpoint snapshots and LearningCortex snapshots, deduplicates each kind against its latest hash, verifies SHA-256, and can restore a verified neural or learning snapshot when local files fail. It still archives complete checkpoint files rather than serializing neuron/synapse pages incrementally. Active graph paging, compaction and controlled long-running storage tests remain outstanding.


## Dialogue context and segmented sound units
- Change-point segments are retained only as compact acoustic feature summaries (24 spectral bands, pitch estimate/confidence and onset); raw PCM is not stored.
- A user may label the latest segment as a sound/sub-word unit and separately enter the written letter/grapheme. The app can concatenate the graphemes from recognized units. The detected boundary is a signal-change candidate, not a guaranteed phoneme boundary.
- Dialogue turns form a directed chain: previous learned turn ID, current recognized sound ID, user-provided text and user-provided response. Retrieval is conditioned on the previous turn.
- The Android flow supports selecting a parent turn, creating branches, resetting to root, persisting the selected branch, and retrieving by recognized sound-unit sequence or exact user text. It still cannot perform free-form reasoning or generate a novel answer.
- LearningCortex sidecar format v4 stores dialogue turns, temporal acoustic unit sequences, temporal visual sequences and cross-modal audio/visual traces, and continues to load v1-v3 sidecars.
- Visual exemplars now use a 256-value descriptor: 8x8 average luminance, 8x8 horizontal-gradient magnitude, 8x8 vertical-gradient magnitude and a 64-bin intensity histogram. This is a simple appearance descriptor, not semantic object understanding.
- The procedural voice generator applies learned pitch/formant/breathiness controls and can synthesize approximate learned acoustic units from their spectral/pitch prototypes, then concatenate recent recognized units. It still cannot synthesize natural arbitrary words or coarticulated speech.
