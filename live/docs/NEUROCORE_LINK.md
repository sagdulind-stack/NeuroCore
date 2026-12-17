# NeuroCore Link

NeuroCore Link is the local, on-device connection between the separately installed
**NeuroCore** brain app and **NeuroCore Live**.

## Current implementation

- NeuroCore Live checks for package `org.neurocore.app` and explicitly addresses
  `org.neurocore.app.service.BrainService`.
- Live starts the existing brain foreground service, then binds to its Messenger endpoint.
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

## Lifecycle and limitations

- The Live app can start the brain foreground service from a user-initiated Live screen.
  Android may still restrict background starts, and force-stop or vendor power management
  can terminate either app.
- This is local IPC, not a network URL and not an internet service.
- The exported service is protected by a signature permission; do not weaken it to
  `normal` or `dangerous`.
- Live keeps one link client for the whole app session and reuses it on Home, Calls, and Learning; changing tabs does not disconnect the brain.
- The PCM adapter keeps speaker source boundaries: when the incoming stream changes between learner and teacher, it ends the previous acoustic utterance before forwarding the next. NeuroCore currently has one acoustic learner stream, so simultaneous independent speaker learning is not claimed.
- Audio frames must be delivered in order and at the core's expected 16 kHz mono rate.
  The current Messenger transport is an initial implementation, not a high-throughput
  production audio transport. A later measured optimization may replace frame transport
  with a bounded shared-memory or file-descriptor stream without changing the conceptual
  NeuroCore Link protocol.
- The current native pipeline can process acoustic frames and observe its learned acoustic
  representation; this does not provide general speech-to-text. Do not claim that raw
  teacher audio has been semantically understood.
- The current Calls screen still does not have a real ChatGPT provider session, room transport,
  or microphone/audio routing. The two speaker orbs remain presentation UI.
- The manual Learning screen can teach and query NeuroCore through the local link, but it is
  not yet the full teacher-student voice call. To complete that, a real teacher provider and
  its transcript/audio event stream must be connected, then the explicit routing controls
  must feed only the selected recipients.
- No build or runtime test has been performed yet.
