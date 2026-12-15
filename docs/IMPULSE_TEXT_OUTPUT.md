# Impulse-driven text output

The chat path now has a first trainable character-sequence readout implemented in the native NeuroCore bridge. It does not call Qwen, Llama, llama.cpp, or a remote language model.

## Data path

1. The prompt's recent four Unicode code points are encoded by `textToImpulseCue` into input events.
2. The spiking Brain processes those events and produces a sorted activity cue.
3. The Brain's associative memory selects the learned next Unicode code point for that cue.
4. The UTF-8 output filter preserves complete code points while appending the next symbol to the rolling context.
5. The process repeats until no sufficiently strong association is found, a sentence-ending mark is produced, or the output limit is reached.

## Training

The chat's “Обучить мозг продолжению этой фразы” action teaches a sequence one Unicode code point at a time. Each step associates the last four code points of the prompt plus already-seen target text with the next code point. The full Brain state, including the learned associations, is saved to the local state file.

## Honest limitations

This is an initial character-level associative readout, not human cognition and not yet a robust open-domain language model. It can continue contexts it has encountered during training; unseen contexts may stop immediately. Repeated identical four-character contexts can compete for one association, and the current associative store may overwrite a previous next-symbol response. It has no grammar objective, semantic planning, or probability distribution over multiple candidate symbols yet. The UI therefore lets the user reinforce generated text as additional training data.

The UTF-8 filter is a representation/decoding safeguard; it does not itself create meaning. Output quality depends on examples taught to the impulse brain. No build or on-device verification is implied by these source changes.
