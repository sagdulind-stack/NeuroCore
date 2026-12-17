# NeuroCore Live

A separate Android application module for a real-time call platform fully controlled by one
platform owner. The owner creates calls with NeuroCore and may invite friends to participate.
New registrations remain pending until the owner approves them. Approved friends can join only
through a valid owner-issued invitation; they cannot create calls or co-administer the platform.

## Current implementation

- Separate Android module: `:live`.
- Intended use: open the main NeuroCore app, start its brain, then use its **Перейти в NeuroCore Live** button (or switch to Live manually).
- NeuroCore Live owns one app-wide Messenger connection from startup; the same bound brain service is reused across Home, Calls, and Learning tabs.
- Leaving Live only unbinds its client. It does not stop the main NeuroCore foreground service or delete/reset the brain's saved state.
- The `LINK_START_BRAIN` attach action preserves the main app's existing microphone/self-speech state instead of resetting it.
- Modern bottom navigation: Home, Calls, History, Learning, More.
- Organized landing page with quick access to the main sections.
- Call-room UI with two animated speaker orbs.
- Separate microphone-recipient controls and independent ChatGPT, Gemini, and NeuroCore playback switches.
- Pause/resume and disconnect controls.
- Camera permission flow and local CameraX preview with explicit on/off controls.
- Global AI playback mute; playback policy is separate from capture and learning.
- A provider-neutral `TeacherVoiceCoordinator` coordinates final learner transcripts, ChatGPT-authored
  teaching decisions, Gemini speech rendering, and transient audio delivery to NeuroCore.
- Gemini is not allowed to choose lessons, grade the learner, or take over when ChatGPT is unavailable.
- Owner-only platform control and friend/guest permissions documented under `live/docs/`.

## Ownership and friends

- There is one platform owner, securely provisioned on the backend.
- Only the owner can create/start calls, invite or remove friends, end calls, and change shared
  platform or NeuroCore settings.
- New registrations require the owner's approval before becoming friend accounts.
- Every registration request appears in the owner's in-app Requests queue and triggers an email notification for the same backend request.
- The email's secure review link opens a protected web page where the owner can choose FRIEND, reject, or initiate a separate protected OWNER transfer; the Android app offers the same review choices.
- Decisions from email review and the app update one shared backend record and synchronize across both surfaces.
- The app includes a registration-requests management screen foundation for owner review.
- Normal approval grants `FRIEND`; rejection denies access. `OWNER` is a separate protected ownership-transfer flow and cannot create multiple owners.
- Approved friends may accept the owner's invitation and participate in the call with NeuroCore.
- Friends cannot create calls, invite people, manage participants, edit shared state, or administer
  NeuroCore, provider settings, or platform memory.
- Backend authorization is mandatory; client-side button visibility is not a security boundary.
- Users' private histories remain private by default.

## AI role hierarchy and coordination

- ChatGPT is the sole primary teacher and makes all pedagogical decisions.
- Gemini Live is a bounded voice/multimedia assistant: it may capture speech, provide transcript/audio
  events, and speak only text authored by ChatGPT.
- Gemini cannot independently teach, grade, change the lesson plan, or take over if ChatGPT is unavailable.
- NeuroCore remains an independent learner and owns its learning mechanism and durable learned state.
- The role contract is in `live/src/main/java/org/neurocore/live/ai/TeacherVoiceArchitecture.kt`.
- The orchestration pipeline is in `live/src/main/java/org/neurocore/live/ai/TeacherVoiceCoordinator.kt`.
  It forwards transient learner audio to Gemini and NeuroCore, sends final transcripts to the primary
  teacher, and routes teacher-approved speech audio to NeuroCore and the output mixer.
- `NeuroCoreLinkAudioAdapter.kt` converts transient interleaved PCM16 to 16 kHz mono frames of at
  most 320 samples and forwards learner/teacher audio through the existing NeuroCore Link service.
- The coordinator uses injected provider interfaces. Actual ChatGPT/Gemini provider adapters,
  credential handling, live transport, audio capture/mixing, and device verification are not yet
  connected; the presence of the coordinator does not mean a real provider call is operational.

## Camera, video, and sound controls

The Calls screen can request camera permission and show a local CameraX preview. This is not yet
a remote video call: room signaling, WebRTC media transport, remote participant rendering, and
Gemini JPEG frame forwarding are still outstanding. Gemini Live's documented video input is
frame-based at approximately 1 FPS, not a full high-frame-rate video stream.

The global AI mute is a playback policy control. The real audio mixer must apply
`CallAudioPolicy` so muting playback never disables microphone capture, transcription, or
NeuroCore learning.

## What is not connected yet

The current screens are UI foundations. They do not yet provide real registration, authentication,
live synchronized request queue, email delivery, protected email review page, approval/rejection API,
server-side owner verification, invitations, room creation, cloud history, provider catalog discovery,
live quota verification, secure credential storage, actual ChatGPT/Gemini adapters, or real-time
audio transport.

The backend must be authoritative for all permissions. A regular user must not be able to create
calls or invite people by modifying the app or sending a forged client request.

## Free-only model policy

- Only provider-confirmed free models are eligible.
- Trial credits and unknown billing status do not count as free.
- Only models supporting the required real-time audio transport may be used for a live call.
- Paid models and paid fallback routes are never allowed.
- When all configured free real-time voice models report quota exhaustion, stop the call, explain
  the reason to the user and NeuroCore, and preserve the conversation state.
- A temporary network/provider outage must not be mislabeled as exhausted quota.

## Account and ChatGPT

A NeuroCore Live account is for this app's own history, settings, and memory synchronization.
Signing into ChatGPT does not expose the active ChatGPT voice call to this app. A custom AI voice
connection requires a supported provider API. ChatGPT API usage is billed separately from a
ChatGPT subscription; the app must not make billable requests or use paid fallback without explicit
owner approval. Provider secrets must never be embedded in the APK or committed to GitHub.

## Build policy

Do not run Gradle, CMake, NDK, APK, AAB, or other compilation/build commands until the project
owner explicitly authorizes a build.

See [REGISTRATION_APPROVAL_WORKFLOW.md](docs/REGISTRATION_APPROVAL_WORKFLOW.md) for the detailed review and role-assignment rules.

## Local connection to the main NeuroCore app

NeuroCore Live includes a local NeuroCore Link client. When the Calls screen opens, it looks for the
separately installed `org.neurocore.app`, starts its foreground brain service, and binds through a
signature-protected Messenger interface. The client exposes status, text-teaching and audio-frame
operations. The main NeuroCore app owns and saves its own learning state. This is local Android IPC,
not a cloud URL. The current call microphone/audio routing is not yet wired to these methods, and
the connection has not been runtime-tested. See [NEUROCORE_LINK.md](docs/NEUROCORE_LINK.md).

### Current training path

The Learning screen has a manual supervised-training console. Enter a context/question and the
expected continuation; NeuroCore Live sends the pair through NeuroCore Link to the main app's native
association learner, then the native text generator can be queried with a prompt. This is a genuine
learning path using the existing NeuroCore core. It does not imply general language understanding
or a connected ChatGPT voice teacher. Real call transport, provider authentication, live teacher
transcript/audio ingestion, and microphone routing remain unimplemented and require provider
configuration plus device testing.
