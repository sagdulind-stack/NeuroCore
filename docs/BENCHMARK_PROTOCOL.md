# Reproducible benchmark protocol

The host benchmark target is a measurement harness, not a performance claim. It measures:
- warmed-up neural simulation throughput on a deterministic 512-neuron starter network;
- average wall-clock time per simulation step;
- a repeatable 96×96 grayscale visual workload including feature extraction, frame description and region detection/tracking.

Build and run manually only after explicit authorization. The benchmark is intentionally not registered as a CTest test, so a normal test run will not execute a long benchmark accidentally.

For comparable results, record CPU model, OS, compiler and optimization flags, power mode, thermal state, commit SHA, and at least five independent runs. Report median and p95, not only the best run. Run a separate Android benchmark on the target HONOR device after the app is built and authorized. Battery current is a whole-device estimate and must not be presented as app-only energy.

This harness does not measure microphone capture, JNI overhead, persistence throughput, 90 GiB storage, Android UI rendering, or app-specific energy. It does not validate real-time guarantees.
