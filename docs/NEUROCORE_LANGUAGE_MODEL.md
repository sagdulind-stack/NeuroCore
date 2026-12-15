# NeuroCore native language model

## Current implementation

The chat now calls NeuroCore's own native autoregressive neural network. It does not call Qwen or Llama to compose chat replies.

The first on-device language model is a compact byte-level Elman RNN:
- 256 byte tokens (UTF-8 byte stream);
- 24-dimensional learned token embeddings;
- 64 recurrent hidden units;
- 256-way next-byte softmax;
- back-propagation through time with clipped gradients;
- locally initialized weights, persisted to `filesDir/neurocore_language/neurocore_rnn.bin`;
- incremental training from the user's saved question/answer examples.

The JNI implementation is `core/src/neuro_language_model_jni.cpp`; Kotlin integration is `NeuroLanguageModelBridge.kt`. Chat generation uses this model after checking exact learned answers. No downloaded pretrained language weights are required.

## Important limitations

This is a genuine trainable neural language model, but it is **not yet a full Transformer LLM**. It is intentionally a small first generation that can be trained on-device with bounded batches. With a small training corpus it may produce repetitive, incoherent, or incomplete text. It does not gain general world knowledge automatically and must not be presented as a human-level assistant.

The current training UI advances at most 32 saved examples per training pass (8 examples per native batch) to limit CPU heat and battery load. Open the chat again after adding more examples to continue incremental training. The model stores weights locally; it does not upload learned text.

## Next engineering milestones

1. Add native unit tests for forward pass, loss reduction, checkpoint round-trip, and deterministic generation.
2. Add a real subword tokenizer (BPE or unigram) and explicit BOS/EOS/PAD tokens.
3. Replace the Elman RNN with a small decoder-only Transformer with causal self-attention, layer normalization, residual connections, and AdamW.
4. Add a training-data manager with user-approved local text import, deduplication, privacy controls, and resumable training.
5. Add validation loss, token/s, RAM, thermal and battery telemetry to the Learning screen.
6. Only after correctness and device profiling, tune model dimensions for the HONOR ELI-NX9.

Do not enable Qwen/Llama as the chat response backend again unless the user explicitly asks for an external teacher.
