# NeuroCore neural memory model

## Concept

A learned memory is a distributed neural assembly plus the synaptic pathways that activate it. A label is stored only as teaching metadata; the system does not begin with a vocabulary.

```text
NEW SENSORY EXPERIENCE
        |
        v
Sparse cue pattern (active sensory neuron IDs)
        |
        +---- similar to an existing cue? ---- yes ----+
        |                                               |
        no                                              v
        |                                     Reactivate existing
        v                                     memory assembly
Create a small assembly                           |
of new neurons                                    v
        |                                  Strengthen synapses,
        v                                  update repetition trace
Connect cue neurons to assembly                     |
        |                                            |
        +---------------------+----------------------+
                              |
                              v
                 Distributed neural memory
                 (neurons + synapses + trace)
                              |
                              v
                    Save local brain state
```

## Current implementation

- Four neurons are allocated for a newly taught cue.
- Each cue neuron connects to each assembly neuron.
- The assembly has recurrent ring connections.
- Repeated cues are matched using Jaccard overlap over sorted cue-neuron sets.
- A match reinforces existing cue-to-assembly synapses and increments repetition/strength metadata.
- A dissimilar cue creates another assembly.
- Memory metadata and graph structure are serialized in state format version 2; version 1 state files remain supported.

## Important limits

This is a deliberately small experimental engram abstraction. It does not yet model hippocampal indexing, cortical consolidation, sleep replay, forgetting, inhibitory circuits or context-dependent recall. The auditory channel pattern is not a validated phoneme representation. The Android app collects transient feature frames, lets the user teach a sound label and separate written grapheme, performs temporal sequence matching, and can display a concatenated grapheme sequence. These are supervised feature associations, not autonomous alphabet discovery.

## Current additional layers

- `LearningCortex` retains up to 64 per-frame acoustic feature vectors for a user-labelled segment and aligns them with a DTW-like matcher.
- A user supplies both the sound label and the written letter/grapheme. Recognized graphemes can be concatenated in segment order; boundaries are candidate signal changes, not guaranteed phonemes.
- The visual encoder emits low-level region descriptors and short-lived track IDs. The user can label a selected region; this is not semantic object recognition.
- Dialogue turns are linked to parent turns, can branch, and support sound-sequence or exact-text retrieval. They do not perform free-form reasoning.
- Learned acoustic prototypes can be rendered as approximate spectral/pitch sounds and concatenated, but this is not natural TTS.

## Remaining core work

A true streaming serializer for neuron/synapse graph pages is still needed. The 90 GiB store currently archives verified whole-checkpoint snapshots; the native checkpoint remains limited to 256 MiB. Semantic vision, validated phoneme alignment, natural word synthesis, controlled benchmarks and target-device tests are also outstanding.
