# Russian speech preview for auditory training

NeuroCore uses the GigaAM-v3 Russian ASR export through sherpa-onnx only in the **Auditory Learning** screen.

## Data flow

1. The existing brain service records the short PCM utterance and feeds its own auditory/impulse pipeline as before.
2. The copied training clip is separately transcribed on-device by GigaAM-v3.
3. The read-only field displays the ASR hypothesis. The user can listen to the clip.
4. The user types the intended written form in the editable field.
5. Only after pressing **Train** does the app associate the original acoustic segment with the user's written form in NeuroCore's impulse memory.

The ASR hypothesis is a helper, not ground truth. If it is wrong or empty, the user-entered written form remains authoritative.

## Conversation isolation

The GigaAM model is not called by the normal NeuroCore chat or its voice conversation controller. During ordinary conversation, audio continues through NeuroCore's own raw-audio/impulse path. The external ASR text is not forwarded to chat.

## Model and runtime

- Model: GigaAM-v3 Russian punctuated RNN-T export.
- Runtime: sherpa-onnx Android library.
- Runtime dependency: `com.github.k2-fsa.sherpa-onnx:sherpa-onnx:v1.13.5`.
- Model files are downloaded on first use to app-private storage (approximately 232 MB total); later transcriptions run locally without a network request.
- The recognizer is released after each transcription to return native memory to the app, which matters when the separate Qwen teaching model is used.
- Model source revision is pinned in `RussianSpeechRecognition.kt`.

The model is Russian-focused. Recognition quality can vary with microphone quality, pronunciation, noise, and very short isolated phonemes. A single letter may be harder to recognize than a complete word; the user must always check the result.
