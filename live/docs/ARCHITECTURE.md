# NeuroCore Live architecture

## Product boundary

NeuroCore Live is an Android library module embedded in the single `org.neurocore.app` application. It must not replace, rename, or remove the existing NeuroCore brain app or the `:keygen` module.

## Account and conversation history

The NeuroCore Live account is separate from a ChatGPT account. It is intended to authenticate
the user and synchronize NeuroCore Live conversations, lesson summaries, settings, and explicit
memory. The account system does not grant access to a user's active ChatGPT voice session.

Authentication and cloud persistence require a trusted backend and a selected identity/database
provider. Do not ship placeholder authentication as if it were real authentication.

## Provider credentials and free-model policy

- Provider credentials are entered separately for each supported provider.
- Secrets must be stored using Android Keystore-backed encryption or exchanged for short-lived
  session credentials through a trusted backend.
- Never commit API keys, access tokens, or provider secrets.
- Discover the provider's current model catalog and free-tier terms at runtime where supported.
- Treat paid models, trial credits, and unknown billing status as ineligible.
- Do not silently upgrade, purchase credits, or fall back to a paid model.
- Only models that support the required real-time audio transport may be selected for a live call.
- A text-only free model may be useful for non-live tasks, but it is not a voice-call fallback.

## Automatic failover

The provider adapter reports model availability, authentication errors, quota exhaustion, and
retry timing. The router selects the next confirmed-free real-time audio model. It must not loop
back to a model already exhausted during the same call.

When every configured free real-time model reports quota exhaustion, the call coordinator must:
1. stop sending microphone audio;
2. tell the user that all configured free voice-model quotas are exhausted;
3. tell NeuroCore that the teacher connection ended because no free voice model remains;
4. finish the call without paid fallback;
5. preserve the conversation transcript, lesson state, and memory summary.

A temporary network/provider outage is not the same as exhausted free quota and should be
reported separately.

## Three-party audio room

The room has three logically separate audio routes:
- user microphone -> ChatGPT teacher, NeuroCore, both, or neither;
- teacher-generated lesson audio -> NeuroCore, user, both, or neither;
- playback -> user independently chooses whether to hear ChatGPT and NeuroCore.

Routing must be enforced before audio is transmitted. Muting playback must not accidentally
disable incoming processing or change microphone recipients.

## Privacy and lifecycle

Raw microphone frames are transient by default and must not be written to persistent storage.
Conversation text, explicit lesson notes, and user-approved memory may be persisted. Background
calls require a user-started foreground service, a persistent notification, and current Android
permissions. Force-stopping the process ends the live transport.

## Build policy

Do not run Gradle, CMake, NDK, APK, AAB, or other compilation commands until the project owner
explicitly authorizes a build. Source inspection and static review are allowed.


## Local NeuroCore Link

The unified NeuroCore app owns the brain process and durable learned state. The embedded Live section attaches to the app's foreground service and communicates through the existing signature-protected Messenger contract. The protocol supports status, explicit text teaching pairs, native text generation, audio-frame delivery, and utterance-end markers. The live call routes transient audio and teacher-created text through this Messenger contract. Live must never access or modify the brain's private files directly. The connection is source-integrated but still needs device verification.


## Current interactive learning path and remaining call work

The Learning screen can submit supervised text pairs (context/question -> expected continuation) through NeuroCore Link and query the native association-based text generator. NeuroCore owns the learned state and commits it with BrainStateStore. This is the current usable teaching path once the unified app is built, installed, and signed.

The source-level local lesson loop is now connected: Android AudioRecord captures transient 16 kHz PCM; Gemini Live WebSocket supplies input transcription only; an OpenAI Chat-Completions-compatible teacher endpoint returns the sole pedagogical decision; Gemini TTS synthesizes the teacher's exact text using Fenrir and returns raw 24 kHz PCM per utterance; AudioTrack plays the returned PCM; and NeuroCore receives teacher/user audio through the existing Messenger link. The Gemini model output is not treated as a teaching decision.

After a teacher turn, Live sends a supervised text association to the main brain and waits for the main service to confirm that BrainStateStore saved it. Live then requests a continuation from NeuroCore's native generator and sends that generated learner response back to the primary teacher for evaluation. The teacher may direct up to three consecutive autonomous learner attempts before the app waits for another human turn. This closes the teacher -> learner task -> native learner response -> teacher evaluation loop. It is implemented in source but has not yet been compiled or verified on a device. Remote room transport, remote video sharing, and NeuroCore's own independent speech output are still separate unfinished features.


## Primary teacher and Gemini voice assistant

The intended authority hierarchy is strict:
- ChatGPT is the sole primary teacher. It chooses lesson goals, explanations, questions,
  corrections, assessment, and next teaching steps.
- Gemini Live is a bounded voice assistant. It captures user speech and audio events and
  renders/speaks text supplied by the primary teacher. It does not independently teach,
  grade, or decide the curriculum.
- NeuroCore remains the learner and owns its learning mechanism and durable learned state.

The call coordinator sends the primary teacher's decisions to the voice assistant as bounded
speech-execution requests. User speech/transcription and permitted audio frames may be relayed
to the primary teacher and NeuroCore. Gemini's own generated interpretation is evidence for
the coordinator, not an authoritative teaching decision. The Gemini session must receive the
role system instruction defined in `ai/GeminiVoiceRolePolicy`.

If ChatGPT is unavailable, the lesson pauses. Gemini must not take over as teacher. The app
must clearly report the primary-teacher outage and preserve the lesson state.

The source-level provider integration is present in `OpenAiCompatibleTeacherGateway`,
`GeminiVoiceProviderGateway`, and `LiveLessonSession`. The user configures a
Chat-Completions-compatible teacher endpoint, model, and key, plus the Gemini API key. In strict
free mode, the official `api.openai.com` endpoint is blocked because OpenAI API billing is
separate from ChatGPT subscriptions. A compatible free provider can fill the primary-teacher role,
but it must not be misrepresented as the official ChatGPT model.

Gemini Live is used for transcription only. Explicit VAD boundaries are sent with
`activityStart`/`activityEnd`; the app prefers `gemini-3.1-flash-live-preview` and falls back
to `gemini-3.8-live` from the allowlist. Gemini TTS uses `generateContent` with raw 24 kHz
PCM response format, Fenrir, and friendly style. The TTS API returns a completed audio response
per teacher utterance; it is not a true provider-side streaming TTS endpoint.

Provider credentials and text lesson history are encrypted with Android Keystore. Gemini's model
catalog is queried to find available allowlisted Live and TTS models. The API does not expose a
reliable free-tier/billing-status field, so the app requires the user to confirm that the Gemini
project has Free-tier access and Cloud Billing is disabled. The official OpenAI endpoint is
blocked and the app never silently uses paid fallback. The code path is integrated but has not
yet been compiled, API-tested, or verified on a device. Never embed provider secrets in the APK
or repository.


## Camera and video-call media

The Calls screen uses CameraX for an explicit, permission-gated local camera preview. Camera state
is independent from microphone routing and incoming AI playback. Turning off AI playback must not
stop audio capture, transcription, or NeuroCore learning; the mixer policy is defined in
`call/CallAudioPolicy.kt`.

The preview is not itself a remote video call. To show the camera to other room participants, a
room transport (for example WebRTC with authenticated signaling and TURN/STUN configuration) must
be implemented and connected. Gemini Live accepts visual context as discrete JPEG frames at about
1 FPS; those frames must be captured, permission-gated, and forwarded through the authenticated
Gemini session. ChatGPT's API integration needs its own supported image/video-frame input path.
Do not claim continuous high-frame-rate video analysis by Gemini: its documented Live video input
is frame-based at 1 FPS.

Camera permission is requested only after the user presses the video button. The camera preview
must stop when video is disabled or the Calls screen is disposed. Raw frames are transient by
default and must not be stored.


## Coordinated teacher/voice execution pipeline

`ai/TeacherVoiceCoordinator.kt` is the call-level orchestration boundary:

1. Transient user PCM frames are routed independently according to the user's selection:
   Gemini/primary teacher, NeuroCore acoustic learner, both, or neither. Audio buffers are copied
   at the boundary and must not be persisted.
2. Gemini's final speech transcript is submitted as a learner turn to the ChatGPT primary-teacher
   adapter. Interim transcripts may update the UI but must not trigger lesson decisions.
3. Only a `TeacherDecision` returned by the primary-teacher adapter is eligible for execution.
   The coordinator displays the teacher text and creates a bounded `VoiceExecutionRequest`.
4. Gemini receives that exact teacher-authored text and synthesizes one 24 kHz PCM response per
   utterance. The PCM is sent transiently to NeuroCore as an audio example and to AudioTrack for
   playback.
5. The playback mixer applies `CallAudioPolicy`; muting output must not stop microphone capture,
   transcription, or NeuroCore audio learning.
6. If the primary teacher becomes unavailable, Gemini is stopped and the lesson fails closed.
   A Gemini quota error never promotes Gemini to teacher and never authorizes paid fallback.

The coordinator remains provider-neutral and uses injected interfaces. Its adapters consume the
encrypted local credentials and connect the microphone, teacher, Gemini transcription/TTS, native
NeuroCore text/audio learning, and playback path. The current playback implementation is a single
Gemini teacher-output track; independent NeuroCore speech output and remote room transport are not
yet connected. The integrated path still requires compilation, API tests, and on-device validation
before it can be called operational.

## Billing constraint

ChatGPT API usage is separate from a ChatGPT subscription and may incur charges. The project is
free-only by default: do not send a billable ChatGPT API request unless the owner explicitly
changes that policy. A free-tier claim must be confirmed for the exact provider/model/account and
current quota; trial credits and unknown billing state are not free eligibility.


The PCM bridge is `ai/NeuroCoreLinkAudioAdapter.kt`. It downmixes interleaved PCM16 to mono,
resamples to the brain service's 16 kHz input rate, emits frames no larger than 320 samples, and
flushes the short in-memory tail at utterance boundaries. The live microphone capture feeds this
bridge according to the user's independent microphone route. Teacher text examples are sent through
`teachText`, and the native generated continuation is returned through `generateText` for teacher
evaluation. This is source-level integration and still awaits build/device verification.


## Main-app-first operating flow

The primary brain remains in the `:android:app` module (`org.neurocore.app`). The intended user
flow is to launch NeuroCore, press **Запустить мозг**, then press **Перейти в NeuroCore Live**.
The main app exposes that handoff button only while its brain-running UI state is true and declares
package visibility for `org.neurocore.live`.

Live creates one app-wide `NeuroCoreLinkClient` when its UI starts and keeps the Messenger binding
while the user navigates between Home, Calls, and Learning. It does not create another brain,
native core, or durable memory. The primary app's `BrainService` is a started foreground service
with a CPU wake lock; unbinding Live does not stop that service. The main app remains the owner of
the brain simulation, microphone/self-speech settings, native learning and `BrainStateStore`.

The dedicated `LINK_START_BRAIN` service action is an attach/ensure-running operation. It starts
the brain if needed, but when the main app has already enabled microphone or self-speech it must
preserve those settings. Live's own transient microphone frames are sent over the same Messenger
protocol to the same running native core.

The main app and Live both define/use the signature-protected `org.neurocore.app.permission.ACCESS_LINK`
permission. Both debug variants use the project's shared Android debug signing identity; both
release variants read the same `NEUROCORE_KEYSTORE_*` environment variables, so they must be
signed with the same certificate for this permission to authorize the binding.

Live unbinds its client when its Activity is disposed, but it does not call `stopService`. The brain
continues under the main app's foreground service and persists its state through the existing
`BrainStateStore`.


## Explicit provider billing modes

The primary teacher and Gemini voice provider each have an independent billing mode (FREE or PAID).
FREE is the default. A quota error never changes the selected mode. A user must explicitly enable
and save PAID for the provider that exhausted its free quota. The call UI then offers a route to
the provider settings or to end the call; it does not dispatch a paid request from the dialog.

The app requires a positive daily budget value as a confirmation guard. This value is not a hard
spending cap: custom API providers do not share a universal budget API, and a client cannot guarantee
that an in-flight provider request is stopped at an exact monetary threshold. The owner must set the
actual hard cap in the provider billing dashboard. Unknown pricing is not automatically treated
as free. Temporary outages and unsupported-model responses are kept separate from explicit quota
exhaustion.

The Gemini transcript-only WebSocket adapter uses dedicated Live transcription model IDs that
support responseModalities=[TEXT]; conversational Live models requiring AUDIO are not suitable
for this adapter.
