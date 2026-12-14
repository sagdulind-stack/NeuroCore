# NeuroCore

**Experimental bio-inspired artificial brain for Android, Windows, Linux and macOS.**

NeuroCore is a research project exploring an event-driven, spiking-neural architecture with locally stored learning and sensory pathways. It is not a biological brain and does not claim human-level understanding or consciousness.

## Current development target

The first implementation target is Android. The repository is organized so the portable C++ brain core can later be reused by desktop front ends for Windows, Linux and macOS.

## Project principles

- No pretrained language model, speech recognizer, vocabulary or scripted dialogue.
- Sensory input is converted into sparse events; the brain core processes events rather than text tokens.
- Language associations are learned from examples and corrections supplied by the user.
- Raw microphone frames are transient and are not written to storage by default.
- Learned parameters and explicit memory are stored locally.
- Microphone and camera access require explicit user permission and visible controls.
- Stopping the brain saves state; it does not erase learned data.
- Energy use, latency, memory use and learning quality must be measured rather than assumed.

## Repository layout

- `android/` — Android application, UI, lifecycle and sensor integration.
- `core/` — portable C++ spiking-neural simulation.
- `perception/` — auditory and visual feature-to-event encoders.
- `learning/` — plasticity and supervised association mechanisms.
- `desktop/` — future Windows, Linux and macOS front ends.
- `python/` — offline experiment and analysis tools; not in the real-time spike loop.
- `docs/` — architecture, privacy and research notes.
- `tests/` — source-level and algorithm tests.

## Current source capabilities

The Android source now includes:
- a 512-neuron spiking starter network with synapses and STDP;
- short-lived microphone processing, coarse temporal acoustic features and candidate acoustic change-point segments;
- user-taught temporal sound/word engrams, plus a LearningCortex acoustic sequence prototype;
- user-entered written-form mapping attached to a learned acoustic sequence when a segment is available;
- exact user-taught dialogue retrieval and phrase associations;
- low-level visual frame features, 27-value region descriptors and user-labelled region matching;
- local neural and LearningCortex checkpoints, rotating backups, integrity metadata, snapshot archives and manual export/import;
- a searchable, paginated memory summary that includes neural and LearningCortex records;
- a procedural voice prototype and approximate replay of learned acoustic units.

These are source-level capabilities, not proof of recognition quality or runtime stability. There is no pretrained ASR, vocabulary, TTS or language model. Acoustic segments are not guaranteed phonemes, written forms are supervised by the user, dialogue is retrieval rather than free-form reasoning, and visual labels are learned from low-level examples rather than semantic object detection.

## Start the first learning session

1. Open NeuroCore and choose **Запустить мозг** or enable the microphone switch. Grant microphone permission when Android asks.
2. Wait until the microphone indicator says the stream is active. Speak one isolated sound, syllable or short word; then pause for at least half a second so the current sample is finalized.
3. Press **Обновить слуховой образ**. Check that the feature count is non-zero.
4. Enter a label in the sound/word field. If you want to teach its written form, enter the matching letter or spelling in the written-form field.
5. Press **Обучить нейронную память**. When the acoustic segmenter has a candidate segment, this stores both the neural temporal engram and the acoustic sequence/grapheme prototype. If no segment was detected, the neural engram may still be stored; the UI will say that the separate sound-unit mapping needs another sample.
6. Repeat the same sound several times to reinforce the prototype. Then use **Проверить знакомую память** and speak it again to see whether it is recalled.
7. For visual learning, enable the camera while the app is open, wait for a region track to appear, enter its track ID and a label, and teach that region. Camera frames are processed in memory and are not saved as photos.
8. Export a backup regularly before reinstalling, changing devices or experimenting with updates. Never uninstall or clear app data as an update workaround.

The initial learning phase can begin with small local checkpoints. The 90 GiB setting is an archive quota, not a guarantee that a 90 GiB active neural graph can be loaded into RAM. The current native checkpoint remains bounded and monolithic.

## Build policy

Do not run Gradle, CMake, NDK, APK, AAB, desktop or other compilation/build commands until the project owner explicitly authorizes a build.

## Important scientific limitation

A phone microphone provides sampled digital audio. NeuroCore therefore cannot avoid numerical samples at the hardware boundary. The experiment is to transform short-lived samples into sparse auditory events and use event-driven neural dynamics thereafter. This is a bio-inspired software model, not a literal simulation of every biological process.


## Procedural voice prototype

The C++ core now contains a first source-filter voice generator that can synthesize a short open-vowel-like sound without a pretrained TTS model or stored speech recording. Android has a control to play this first generated sound after the native library is built. This is not yet a learned word-speaking system: user-taught sounds still need to be mapped to vocal parameters and sequenced into syllables.
