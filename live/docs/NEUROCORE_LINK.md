# NeuroCore Link

NeuroCore Link is the local, on-device connection between the separately installed
**NeuroCore** brain app and **NeuroCore Live**.

## Current implementation

- The main NeuroCore app checks for the installed `org.neurocore.live` package and opens it
  with an explicit pairing-request action.
- The user must confirm the request inside NeuroCore Live. Live then explicitly addresses
  `org.neurocore.app.service.BrainService`, starts that foreground service, and binds to its Messenger endpoint.
- Pairing is persisted only after the service reports both `brain_running=true` and
  `native_ready=true`. The brain reports running only after its simulation completes the first
  successful native step.
- NeuroCore exports that service only behind the custom Android signature permission
  `org.neurocore.app.permission.ACCESS_LINK`.
- The signature permission is intended to ensure that only apps signed with the same
  trusted signing certificate can bind. Both release apps must therefore be signed by
  the same project-controlled certificate. A debug install signed with a different
  certificate will be rejected, as intended.
- The brain service can report its running/native status, accept text teaching pairs
  through the existing text-sequence learner, and accept short normalized audio frames
  for the existing acoustic pipeline.
- End-of-utterance asks the existing brain to observe the latest acoustic sequence and
  saves state through BrainStateStore. Raw frames are not written to disk by the link
  client or protocol.
- The Live client can send supervised text examples and wait for the main service to acknowledge
  that the association was saved through BrainStateStore, request a native generated continuation
  with a callback, send short audio frames and request status.
- The Learning screen now contains a manual training console: enter a context/question and
  the expected continuation, submit the pair to the native learner, then test a prompt.
  This is an actual path into the existing neural association engine, not a simulated answer.
- Text learning is supervised: a teacher/example must supply the expected continuation.
  The native generator can only reproduce continuations supported by learned associations;
  it is not a general-purpose pretrained conversational model.

## Message contract

| Message | Payload | Purpose |
|---|---|---|
| GET_STATUS | none | Request brain/native status |
| STATUS | status flags/text | Reply |
| TEACH_TEXT | prompt, text | Feed an explicit teaching pair into existing text-sequence learning |
| AUDIO_FRAME | float samples, count | Feed a short 16 kHz mono normalized frame |
| AUDIO_UTTERANCE_END | none | Finalize observation and request durable save |
| GENERATE_TEXT | prompt, max_characters | Generate a continuation from learned associations |
| CONFIRM_PAIRING | none | Persist Live pairing only when the native brain simulation is confirmed running |

## Lifecycle and limitations

- The Live app can start the brain foreground service from a user-initiated Live screen.
  Android may still restrict background starts, and force-stop or vendor power management
  can terminate either app.
- This is local IPC, not a network URL and not an internet service.
- The exported service is protected by a signature permission; do not weaken it to
  `normal` or `dangerous`.
- The user initiates discovery from the main NeuroCore app and explicitly confirms inside Live. Opening Live by itself does not start the brain or create a pairing.
- Live keeps one link client for the whole app session after confirmation and reuses it on Home, Calls, and Learning; changing tabs does not disconnect the brain.
- Starting or resuming a call performs a fresh readiness check against the main service's persisted pairing state. The call is not started if the main app is missing, the protected bind fails, the pairing was reset, the native engine is unavailable, or the simulation does not report running.
- The main app's full-stop action explicitly halts simulation, microphone capture, observation, and the foreground notification even if Live is still bound. Live can restart the same service with its attach action when the user next starts a call.
- The PCM adapter keeps speaker source boundaries: when the incoming stream changes between learner and teacher, it ends the previous acoustic utterance before forwarding the next. NeuroCore currently has one acoustic learner stream, so simultaneous independent speaker learning is not claimed.
- Audio frames must be delivered in order and at the core's expected 16 kHz mono rate.
  The current Messenger transport is an initial implementation, not a high-throughput
  production audio transport. A later measured optimization may replace frame transport
  with a bounded shared-memory or file-descriptor stream without changing the conceptual
  NeuroCore Link protocol.
- The current native pipeline can process acoustic frames and observe its learned acoustic
  representation; this does not provide general speech-to-text. Do not claim that raw
  teacher audio has been semantically understood.
- The Calls source now connects AudioRecord capture, explicit VAD utterance boundaries, Gemini Live
  transcription, the configured primary-teacher endpoint, Gemini TTS, and the same NeuroCore Link
  methods. Microphone routing sends raw audio only to the selected recipient(s).
- Each teacher turn is sent to the main brain as a supervised text example. Live waits for the
  service's durable-learning acknowledgement before querying the native generator. The generated
  learner response is shown separately and returned to the teacher for evaluation.
- The teacher can direct up to three consecutive autonomous attempts before the call waits for
  another human turn.
- The acoustic pipeline still does not provide general speech-to-text; semantic text learning uses
  explicit teacher-authored pairs. The current native generator is association-based, not a
  pretrained general-purpose language model.
- The provider/IPC loop is source-integrated but has not been compiled or verified on a device.
  Remote room transport, remote video, and NeuroCore's own independent speech output remain
  separate unfinished features.
