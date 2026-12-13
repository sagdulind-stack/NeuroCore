# Unsupervised sub-word segmentation

NeuroCore now contains a streaming change-point segmenter operating on successive 20 ms auditory feature frames. It compares normalized 24-band spectral shape, voiced-pitch movement when both frames have reliable pitch, and onset change. A sufficiently large change closes the preceding region; a maximum region length prevents unbounded buffering.

The segmenter deliberately has no phoneme inventory, language rules, dictionary, pretrained recognizer, or labels. Its output is only a set of candidate acoustic regions. The user must teach the meaning or spelling of a region, and later stages must learn whether regions recur consistently across different pronunciations and contexts.

This is a research baseline, not a validated phoneme or syllable detector. Coarticulation, background noise, quiet consonants, unvoiced speech and microphone characteristics can create false or missed boundaries. Thresholds require device data and calibration. The segmenter stores only feature frames in its bounded in-memory working buffer; it does not receive or persist PCM audio.

The module is added to the native library and has a host test source. No build, test execution, APK compilation or device validation has been performed.
