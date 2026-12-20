# Python teacher runtime

Python hosts the trusted teaching coordinator and pedagogical policy network. It is not a pretrained speech or language model and it does not replace NeuroCore's sensory pathways.

- `neurocore_teacher.py` selects teaching actions, coordinates voice-first lessons, sends structured context to Qwen, and enforces mastery-gated transitions from voice to text.
- NeuroCore's native audio adapter supplies audio-event/perception results and its speech output adapter handles playback.
- Qwen creates explanations, examples and exercises. It cannot certify that NeuroCore heard or learned something.
- Voice-first tracks remain audio-first until unseen examples, delayed recall, multiple speakers and verified stage evaluations pass.
- Python is not allowed in the per-spike C++ simulation loop.

The Android application must embed and invoke this trusted module through a managed Python runtime before these functions are available on-device. NCUL packages provide declarative model weights/configuration and content; they do not supply executable Python code.
