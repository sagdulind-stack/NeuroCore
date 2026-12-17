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
- The Live client can send text/audio and request status; UI routing and real call audio
  are separate integration steps.

## Message contract

| Message | Payload | Purpose |
|---|---|---|
| GET_STATUS | none | Request brain/native status |
| STATUS | status flags/text | Reply |
| TEACH_TEXT | prompt, text | Feed an explicit teaching pair into existing text-sequence learning |
| AUDIO_FRAME | float samples, count | Feed a short 16 kHz mono normalized frame |
| AUDIO_UTTERANCE_END | none | Finalize observation and request durable save |

## Lifecycle and limitations

- The Live app can start the brain foreground service from a user-initiated Live screen.
  Android may still restrict background starts, and force-stop or vendor power management
  can terminate either app.
- This is local IPC, not a network URL and not an internet service.
- The exported service is protected by a signature permission; do not weaken it to
  `normal` or `dangerous`.
- Audio frames must be delivered in order and at the core's expected 16 kHz mono rate.
  The current Messenger transport is an initial implementation, not a high-throughput
  production audio transport. A later measured optimization may replace frame transport
  with a bounded shared-memory or file-descriptor stream without changing the conceptual
  NeuroCore Link protocol.
- The current native pipeline can process acoustic frames and observe its learned acoustic
  representation; this does not provide general speech-to-text. Do not claim that raw
  teacher audio has been semantically understood.
- The Live UI must not send microphone audio to NeuroCore unless its routing explicitly
  includes NeuroCore. Teacher-generated audio and user microphone routing remain distinct.
- No build or runtime test has been performed yet.
