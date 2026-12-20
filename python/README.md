# Python teacher runtime

Python is the audio relay for the on-device Qwen teacher. It receives Qwen-authored
lesson text over a loopback-only socket, synthesizes Russian speech to PCM with
`espeak-ng`, and returns the digital samples to NeuroCore. It does not play audio
through the phone speaker and does not read the phone microphone.

## One-time setup in Termux on the Honor phone

```sh
pkg update
pkg install python espeak-ng
cd ~/NeuroCore
termux-wake-lock
nohup python python/neurocore_teacher_service.py > ~/neurocore-teacher.log 2>&1 &
```

Run this once after installing the Python worker (and again after a phone reboot). It stays in the Termux background; check `~/neurocore-teacher.log` if it does not connect. Keep this local worker running while NeuroCore is doing teacher-led lessons. It binds
only to `127.0.0.1:38765`; it is not exposed to the LAN. The Android app sends
Qwen's lesson text to this worker. Returned 16 kHz mono PCM is fed in 20 ms frames
to the existing C++ `AuditoryEncoder`. The brain receives auditory spikes, then
associates the resulting sensory cue with the written label and persists both the
neural graph and LearningCortex through `BrainStateStore`.

If the worker is unavailable, the lesson is not silently taught through the old
text-to-impulse shortcut: the audio lesson fails and is not marked mastered.

## Files

- `neurocore_teacher.py` contains the Python teaching-policy/coordinator contracts.
- `neurocore_teacher_service.py` is the PCM speech relay used by the Android app.
- Qwen remains the lesson-content generator and evaluator in the Android offline
  teacher runtime. Python does not certify mastery; NeuroCore must still answer
  independent questions before a card can be marked mastered.

The Python process is outside the Android APK and is currently started separately
in Termux. Embedding/auto-starting a Python interpreter inside the APK is not
claimed by this implementation.
