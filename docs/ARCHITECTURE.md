# Architecture

Android UI and lifecycle live in Kotlin. The portable C++ core owns neural simulation, synaptic transmission and plasticity. JNI is a narrow boundary. Python is reserved for offline analysis and experiments, never one call per spike.

The initial neural model is a leaky-integrate-and-fire approximation with a simple pair-based STDP rule. The auditory front end produces sparse frequency-channel events from transient PCM frames. It has no pretrained ASR, vocabulary, Russian phonemes or scripted dialogue.

Speech learning will require a user-guided association layer: repeated acoustic patterns are linked to labels, letters and words only after teaching. The system must represent uncertainty and must not claim unsupported recognition.

The visual encoder is currently a low-level contrast and frame-change scaffold, not object recognition. Camera integration and visual learning are later milestones.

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

The current matching method uses Jaccard overlap over cue-neuron sets. It is a research baseline, not a biologically complete memory retrieval mechanism.

## Auditory perception pipeline

The JNI boundary segments incoming microphone frames into utterances using a normalized-RMS speech gate (0.006) and a 450 ms silence finalization window. Each utterance is encoded relative to its own start across eight 320 ms temporal bins; utterances longer than 2.56 seconds saturate into the final bin. Each of the 24 auditory channels maps to a distinct feature-neuron ID per bin, yielding up to 192 temporal feature inputs. Segmentation is based on PCM sample counts, not AudioRecord read-call count. The current utterance cue is visible while speaking; after silence, the last finalized utterance remains available for teaching. Up to eight finalized utterance cues are also kept transiently in a short queue. NeuroChat looks up each cue against user-taught engrams and displays the resulting sequence of known labels; unknown segments are shown as an ellipsis. This is a sequence of independently recognized taught units, not free-form language understanding or response generation.

The 24-channel encoder currently calculates:
- per-frame RMS level for signal normalization;
- Goertzel-style energy estimates across 24 frequency channels;
- per-channel energy history and positive spectral-flux/onset strength;
- a coarse autocorrelation pitch estimate and its confidence for voiced frames.

Pitch confidence and onset strength modulate the amplitude of input spikes. The persistent cue now combines the legacy 192 spectral/time IDs with 32 coarse pitch-contour IDs (192..223) and 32 onset-class IDs (224..255). Pitch is smoothed across consecutive frames before quantization. Existing learned cues retain their original IDs and remain readable; new teaching examples can include all 256 sensory feature IDs. The added pitch/onset dimensions are deliberately coarse and are not phoneme or syllable labels.

This is low-level acoustic feature extraction, not phoneme detection, word recognition, or calibrated speech understanding. A 20 ms frame also limits pitch-estimation precision; the estimate is coarse and needs empirical validation with real voices and noise.

PCM samples are copied only into transient processing buffers and are not written to audio files by this pipeline. Utterance segmentation is a simple amplitude gate, not a robust voice activity detector: quiet speech, background noise and long pauses can cause missed or split utterances. The 450 ms silence threshold and RMS gate require device testing and may need calibration.

## Confidence-aware recall

The core returns a candidate engram ID, label and Jaccard similarity score. Similarity below 0.65 is treated as unknown rather than a recognized word. This score measures overlap of active temporal channel/bin features only; it is not a calibrated probability and must not be presented as one.

## Procedural voice prototype

The first voice milestone adds a native C++ source-filter synthesizer. It generates an open-vowel-like sound from a periodic excitation and three broad formant bands, then returns temporary PCM samples to Android AudioTrack for playback. No pretrained TTS model, recorded voice, cloud service or stored raw speech is used.

This is only the first sound generator, not yet a learned speaking voice. The next learning stage must associate user-taught acoustic patterns with controllable vocal parameters and sequence those units into syllables and words. The generated vowel is a procedural demonstration, not a word NeuroCore has learned.


## User-taught phrase-to-response association (first implementation)

The Android learning panel now has two explicit teaching modes. Word mode stores a user-supplied label for an acoustic cue. Response mode stores a user-written answer as the label attached to the spoken cue's engram. Because the response is stored in the existing version-3 engram record, it survives the existing checkpoint/export/restore path without changing the binary state schema.

This is an initial supervised cue-to-text association, not yet a full dialogue system. It can retrieve the taught response when a sufficiently similar acoustic cue is presented. It does not yet compose new sentences, understand grammar, generalize question meaning, distinguish dialogue context, or synthesize the stored response as speech. The current cue is still a coarse 192-feature signature and may collide for acoustically similar utterances. The UI must describe the output as a retrieved user-taught response, never as independent reasoning.

The association is intentionally stored in the existing memory label field for compatibility. A future dedicated association record must use a versioned migration that reads version-1/2/3 states and preserves every existing engram before writing the new format. Do not silently reinterpret or discard existing labels.


## Dedicated association memory and state format v4

Spoken-cue → response learning now has a separate `AssociationTrace` collection rather than reusing a word engram's label. Each record stores an independent cue signature, response text, repetition count and reinforcement time. Matching uses the same experimental Jaccard baseline and 0.65 cutoff as the early engram matcher. This is still direct cue retrieval, not context-aware dialogue.

State format version 4 appends the association collection after the existing version-3 payload. The loader continues to accept versions 1, 2 and 3; those legacy states load with an empty association collection. On the next successful save they are written in version 4. Existing neuron, synapse and engram records retain their prior field order. Android metadata now reports schema 4. The migration path is implemented in source but still requires automated round-trip and legacy-fixture tests before it can be called verified.


## Multi-dimensional auditory signatures

Newly taught auditory patterns may contain up to 256 sensory IDs: the original 24-channel × 8-bin spectral/time map, a four-part utterance-relative smoothed pitch contour with eight pitch bands per part, and four onset-strength classes per original temporal bin. These extra dimensions are stored in the existing cue-ID arrays, so the version-4 binary layout does not change and legacy memories are not rewritten. Pitch tracking is a smoothed coarse autocorrelation estimate; it is not a robust fundamental-frequency tracker. Similarity remains Jaccard overlap and can still confuse different sounds. No phoneme or syllable segmentation is claimed.
