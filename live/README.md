# NeuroCore Live

An embedded Android library module inside the single NeuroCore application for a real-time call platform fully controlled by one
platform owner. The owner creates calls with NeuroCore and may invite friends to participate.
New registrations remain pending until the owner approves them. Approved friends can join only
through a valid owner-issued invitation; they cannot create calls or co-administer the platform.

## Current implementation

- Embedded Android library: `:live`, packaged inside the single `org.neurocore.app` APK.
- Intended use: open **NeuroCore Live** from the NeuroCore navigation and confirm the local brain connection. Live uses the same installed app and its `BrainService`; no second APK or install is required.
- NeuroCore Live establishes one in-app Messenger connection only after the user confirms pairing; the same bound brain service is reused across Home, Calls, and Learning tabs.
- Leaving the Live section only unbinds its client. It does not stop the main NeuroCore foreground service or delete/reset the brain's saved state. The main app's explicit full-shutdown command stops simulation and removes the foreground notification even while Live remains bound; a later Live call can start the brain again.
- The internal `LINK_START_BRAIN` attach action preserves the main app's existing microphone/self-speech state instead of resetting it.
- Modern bottom navigation: Home, Calls, History, Learning, More.
- Organized landing page with quick access to the main sections.
- Call-room UI with two animated speaker orbs.
- Separate microphone-recipient controls; Gemini teacher-audio mute is connected, while ChatGPT and NeuroCore voice controls remain disabled until their independent audio outputs exist.
- Pause/resume and disconnect controls; pause and the fully muted microphone route stop the physical AudioRecord capture, and resume creates a fresh recorder.
- Camera permission flow and local CameraX preview with explicit on/off controls.
- Gemini teacher-audio mute is connected; the other participant playback switches remain UI policy controls. Muting output does not stop capture or learning.
- A connected source-level call pipeline captures microphone PCM, obtains final transcripts from
  Gemini Live, sends them to the primary teacher endpoint, synthesizes teacher-authored text through
  Gemini TTS using Fenrir, and plays the returned PCM audio.
- Teacher decisions contain a separate task for the native NeuroCore brain. Live waits for
  BrainStateStore's save acknowledgement on supervised text examples, asks the brain's own
  generator for an answer, and returns that generated answer to the primary teacher for evaluation.
  The teacher can direct up to three consecutive autonomous learner attempts before waiting for
  another human turn.
- Gemini is not allowed to choose lessons, grade the learner, or take over when the primary teacher is unavailable.
- Gemini transcription uses the dedicated `gemini-transcribe-live-1` model first, with `gemini-3.5-transcribe-live` as an allowlisted fallback. It uses VERBATIM mode and consumes finalized
  `inputTranscription` events directly rather than waiting for `turnComplete`; idle WebSocket
  closures are reconnected. Gemini TTS uses its configured allowlist. Fallback is restricted to
  the same configured billing mode.
  The app never changes FREE to PAID automatically. Each provider has a separate explicit paid-mode
  switch and requires a positive provider-side daily budget to be recorded before paid requests.
- Teacher connection profiles can be saved and switched independently; profile metadata and API keys are encrypted through Android Keystore.
- When the teacher endpoint is OpenRouter, the settings screen can select `openrouter/free`, which delegates each request to an available zero-priced text model from OpenRouter’s free router.
- The settings screen can request an OpenAI-compatible `/models` catalogue and select a returned model. A zero price is marked as verified only when it comes from the trusted OpenRouter HTTPS catalogue; other endpoints remain price-unverified unless the owner checks them manually.
- The current generic teacher adapter supports the OpenAI Chat Completions protocol. Other API protocols require a dedicated adapter and are not assumed compatible merely because a URL was entered.
- The teacher gateway uses an OpenAI Chat-Completions-compatible endpoint supplied by the user.
  The official `api.openai.com` endpoint is blocked in FREE mode because OpenAI API usage is billed
  separately from ChatGPT subscriptions. It can only be used after the owner explicitly enables PAID mode.
- Owner-only platform control and friend/guest permissions documented under `live/docs/`.

## Ownership and friends

- The design allows one platform owner. Secure backend provisioning is not implemented yet.
- Only the owner can create/start calls, invite or remove friends, end calls, and change shared
  platform or NeuroCore settings.
- New registrations require the owner's approval before becoming friend accounts.
- Planned: every registration request appears in the owner's in-app Requests queue and triggers an email notification for the same backend request.
- Planned: the email's secure review link opens a protected web page where the owner can choose FRIEND, ADMIN, reject, or initiate a separate protected OWNER transfer.
- Planned: decisions from email review and the app update one shared backend record and synchronize across both surfaces. These flows are not operational until the backend and mail provider are deployed.
- The app includes a registration-requests management screen foundation for owner review; it does not yet load real requests.
- The intended approval roles are `FRIEND` and restricted `ADMIN`; rejection denies access. `OWNER` is a separate protected ownership-transfer flow and cannot create multiple owners. Server enforcement is not implemented yet.
- Approved friends may accept the owner's invitation and participate in the call with NeuroCore.
- Friends cannot create calls, invite people, manage participants, edit shared state, or administer
  NeuroCore, provider settings, or platform memory.
- Backend authorization is mandatory; client-side button visibility is not a security boundary.
- Users' private histories remain private by default.

## AI role hierarchy and coordination

- The configured primary teacher endpoint is the sole pedagogical decision-maker.
- Gemini Live is a bounded voice assistant: it captures speech and provides transcripts; Gemini TTS
  speaks only text authored by the primary teacher.
- Gemini cannot independently teach, grade, change the lesson plan, or take over if the teacher is unavailable.
- Strict free mode blocks the official OpenAI API endpoint. A free Chat-Completions-compatible
  provider can occupy the teacher role, but must not be presented as the official ChatGPT model.
- NeuroCore remains an independent learner and owns its learning mechanism and durable learned state.
- The role contract is in `live/src/main/java/org/neurocore/live/ai/TeacherVoiceArchitecture.kt`.
- The orchestration pipeline is in `live/src/main/java/org/neurocore/live/ai/TeacherVoiceCoordinator.kt`.
  It forwards transient learner audio, submits final Gemini transcripts to the teacher, executes only
  teacher-authored decisions, and sends the brain's native generated response back for evaluation.
- `OpenAiCompatibleTeacherGateway.kt` calls the configured chat-completions-compatible teacher endpoint.
- `GeminiVoiceProviderGateway.kt` uses Gemini Live WebSocket transcription and Gemini TTS unary
  synthesis with raw 24 kHz PCM output; TTS is returned per utterance, not as provider-side live streaming.
- `LiveLessonSession.kt` captures PCM through Android AudioRecord and plays Gemini TTS PCM output through AudioTrack.
- `NeuroCoreLinkAudioAdapter.kt` converts PCM16 to 16 kHz mono frames of at most 320 samples and
  uses the main app's existing text-teaching, text-generation, and audio-frame IPC messages.
- Provider credentials and lesson text history are encrypted locally with Android Keystore.
- This is source-level integration only; no build or end-to-end device test has been run yet.

## Camera, video, and sound controls

The Calls screen can request camera permission and show a local CameraX preview. This is not yet
a remote video call: room signaling, WebRTC media transport, remote participant rendering, and
Gemini JPEG frame forwarding are still outstanding. Gemini Live's documented video input is
frame-based at approximately 1 FPS, not a full high-frame-rate video stream.

The Gemini teacher-audio playback switch is connected to the current AudioTrack output. The
separate ChatGPT and NeuroCore playback switches are still UI policy controls; ChatGPT currently
returns text and NeuroCore's independent speech output is not yet exposed over the local IPC protocol.

## What is not connected yet

The current screens do not yet provide production registration/authentication, a live synchronized
request queue, email delivery, protected email review, approval/rejection API, server-side owner
verification, invitations, room creation, cloud history sync, or remote room/video transport.
Gemini model catalog discovery and local encrypted provider storage are implemented in source, but
free-tier eligibility is not exposed as a reliable API field; the owner must verify the project's
Free tier and keep Cloud Billing disabled.

The backend must be authoritative for all permissions. A regular user must not be able to create
calls or invite people by modifying the app or sending a forged client request.

## Provider billing policy

- FREE and PAID are independent settings for the primary teacher and Gemini; neither provider can change the other provider’s mode.
- FREE is the default. The app never switches to PAID automatically, including after HTTP 429/403 responses.
- The owner must explicitly enable and save PAID mode for the affected provider. The app also requires a positive daily budget value to be recorded and instructs the owner to configure the actual hard spending cap in the provider dashboard.
- The local budget value is a confirmation/configuration guard, not a guaranteed spend limiter. Arbitrary provider APIs do not expose a universal enforceable spending-control API; the provider-side budget is authoritative.
- In FREE mode, the owner must confirm that the endpoint/project is genuinely free and has no paid fallback. Unknown pricing is not automatically treated as $0.
- The OpenAI-compatible teacher gateway blocks the official `api.openai.com` endpoint in FREE mode. ChatGPT subscriptions do not include OpenAI API usage.
- Dedicated Gemini Live transcription models are used for TEXT-only transcription. Conversational Live models that require AUDIO response modality are not used by this transcript-only adapter.
- If a provider reports an explicit quota-exhaustion signal, stop microphone capture and pause the lesson. Show the owner a choice to open that provider’s paid settings or end the call. If the owner does nothing, remain paused.
- Temporary network errors, unsupported models, and generic service outages must not be mislabeled as exhausted quota.
- All retries stay within the provider’s explicitly selected billing mode.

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

NeuroCore Link uses a two-sided local pairing flow. The main NeuroCore app searches for the
opens the embedded Live section and confirms the local pairing request. The user must then
press **Подтвердить соединение** inside Live. Live starts the main `BrainService`, binds through
the signature-protected Messenger interface, and waits until both the native engine and the brain
simulation report ready. Only then is the pairing persisted and the call-start control allowed.
The same app-wide IPC connection is reused across Live tabs. The client exposes status,
text-teaching, text-generation, and audio-frame operations. The main NeuroCore app owns and saves
its own learning state. This is local Android IPC, not a cloud URL. Build and device verification
remain pending. See [NEUROCORE_LINK.md](docs/NEUROCORE_LINK.md).

### Current training path

The Learning screen retains the manual supervised-training console. In addition, the Calls flow
automatically sends teacher-approved learning examples to the native association learner and asks
the brain to generate its own response. The teacher then evaluates that response and provides the
next correction or task. This is a genuine closed-loop source integration using the existing
NeuroCore core; it does not imply general language understanding. Provider configuration, build,
quota tests, and device verification are still required.
