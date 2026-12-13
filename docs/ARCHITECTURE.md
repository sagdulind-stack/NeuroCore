# Architecture

Android UI and lifecycle live in Kotlin. The portable C++ core owns neural simulation, synaptic transmission and plasticity. JNI is a narrow boundary. Python is reserved for offline analysis and experiments, never one call per spike.

The initial neural model is a leaky-integrate-and-fire approximation with a simple pair-based STDP rule. The auditory front end produces sparse frequency-channel events from transient PCM frames. It has no pretrained ASR, vocabulary, Russian phonemes or scripted dialogue.

Speech learning will require a user-guided association layer: repeated acoustic patterns are linked to labels, letters and words only after teaching. The system must represent uncertainty and must not claim unsupported recognition.

The visual encoder is currently a low-level contrast and frame-change scaffold, not object recognition. Camera integration and visual learning are later milestones.

The C++ core must remain independent of Android APIs so it can later be reused by Windows, Linux and macOS front ends.


## Neural memory model (new prototype)

A memory is not represented as a single database row or assumed to require one brand-new neuron. NeuroCore now has an explicit neural-engram prototype:

1. An incoming cue is represented by a sparse set of sensory neuron IDs.
2. On first teaching, the core allocates a small assembly of four neurons.
3. Cue neurons connect to the assembly; assembly neurons receive recurrent links.
4. The human-provided label is metadata attached to the engram so the application can display what was taught. It is not a pretrained vocabulary.
5. Repeated sufficiently similar cues find the existing engram and strengthen its cue-to-assembly synapses and repetition strength instead of creating a duplicate assembly.
6. A sufficiently different cue can form a new assembly.
7. The engram, cue signature, neuron IDs, repetition count, strength and synapses are saved with the neural state.

The current matching method uses Jaccard overlap over cue-neuron sets. It is a first research baseline, not a biologically complete memory retrieval mechanism. The API is implemented in the C++ core; Android's teaching interface and live-audio-to-engram wiring are the next task. The current auditory encoder's 24 channel events are low-level frequency features, not phonemes or recognized words.
