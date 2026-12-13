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

## Development status

This repository currently contains an Android application skeleton, a C++ event-driven neural core with sparse starter connectivity and STDP, a microphone foreground-service path, a cochlea-inspired auditory event encoder, versioned local neural-state checkpoints, and a first neural-engram memory prototype that allocates small assemblies for new taught cues and reinforces existing assemblies on repetition. A low-level visual encoder exists as an isolated scaffold, but camera capture is not connected. User-taught word recognition is not implemented yet; there is no pretrained ASR or vocabulary. These sources have **not** been built, compiled or runtime-tested yet.

## Build policy

Do not run Gradle, CMake, NDK, APK, AAB, desktop or other compilation/build commands until the project owner explicitly authorizes a build.

## Important scientific limitation

A phone microphone provides sampled digital audio. NeuroCore therefore cannot avoid numerical samples at the hardware boundary. The experiment is to transform short-lived samples into sparse auditory events and use event-driven neural dynamics thereafter. This is a bio-inspired software model, not a literal simulation of every biological process.


## Procedural voice prototype

The C++ core now contains a first source-filter voice generator that can synthesize a short open-vowel-like sound without a pretrained TTS model or stored speech recording. Android has a control to play this first generated sound after the native library is built. This is not yet a learned word-speaking system: user-taught sounds still need to be mapped to vocal parameters and sequenced into syllables.
