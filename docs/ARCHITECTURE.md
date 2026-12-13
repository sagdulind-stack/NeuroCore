# Architecture

Android UI and lifecycle live in Kotlin. The portable C++ core owns neural simulation, synaptic transmission and plasticity. JNI is a narrow boundary. Python is reserved for offline analysis and experiments, never one call per spike.

The initial neural model is a leaky-integrate-and-fire approximation with a simple pair-based STDP rule. The auditory front end produces sparse frequency-channel events from transient PCM frames. It has no pretrained ASR, vocabulary, Russian phonemes or scripted dialogue.

Speech learning will require a user-guided association layer: repeated acoustic patterns are linked to labels, letters and words only after teaching. The system must represent uncertainty and must not claim unsupported recognition.

The visual encoder is currently a low-level contrast and frame-change scaffold, not object recognition. Camera integration and visual learning are later milestones.

The C++ core must remain independent of Android APIs so it can later be reused by Windows, Linux and macOS front ends.
