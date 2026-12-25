# NCIP-1 native integration

## Cloud teacher instructions

The learning workbench reads the installed NCUL `runtime/impulse_protocol.json` and passes its complete contents to a dedicated NCIP code-generation method. It is sent as a real system instruction to cloud providers (OpenAI-compatible `system` message or Gemini `systemInstruction`), not mixed into the ordinary tutor chat prompt. The local Qwen fallback receives the same instruction prepended to its generation request.

The code-generation role is separate from the conversational teacher role. It must return one NCIP-1 JSON document only, obey the installed package limits, keep the label as evaluator/association metadata, and never invent a phoneme-to-channel mapping. Text-only lessons use `teach_pattern`. `teach_sound` requires measured acoustic features and an approved acoustic-to-channel encoder; the current text-card path does not provide those inputs and therefore must not claim to train sound recognition.

## Validate before delivery

`NeuroCoreImpulseClient` performs a complete first pass over the JSON before making any JNI call:
- checks the protocol/task/label and rejects unknown fields;
- checks every frame, time value, channel, strength, interval and total limit from installed NCUL rules;
- prepares all channel/strength arrays and the association cue in memory.

Only after every frame passes does the second pass call `NeuroCoreBridge.injectImpulseFrame`. This prevents a malformed later frame from causing earlier frames in the same request to be delivered. JNI still validates each frame independently before it reaches the native `Brain`.

After execution the client returns a report containing acceptance, frame count, impulse count, unique channels, duration, native spike delta, neuron count, synapse count and association ID. That report is given to the teacher for its next decision. If the validator rejects generated JSON, the app sends the exact error and rejected JSON to the NCIP code-generation role for one correction attempt; the corrected document is fully validated again before delivery.

## Native execution and recall

JNI enqueues impulses on Brain input neurons 0–255 and advances the same persistent `Brain` instance. After teaching frames are replayed, the client forms a label association from the sensory input channel cue and persists the existing brain state through `BrainStateStore`.

The teacher then creates a `test_recall` request using the accepted teaching sequence as a reference. It preserves the same set of `channel` values because the current native association matcher compares channel sets with Jaccard similarity, while the Android client requires confidence of at least 0.85. The test request is not injected with its label; the native association matcher receives only its channel cue. Its predicted label and confidence are returned to the teacher even when the test fails.

A successful replay means only that a structurally valid stimulus was delivered and an association was recorded. It does not prove that the selected channels represent the intended sound, letter or concept. The current recall check verifies retrieval of the stored channel association, not independent temporal, acoustic or phoneme generalization: frame timing/order variations are discarded when the matcher receives the sorted channel set. Repeated successful reviews, delayed recall, and a validated acoustic-to-channel encoder remain necessary before claiming sound or phoneme mastery.

The interface does not alter the brain storage root, package update path, or application ID. It uses the existing brain instance and save mechanism.
