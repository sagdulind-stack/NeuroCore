# Learning subsystem

The network starts without a vocabulary, dictionary, language model, phoneme inventory or canned dialogue. Learning data must come from the user's teaching examples and corrections.

Planned progression:
1. Retain short-lived acoustic event sequences, not raw recordings.
2. Let the user assign a label to a repeated acoustic pattern.
3. Build confidence-aware associations from repeated examples.
4. Distinguish known patterns from unknown ones and ask for teaching instead of guessing.
5. Extend associations from acoustic patterns to letters, words, meanings and visual experiences.

Python is for offline analysis and experiments. Real-time event processing remains in C++.
