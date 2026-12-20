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
- low-level visual frame features, 27-value region descriptors, tracked regions and eight-frame temporal visual prototypes;
- automatic cross-modal associations between the current visual prototype and sound units observed at the same time;
- temporal acoustic-unit synthesis with overlap smoothing, multi-unit utterance composition, and optional written-form composition using only user-taught grapheme-to-sound mappings;
- local neural and LearningCortex checkpoints, rotating backups, integrity metadata, snapshot archives and manual export/import;
- a searchable, paginated memory summary that includes neural and LearningCortex records;
- a procedural voice prototype and approximate replay of learned acoustic units.

These are source-level capabilities, not proof of recognition quality or runtime stability. There is no pretrained ASR, vocabulary, TTS or language model. Acoustic segments are not guaranteed phonemes; written-form speech uses a longest-match composition of units explicitly taught by the user. The temporal video memory learns changes in low-level frame/region descriptors, not semantic object identities or scene meaning. Cross-modal links associate coincident learned visual and acoustic patterns; they do not prove causal understanding. Dialogue remains retrieval rather than free-form reasoning.

## Start the first learning session

1. Open NeuroCore and enable the microphone. Grant permission when Android asks. The foreground service can continue listening with its persistent notification, subject to Android and device-vendor policies.
2. NeuroCore automatically groups each completed utterance into compact acoustic feature sequences. You do not need to type a word, letter or label; similar examples reinforce an anonymous sound prototype.
3. If you want to teach a written form later, open the learning section, refresh the current cue, enter an optional sound label and/or optional written form, then press **Обучить нейронную память**. A written form is an extra supervised association, not a prerequisite for perception.
4. After teaching written forms for the sound units, you can optionally enter a word in the voice section and ask NeuroCore to pronounce it. It composes only from the sound units you taught; if any part is unknown, it refuses rather than guessing.
5. Enable **Самостоятельное произнесение** separately if you want NeuroCore to attempt playback. After acoustic units have each been observed at least three times, the service may attempt to pronounce the latest utterance by synthesizing their stored time-varying acoustic prototypes. This is still approximate speech, not natural TTS. The microphone pauses during playback to avoid echo feedback.
6. The camera has its own independent switch. It processes reduced grayscale frames and tracked regions while the app is visible in the foreground, forms eight-frame temporal patterns, and links concurrent audio/visual examples when both sensors are enabled. Android background-camera restrictions mean it stops when the Activity leaves the foreground. Camera frames are not saved as photos or videos.
7. Turning off the microphone, camera or self-speech control does not delete learned knowledge. Export a backup regularly before reinstalling, changing devices or experimenting with updates. Never uninstall or clear app data as an update workaround.

The initial learning phase uses compact local checkpoints. The 90 GiB setting is an archive quota, not a guarantee that a 90 GiB active neural graph can be loaded into RAM. The current native checkpoint remains bounded and monolithic.

## Build policy

Do not run Gradle, CMake, NDK, APK, AAB, desktop or other compilation/build commands until the project owner explicitly authorizes a build.

## Important scientific limitation

A phone microphone provides sampled digital audio. NeuroCore therefore cannot avoid numerical samples at the hardware boundary. The experiment is to transform short-lived samples into sparse auditory events and use event-driven neural dynamics thereafter. This is a bio-inspired software model, not a literal simulation of every biological process.


## Procedural voice prototype

The C++ core now contains a first source-filter voice generator that can synthesize a short open-vowel-like sound without a pretrained TTS model or stored speech recording. Android has a control to play this first generated sound after the native library is built. This is not yet a learned word-speaking system: user-taught sounds still need to be mapped to vocal parameters and sequenced into syllables.


## Android APK build

A GitHub Actions workflow builds the Android debug APK on pushes to `main` and on manual workflow dispatch. The generated APK and the matching debug signing key are uploaded together as the `neurocore-debug-apk` artifact. Keep that signing key private and backed up; future update APKs must use the same signing identity to install over an existing app without uninstalling it.

<!-- Trigger Android APK workflow after SDK setup fix. -->

## Cloud profile backups

The Android Resources screen can connect folders exposed by Android's Storage Access Framework for Google Drive, Yandex Disk, and Microsoft OneDrive. Multiple providers can be selected and the active model profile can be streamed into a separate archive on each connected provider. The archive contains a SHA-256 manifest for every included file. Local model data is never removed by cloud backup.

This is currently a cloud backup/replication feature, not a mounted system disk or transparent remote shard store. Providers must expose a writable document-tree picker on the device; native OAuth integrations, automatic tiered offloading, remote random-access reads, and cloud restore are not yet implemented. Provider transfer speed and limits apply.


## NCUL 1.4.2 and visual learning

The learning screen reads subjects and lesson structure from the installed NCUL package. Package-owned PNG/JPEG/WebP images and MP4 videos are integrity-checked during installation. The visual-learning screen can feed still images and sampled video frames through the same visual encoder used by the CameraX camera path; users can optionally label detected visual regions. Existing camera controls remain available.

The standalone auditory-training and self-pronunciation features have been removed. The microphone remains available only for explicit voice-chat sessions; old background microphone state is stopped rather than restored after an app update.

The NCUL package is published separately from the APK. Current feature-test package: [NCUL 1.4.2](https://github.com/sagdulind-stack/NeuroCore-LearningPrograms/releases/tag/ncul-v1.4.2-feature).
