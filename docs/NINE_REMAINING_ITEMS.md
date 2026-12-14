# Nine remaining completion areas

This document separates the **minimum first-learning-stage foundation** from the later research work. The initial training workflow is being made usable now; advanced capabilities can be completed after the user has collected real examples. Source implementation does not equal device verification.

## 1. Active 90 GiB neural graph storage
**Current state:** the Android shard store writes and verifies 64 MiB snapshot chunks under a 90 GiB logical quota. The native graph checkpoint is still monolithic and capped at 256 MiB; the live graph is resident in RAM.
**Required for completion:** versioned graph-page records, stable neuron/synapse page IDs, incremental dirty-page writes, transactional root-manifest commits, page-level loading/eviction, crash recovery, migration from native state v1-v6, and memory-pressure tests. Snapshot chunking alone is not active graph paging.
**Status:** not complete.

## 2. Phoneme discovery and recognition
**First-learning stage:** acoustic candidate segments can be taught as sound units; temporal examples can be reinforced with repeated user-labelled samples. The UI explicitly calls them acoustic fragments, not phonemes.
**Later:** robust speaker/noise adaptation, self-supervised clustering, stable cross-session unit identity, confidence calibration and labelled-corpus evaluation.
**Status:** ready for user-supervised sound-unit collection; automatic phoneme discovery deferred.

## 3. Letter/grapheme learning
**Current state:** the user can explicitly map a learned sound unit to a written grapheme; recognized units can be concatenated.
**Required for completion:** many-to-many sound/grapheme alignment, correction and ambiguity handling, word-boundary learning, held-out evaluation, and a user-visible distinction between a directly taught mapping and a generalized mapping. Automatic alphabet discovery cannot be inferred from manually entered labels.
**Status:** supervised mapping exists; generalized grapheme learning is not complete.

## 4. Word-level learned speech
**First-learning stage:** the synthesizer reconstructs stored acoustic prototypes frame by frame, smooths joins, composes a recent utterance from recognized learned units, and composes an optional typed word through longest-match lookup over written forms explicitly taught by the user. Unknown chunks are not guessed.
**Later:** natural consonant articulation, coarticulation, prosody, stable speaker identity, robust phoneme segmentation and listening evaluation remain research work.
**Status:** the first user-taught word-composition path is implemented in source; natural TTS is not claimed.

## 5. Self-generated speech and learned meaning
**First-learning stage:** autonomous playback can attempt newly observed learned acoustic sequences after repeated observations; user-taught sound units can be assembled into a word through explicit written-form mappings. Existing phrase and dialogue associations preserve user-taught meaning and context.
**Later:** autonomous intention, novel semantic composition, free-form inference, contradiction handling and genuinely novel answers remain unimplemented.
**Status:** first learning-to-vocalize path is in source; free-form understanding/reasoning is not claimed.

## 6. Temporal video and audiovisual learning
**First-learning stage:** eight-frame temporal visual prototypes now include whole-frame descriptors plus tracked-region position/size/area features. Repeated sequences reinforce temporal traces. When microphone and camera are simultaneously enabled, completed utterances are associated with the current visual prototype and recognized sound units.
**Later:** semantic object identity, part/whole structure, robust tracking through occlusion/camera motion, causal event understanding and held-out scene evaluation remain research work.
**Status:** temporal video patterns and audiovisual co-occurrence implemented in source; semantic scene understanding is not claimed.

## 7. Full memory browser
**First-learning stage:** the searchable, paginated summary now includes native engrams/associations plus LearningCortex sound units, graphemes, phrases, visual prototypes and dialogue turns. Neural engrams support relabel/delete.
**Later:** typed filters, confidence/source metadata, safe edit/delete for every sidecar type, undo and a bounded native index rather than building the full summary string.
**Status:** useful unified learning summary implemented in source; full management UI deferred.

## 8. Controlled performance and energy benchmarks
**Current state:** live CPU/RAM/thermal/battery telemetry and native stage timing counters exist. A host benchmark harness is provided in `tests/neurocore_benchmark.cpp`.
**Required for completion:** run repeated host and target-device experiments, report median/p95 and hardware/compiler metadata, measure persistence and audio/vision paths, and compare energy using a controlled baseline. The harness is not evidence until run.
**Status:** source harness only; measurements pending.

## 9. Build, automated tests, update and HONOR device verification
**First-learning stage:** the source paths and UI workflow are prepared, but an installable APK and device operation are not yet confirmed. Existing application ID and version/signing configuration are preserved.
**Required before training on the phone:** explicit authorization to build/test, successful native/Android build, signed in-place update using the original production key, and a short microphone/checkpoint smoke test on HONOR ELI-NX9. Never uninstall or clear app data to work around an update failure.
**Status:** source prepared; install/device verification is the only immediate blocker to beginning phone-based training.

## Non-negotiable safety and honesty rules
- The goal of this phase is to start collecting user-labelled sound, grapheme, phrase and simple visual examples—not to claim human-like understanding.
- Do not run builds or tests until the user explicitly authorizes them.
- Keep `applicationId=org.neurocore.app`, the production signing certificate, and monotonically increasing versionCode for in-place updates.
- Never clear the app's private data as an update workaround.
- Preserve the no-pretrained-ASR/LLM and no-raw-audio-storage requirements.

## Autonomous first learning behavior

The first collection phase now includes anonymous acoustic sequence clustering after each completed utterance and throttled anonymous whole-frame visual clustering while the camera is enabled. User-provided sound labels and written forms are optional later associations; anonymous reinforcement does not erase labels. Self-speech is independently opt-in and may synthesize the latest learned acoustic units once they have each reached three observations. This remains an approximate vocalization, not natural speech or autonomous language understanding. Camera observation remains foreground-only due to Android background-camera restrictions.
