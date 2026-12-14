#pragma once
#include <cstdint>
#include <array>
#include <vector>
#include "neurocore/learning_cortex.hpp"

namespace neurocore {
/**
 * Small procedural voice prototype.
 * It generates an open-vowel demonstration and approximate user-trained acoustic units;
 * it is not a natural or pretrained text-to-speech model.
 */
class VoiceSynth {
public:
    explicit VoiceSynth(int sampleRate = 16000);
    std::vector<std::int16_t> generateOpenVowel(int durationMs = 650) const;
    std::vector<std::int16_t> generateOpenVowel(int durationMs, float pitchScale, float formantScale, float breathiness) const;
    std::vector<std::int16_t> generateLearnedSound(const std::array<float,24>& spectrum, float pitchHz, float pitchConfidence, float onset, int durationMs, float pitchScale = 1.0F) const;
    std::vector<std::int16_t> generateLearnedSequence(const std::vector<AcousticPattern>& frames, int frameDurationMs = 32, float pitchScale = 1.0F) const;
private:
    int sampleRate_;
};
}
