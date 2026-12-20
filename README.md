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

## NCUL 1.4.2 and visual learning

The learning screen reads subjects and lesson structure from the installed NCUL package. Package-owned PNG/JPEG/WebP images and MP4 videos are integrity-checked during installation. The visual-learning screen can feed still images and sampled video frames through the same visual encoder used by the CameraX camera path; users can optionally label detected visual regions. Existing camera controls remain available.

The standalone auditory-training and self-pronunciation features have been removed. The microphone remains available only for explicit voice-chat sessions; old background microphone state is stopped rather than restored after an app update.

NCUL is distributed separately from the Android application. The Android APK must be built and published only through the repository's **Build and publish NeuroCore release** workflow. That workflow uses the monotonically increasing GitHub Actions run number for `versionCode` and publishes no release APK unless the persistent production signing key is configured.
