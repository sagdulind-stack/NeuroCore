# Impulse-driven text output

The chat path uses the same native spiking Brain for input processing, learned output-neuron activity, and local persistence. Chat does not call Qwen, Llama, llama.cpp, or a remote language model to generate answers.

## Data path

1. The prompt's recent 192 Unicode code points are encoded by `textToImpulseCue` into input events.
2. The spiking Brain processes those events and produces a population activity cue.
3. During training, the Brain creates a dedicated output neuron for each learned next-code-point association. Cue neurons are connected to that output neuron with excitatory synapses.
4. During generation, the prompt is stimulated again. The decoder measures which trained output neurons actually fired and selects the corresponding learned Unicode code point.
5. The UTF-8 output filter preserves complete code points while appending the selected symbol to the rolling context. The process repeats until no sufficiently matching output neuron fires or a hard output limit is reached.

## Training and school integration

- Chat feedback teaches a sequence one Unicode code point at a time.
- The school workbench now sends teacher-generated lessons, manually added question/answer material, examples, and body/world skills through the same `NeuroCoreBridge.teachTextSequence` path.
- The body/world agent requests its learned action sequence from `NeuroCoreBridge.generateText`, rather than the retired standalone character-model provider.
- The chat uses the canonical `BrainStateStore` pair (`neurocore-state.bin` and `learning-cortex.bin`); the school and body/world screens use the same in-process native Brain and the app's managed persistence workflow.
- Each association stores its output-neuron ID. Brain state format version 7 persists this mapping and the corresponding neurons/synapses. Versions 1–6 remain readable; old associations are upgraded with an output neuron when reinforced through training.

The offline Qwen school helper, if installed, only prepares lesson questions and answers. It does not answer chat messages or replace the impulse brain; the school passes its lesson material into NeuroCore for learning.

## Honest limitations

This is a first spiking character readout, not human cognition or a robust open-domain language model. It learns one next code point from a rolling context of up to 192 Unicode code points. Similar contexts can activate competing output neurons; semantic grounding, grammar-independent sequence objectives, robust turn-level dialogue state, and systematic evaluation remain future work. Unseen contexts may produce no output. The UTF-8 filter is a representation safeguard; it does not create meaning. Output quality depends on the examples taught to the impulse brain.

The structural-plasticity tick processes only neurons present at the start of each simulation tick, so newly created neurons join the next tick without invalidating the active iteration. These source changes have not been compiled or verified on a device.


## Conversation context and competing symbol candidates

- The rolling text context keeps up to 192 Unicode code points, so both teaching and generation can condition the next symbol on a longer recent dialogue sequence.
- The chat passes up to the eight most recent user/assistant messages into the impulse encoder. The actual neural context remains bounded by the native tail window.
- When the same context is taught with a different next symbol, the brain now retains a separate output-neuron candidate instead of overwriting the earlier symbol. Repeated examples reinforce their matching candidate; generation compares output-neuron spike activity and uses repetition count to break ties.
- This is a bounded character-level predictive mechanism, not semantic understanding. It can still produce weak or repetitive text when training coverage is sparse, and it must be compiled and tested on-device before being called operational.


The decoder also filters competing candidates by Jaccard similarity between the current impulse cue and each candidate's learned cue (minimum 0.50), and only accepts candidates whose output neuron actually spiked during the current generation step.


## Long-form generation limits

- Native generation accepts a maximum of 2,000 Unicode code points (not UTF-8 bytes) and independently stops at 2,000 whitespace-delimited words.
- The chat requests the full 2,000-character allowance. The generator no longer stops just because it emitted a period, question mark, exclamation mark, or newline; it continues while the spiking decoder finds valid next-symbol candidates, until a limit or a missing candidate is reached.
- These are hard upper limits, not a promise that every response will reach 2,000 characters or words. It can stop earlier when the trained brain has no sufficiently matching next-symbol association.


## Raw-audio conversation integration

The chat voice mode no longer uses Android SpeechRecognizer or Android TextToSpeech. The foreground BrainService captures transient 16 kHz PCM and sends it through the native cochlea-inspired auditory encoder; its feature events are injected as spikes into the same Brain. When the user labels a recent spoken sample in the hearing-learning screen, the complete utterance impulse cue is also associated with that written label in the Brain. Chat decodes a completed utterance through that Brain association, then passes the recognized text to the same impulse text generator. Generated text is rendered only from acoustic units the user has taught; AudioTrack is a PCM playback sink, not a speech model.

This creates a model-free, turn-based voice loop, not unrestricted speech understanding. It requires the user to teach spoken word/phrase samples and output sound units. Unknown audio is reported as unknown rather than transcribed by a hidden recognizer. See [REALTIME_AUDIO_CONVERSATION.md](REALTIME_AUDIO_CONVERSATION.md) for the full data path and current limits.
