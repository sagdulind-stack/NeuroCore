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

This is a deliberately small experimental engram abstraction. It does not yet model hippocampal indexing, cortical consolidation, sleep replay, forgetting, inhibitory circuits or context-dependent recall. The auditory channel pattern is not a phoneme representation. The Android app still needs to collect a temporally meaningful cue, let the user teach a label, call the C++ memory API, and show recall confidence.

## Next coding task

Implement a short rolling auditory cue window, then add a teaching screen:
1. User starts the brain and enables microphone.
2. App collects only recent auditory event IDs in RAM.
3. User types the label for the sound/word and presses Teach.
4. JNI passes the cue IDs and label to `Brain::teachMemory`.
5. Repeated examples reinforce an existing assembly.
6. Later examples are compared with stored cue signatures; uncertain matches must be shown as uncertain, not guessed.
