# NeuroCore text conversation through the spiking brain

## One brain, multiple ways to communicate

NeuroCore does not use a separate RNN, Transformer, tokenizer-based language model, or cloud model to produce chat replies. The chat is connected to the same native C++ spiking brain used by the rest of the app.

## Text input path

1. The UTF-8 bytes of the user's message are encoded as timed input events. This is a low-level signal representation, not a learned vocabulary or token sequence.
2. Each input event injects current/spikes into sensory neurons in the existing 512-neuron network.
3. The network is stepped at millisecond-scale intervals. Spikes propagate through recurrent synapses and affect membrane potentials.
4. Active sensory and recurrent neurons are collected as a sequence of temporal activity frames.
5. The same Brain temporal associative memory recalls a response previously taught for a sufficiently similar activity pattern.
6. The recalled text is displayed and may be spoken by Android's speech service.

## Teaching a reply

When the user supplies a correct reply and taps **Teach the spiking brain this answer**, the input message is passed through the same impulse encoder. The response is stored as a temporal association inside Brain, not in a separate language model. The complete brain state is saved in the app-private file filesDir/neurocore_brain/brain_state.bin and reloaded when the chat opens.

## Personality

The chat presents NeuroCore as friendly, curious, calm, and honest about gaps in what it has learned. These are initial interaction preferences, not claims that the network has human emotions.

## Current limitations

This is not yet open-ended generative language like ChatGPT. At present, the spiking brain can retrieve and express taught responses through its own temporal associations. It does not yet compose arbitrary new sentences from neuron activity. Unknown questions receive an explicit request for teaching instead of fabricated answers.

The next genuine neural-language milestone is a trainable spiking readout: output neurons should learn sequences of character/speech activations from examples, and text should be decoded from those output spikes. That must be implemented inside the same Brain dynamics and saved with the same brain state—not as a second language model.

No APK build was started for these changes. The native and Android changes still require compilation and device testing after the user authorizes a build.

## Future API connections and local-first privacy

API connections are a later feature and are not implemented by this change. The intended design is to keep provider URLs, keys, connection settings, chat history, and learned brain state on the phone. Secrets should be encrypted with Android Keystore-backed storage, never committed to GitHub, and only sent to a provider when the user explicitly invokes that connection. A remote API must remain an optional tool, not a replacement chat brain.
