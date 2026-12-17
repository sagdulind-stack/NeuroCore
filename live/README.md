# NeuroCore Live

A separate Android application module for the real-time three-party learning room: the user,
an AI teacher, and the local NeuroCore brain.

## Current implementation

- Separate Android module: `:live`.
- Initial Compose call-room UI with two animated speaker orbs.
- Separate microphone-recipient controls and independent ChatGPT/NeuroCore playback switches.
- Pause/resume and disconnect controls.
- A provider-neutral model metadata type and automatic router that accepts only models explicitly
  marked free and supporting real-time audio.
- Architecture and privacy rules in `docs/ARCHITECTURE.md`.

## Important: what is not connected yet

The current call-room screen is still a UI prototype. It does not yet capture, route, or transmit
audio. The model router is a source-level foundation; provider catalog discovery, live quota
verification, provider adapters, account authentication, secure credential storage, conversation
sync, and the real-time audio transport still need implementation and testing.

Do not display a model as free based only on its name or a temporary trial credit. A provider must
confirm the current free access tier. Paid models and paid fallback routes are never allowed.
When all configured free real-time voice models report quota exhaustion, the call must end with
a clear notice, tell NeuroCore why the teacher disconnected, and preserve the conversation state.

## Account and ChatGPT

A NeuroCore Live account is for this app's own history, settings, and memory synchronization.
Signing into ChatGPT does not expose the active ChatGPT voice call to this app. A custom AI voice
connection requires a supported provider API. Provider secrets must never be embedded in the APK
or committed to GitHub.

## Build policy

Do not run Gradle, CMake, NDK, APK, AAB, or other compilation/build commands until the project
owner explicitly authorizes a build.
