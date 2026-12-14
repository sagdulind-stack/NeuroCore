#pragma once
#include <cstdint>
#include <array>
#include <vector>

namespace neurocore {
/**
 * Small procedural source-filter voice prototype.
 * It generates a voiced vowel-like sound; it is not a pretrained TTS model.
 */
class VoiceSynth {
public:
    explicit VoiceSynth(int sampleRate = 16000);
    std::vector<std::int16_t> generateOpenVowel(int durationMs = 650) const;
    std::vector<std::int16_t> generateOpenVowel(int durationMs, float pitchScale, float formantScale, float breathiness) const;
    std::vector<std::int16_t> generateLearnedSound(const std::array<float,24>& spectrum, float pitchHz, float pitchConfidence, float onset, int durationMs, float pitchScale = 1.0F) const;
private:
    int sampleRate_;
};
}
