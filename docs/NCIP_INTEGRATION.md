# NCIP-1 native integration

The learning workbench asks Qwen to produce an NCIP-1 JSON sequence using rules loaded from the installed NCUL package. It does not send lesson text to TTS.

`NeuroCoreImpulseClient` validates the request bounds and sends each temporal frame to `NeuroCoreBridge.injectImpulseFrame`. JNI validates the input again, enqueues the impulses on Brain input neurons 0–255, and advances the same persistent `Brain` instance. It reports native spike delta, neuron count and synapse count.

After the teaching frames are replayed, the client forms a label association from the sensory input channel cue and persists the existing brain state through `BrainStateStore`. The teacher then creates a `test_recall` request using the accepted teaching sequence as a reference. It must preserve the same set of `channel` values because the native association matcher compares channel sets with Jaccard similarity, while the Android client requires confidence of at least 0.85. The test request is not injected with its label; the native association matcher receives only its channel cue. Its predicted label and confidence are returned to the teacher even when the test fails. A rejected teaching JSON is also sent through one actual correction-and-replay attempt; merely generating a correction is not counted as success.

NCIP replay is not a sound-wave simulator and arbitrary Qwen-authored channel sequences are not scientifically grounded phoneme encodings. The protocol is a controlled neural-input interface. A real sound/phoneme mapping must later be established from measured acoustic examples and independently validated.

A successful replay or association is not mastery. The current workbench requires a new `test_recall` sequence and a matching native association with confidence at least 0.85 before the teaching step passes. The target label is visible to the teacher as evaluator metadata but is never passed into the brain during recall. Because `NeuroCoreImpulseClient` reduces all frames to a sorted set of channels before recall, changes to frame timing or order are not evaluated by the current matcher. This verifies retrieval of the stored channel association, not independent temporal, acoustic, or phoneme generalization. Repeated successful reviews, delayed recall, and a validated acoustic-to-channel encoder remain necessary.

The interface does not alter the brain storage root, package update path, or application ID. It uses the existing brain instance and save mechanism.
