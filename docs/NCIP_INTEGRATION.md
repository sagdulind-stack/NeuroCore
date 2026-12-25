# NCIP-1 native integration

The learning workbench asks Qwen to produce an NCIP-1 JSON sequence using rules loaded from the installed NCUL package. It does not send lesson text to TTS.

`NeuroCoreImpulseClient` validates the request bounds and sends each temporal frame to `NeuroCoreBridge.injectImpulseFrame`. JNI validates the input again, enqueues the impulses on Brain input neurons 0–255, and advances the same persistent `Brain` instance. It reports native spike delta, neuron count and synapse count.

After the frames are replayed, the client forms a label association from the sensory input channel cue and persists the existing brain state through `BrainStateStore`. The report is sent back to Qwen to select a next action.

NCIP replay is not a sound-wave simulator and arbitrary Qwen-authored channel sequences are not scientifically grounded phoneme encodings. The protocol is a controlled neural-input interface. A real sound/phoneme mapping must later be established from measured acoustic examples and independently validated.

A successful replay or association is not mastery. The learning policy must require blind recall from a new sequence, repeated successful reviews and delayed recall. The current native API exposes impulse replay and cue association; full independent blind-sequence evaluation remains a follow-up integration task and must not be inferred from this replay report.

The interface does not alter the brain storage root, package update path, or application ID. It uses the existing brain instance and save mechanism.
