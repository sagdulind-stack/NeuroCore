# NeuroCore: native spiking language generation

## Non-negotiable architecture

NeuroCore's conversational generator must be part of the existing native C++ `Brain`. It must not call Qwen, Llama, an RNN, a Transformer, a cloud LLM, a retrieval index, or a table of canned replies to generate chat text. The optional Qwen school tutor remains isolated from chat.

The existing `teachAssociation/ matchAssociation` pathway is a legacy demonstration of associative recall. It is not a language generator and must not be presented as free conversation.

## Required generative loop

1. **Input encoding:** convert incoming text (and later speech) into a temporal stream of sensory spike events. The encoder must preserve order and timing; do not hash an entire message into one unordered set of byte IDs.
2. **Recurrent processing:** run those events through the same recurrent spiking network. Context must persist across the current utterance and be reset/decayed by explicit conversation boundaries, not by looking up a stored answer.
3. **Trainable output population:** reserve a population of output neurons in the same Brain. Each output neuron represents a character or a character-level event. Output must be selected from neural activity (spike counts / membrane activity), not from a stored response string.
4. **Sequence learning:** train input-to-recurrent and recurrent-to-output synapses on next-character prediction with teacher forcing and a local learning rule (initially supervised error-modulated plasticity / eligibility traces). Training examples are sequences, not question-answer records.
5. **Autoregressive generation:** after the prompt, repeatedly run the same Brain for one output step, decode the winning output neuron, feed that generated character back through the input population, and continue until a learned stop condition or safe length limit.
6. **Learning from correction:** a correction supplies a target continuation and updates synaptic weights. It must not save the whole correction as a canned reply or create a prompt-to-answer lookup.
7. **Persistence:** serialize all trainable synaptic weights, plasticity traces, vocabulary/character map, and recurrent state in the Brain state format. Keep user data in app-private storage.
8. **Evaluation:** add native tests for loss reduction on tiny corpora, deterministic save/load, next-character accuracy, repetition rate, and held-out continuation. Do not claim general conversation until held-out tests show generalization.

## Bounded self-organization now present in the core\n\n- The C++ brain now performs activity-driven synaptogenesis: co-active neurons can form a new weak connection.\n- It also performs bounded neurogenesis: after 256 additional spikes, a new neuron is created and connected to the recent active assembly. New neurons are not assigned preloaded word meanings.\n- Structural growth is capped at 4,096 neurons and 65,536 synapses for the automatic growth path. Memory-assembly creation also respects those caps.\n- New neurons are included in the text impulse cue scan, so their activity can influence later input patterns.\n- Learned neurons and synapses are already included in the Brain state serialization because the serializer saves the full neuron and synapse arrays. The short recent-spike trace is transient and is rebuilt after loading.\n- This is bounded structural plasticity, not yet a complete text generator.\n\n## Important engineering constraints

- The current default network is only 512 neurons and the current text cue encoder maps UTF-8 bytes to a fixed set of 512 IDs. That is not sufficient evidence of language understanding or open-ended generation.
- A character output population and a learned readout are necessary, but a tiny readout alone will not create fluent language. The network needs adequate recurrent capacity, stable sequence learning, training data, and evaluation.
- Character-level generation is chosen initially because it requires no pretrained tokenizer or external language model. A learned subword/word representation may be researched later, but it must also be learned by NeuroCore itself.
- Android resource governance must pause training under configured RAM, thermal, battery, and storage limits. Training must be resumable and checkpointed.
- Never silently use an external model as a fallback for chat. If the spiking generator is not trained enough, report that honestly.

## Current implementation status (2026-12-15)

- The app currently sends text through a crude byte-to-spike cue and recalls a previously taught response using associative memory.
- It does **not** yet generate arbitrary new text from output-neuron activity. The new bounded structural plasticity increases the network's adaptive capacity, but a trainable output population and sequence-learning objective are still required.
- The current chat must therefore be considered a prototype, not a fully conversational neural network.
- The separate RNN language bridge was removed; Qwen remains a separate optional school-teaching helper only.
- No APK build or device test is implied by this document.

## Implementation order

1. Replace the unordered byte cue with a timed, ordered character-event encoder.
2. Extend `Brain` with output neurons and trainable output synapses; version the state serializer compatibly.
3. Implement teacher-forced sequence training and an explicit learning objective.
4. Implement autoregressive generation using only Brain spike activity.
5. Integrate the generator into `NeuroChatScreen`; remove the canned-association reply path from normal chat.
6. Add native unit tests and Android instrumentation/resource-governor checks.
7. Train on a clean, licensed Russian-language corpus and evaluate on held-out prompts before calling it free conversation.

A successful implementation is not defined by displaying text. It is defined by the same impulse-based Brain learning sequence structure and producing unseen continuations without response lookup.
