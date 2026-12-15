# Real-time raw-audio conversation

## Runtime path

1. The user explicitly starts voice conversation and grants microphone permission.
2. `BrainService` captures mono 16 kHz PCM in short transient buffers. It does not call Android SpeechRecognizer, Vosk, Whisper, or a cloud transcription API.
3. `AuditoryEncoder` extracts a small cochlea-inspired set of spectral-band, pitch, and onset events from each transient frame. The JNI audio path immediately enqueues those events as spikes into the same native `Brain` used by text generation. PCM is not written to persistent storage.
4. The native segmenter detects an utterance boundary after approximately 450 ms of silence, or after the eight-second safety limit. The current feature representation has eight temporal bins; later bins become coarser rather than allocating neuron IDs outside the reserved auditory input range.
5. When the user teaches a recent spoken sample in **Обучение слуху**, `nativeTeachRecentSegment` stores its acoustic prototype and also teaches the whole-utterance auditory impulse cue → written label association in the same spiking `Brain`.
6. The chat polls the utterance revision and asks the spiking Brain to recall a written label from the just-observed auditory cue. If no sufficiently strong learned association exists, it does not invent a transcript; it reports that the sound is unknown.
7. The recognized text is sent into the same impulse-driven text generator used by typed chat.
8. For speech output, the generated text is mapped to user-taught acoustic units and synthesized by NeuroCore's small procedural `VoiceSynth`. Android `AudioTrack` only plays the resulting PCM. No system TTS or separate speech model is called.

## Teaching requirements and current limits

- This is learned acoustic association, not general-purpose automatic speech recognition. It begins without a Russian phoneme inventory or vocabulary.
- Teach spoken words or short phrases in the hearing-learning screen and provide their written forms. The Brain binds the entire pause-delimited utterance cue to that text label. Similar utterances can compete; repeat samples to strengthen the desired association.
- Voice output requires every requested written unit to have a taught acoustic sample. If a character or unit is unknown, the native voice renderer returns no complete sample rather than substituting a TTS model.
- The current chat voice renderer speaks at most 60 UTF-16 code units per response and may refuse the whole chunk if any written unit is missing.
- The eight-second audio capture bound and 450 ms end-of-utterance pause are engineering limits, not evidence of human-like real-time cognition.
- The auditory encoder is a handcrafted signal front end. The brain receives the resulting spikes and learns the cue→label association; it does not yet learn a fully general acoustic-to-language representation from raw waveform end to end.
- This source change has not been compiled or tested on the HONOR device. No APK build was started.
