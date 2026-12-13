# Privacy and Android lifecycle

- Microphone and camera are opt-in and independently controlled. The current milestone enables only microphone input.
- Android microphone permission is requested in the foreground. Audio capture runs through a visible foreground service with a persistent notification.
- Android and device-vendor policies can still stop background work. NeuroCore cannot promise an unkillable process or guaranteed auto-restart.
- Raw PCM frames are held only in short-lived memory buffers, converted into sparse auditory events, then released. No audio recording file is written.
- Turning the microphone off stops new audio input without stopping the neural simulation.
- The brain state is serialized locally to the app's private files directory in a versioned, checksummed format. The service checkpoints periodically and attempts a final save on normal shutdown.
- A force-stop, crash, sudden power loss or storage failure can prevent the final checkpoint. The latest completed checkpoint is the recovery point.
- Camera access is not yet enabled. It will require a separate permission, visible indicator and independently controlled camera pipeline.
