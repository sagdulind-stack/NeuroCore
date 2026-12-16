# NeuroCore Live architecture

## Goal

Provide a separate Android voice room where the user, an OpenAI voice agent, and the local NeuroCore system can speak and learn together in real time.

## Agreed interaction

- Two continuously visible speaker orbs: ChatGPT and NeuroCore.
- The active speaker's orb expands/pulses in proportion to voice activity; the other remains idle.
- Each orb has a permanent participant label and a state such as speaking, listening, thinking, or processing.
- Microphone routing is independent from playback routing.
- Microphone targets: both participants, ChatGPT only, NeuroCore only, or nobody.
- Playback controls independently mute ChatGPT and NeuroCore output.
- The user can pause/resume or disconnect.
- A future foreground service may keep a user-started session alive when the UI is backgrounded, subject to Android lifecycle and device-vendor restrictions.
- When a participant is excluded from a microphone route, raw microphone frames must not be sent to that participant or forwarded indirectly through the other participant.

## OpenAI authentication boundary

A ChatGPT consumer account session is not an API credential and does not provide a supported way for a third-party app to attach to the user's existing ChatGPT voice call. Do not scrape app internals, extract session cookies, or impersonate the ChatGPT mobile app.

For a custom app, use an official OpenAI voice API. The trusted backend holds the project API key and creates short-lived Realtime client credentials or establishes the session server-side. The Android app never stores the permanent API key. ChatGPT subscription billing and API billing are separate.

## Conversation memory

The application owns the conversation history:
- append user, assistant, and NeuroCore turns with timestamps and speaker IDs;
- preserve the active lesson transcript and structured lesson state;
- periodically compact older turns into a summary while retaining important corrections, taught examples, and current learning objectives;
- persist locally and resume after app restart;
- allow the user to inspect, edit, export, and delete stored conversation memory;
- send only the relevant context to a newly created OpenAI session.

Realtime session continuity alone must not be treated as durable long-term memory.

## NeuroCore integration

NeuroCore remains an independent learner. OpenAI may generate audio lessons, examples, and explanations, but the local brain must receive actual audio samples for acoustic learning, not only transcripts or letter labels. Corrections from the user must be recorded as explicit teaching signals. The app should show the exact audio/text material sent to each participant.

## Privacy and safety

- Microphone access starts only after explicit user action and Android permission.
- Show a persistent foreground notification during background microphone use.
- Raw microphone frames are transient by default and are not written to storage.
- Never route audio to a participant excluded by the current microphone selection.
- Distinguish user microphone audio from generated lesson audio; route each independently.
- Provide immediate mute and disconnect controls.

## Implementation stages

1. UI prototype (current): two speaker orbs, route selector, independent playback toggles, pause/disconnect controls.
2. Conversation event model and local durable memory.
3. NeuroCore audio bridge and generated lesson-audio pipeline.
4. OpenAI Realtime API gateway with backend-issued short-lived credentials.
5. Audio routing, interruption handling, transcript display, and voice activity animation.
6. Android foreground service, notification actions, lifecycle recovery.
7. Integration tests and device validation.

No build has been run. Do not run any build until the project owner explicitly authorizes it.
