# NCIP-1 native integration

The learning workbench asks Qwen to produce an NCIP-1 JSON sequence using rules loaded from the installed NCUL package. It does not send lesson text to TTS.

`NeuroCoreImpulseClient` validates the request bounds and sends each temporal frame to `NeuroCoreBridge.injectImpulseFrame`. JNI validates the input again, enqueues the impulses on Brain input neurons 0–255, and advances the same persistent `Brain` instance. It reports native spike delta, neuron count and synapse count.

After the teaching frames are replayed, the client forms a label association from the sensory input channel cue and persists the existing brain state through `BrainStateStore`. Qwen then creates a second, different `test_recall` sequence. That test sequence is not injected with its label; the native association matcher receives only its channel cue. Its predicted label and confidence are returned to Qwen even when the test fails, so Qwen can revise the next attempt.

NCIP replay is not a sound-wave simulator and arbitrary Qwen-authored channel sequences are not scientifically grounded phoneme encodings. The protocol is a controlled neural-input interface. A real sound/phoneme mapping must later be established from measured acoustic examples and independently validated.

A successful replay or association is not mastery. The current workbench requires a new `test_recall` sequence and a matching native association with confidence at least 0.85 before the teaching step passes. The target label is visible to Qwen as evaluator metadata but is never passed into the brain during recall. This is a first blind-to-the-brain cue test, not yet proof of acoustic or phoneme generalization; repeated successful reviews, delayed recall, and a validated acoustic-to-channel encoder remain necessary.

The interface does not alter the brain storage root, package update path, or application ID. It uses the existing brain instance and save mechanism.
