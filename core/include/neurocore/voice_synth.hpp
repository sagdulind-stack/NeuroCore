#pragma once
#include <cstdint>
#include <vector>

namespace neurocore {
/**
 * Small procedural source-filter voice prototype.
 * It generates a voiced vowel-like sound; it is not a pretrained TTS model.
 */
class VoiceSynth {
public:
    explicit VoiceSynth(int sampleRate = 16000);
    std::vector<std::int16_t> generateOpenVowel(int durationMs = 650) const;\n    std::vector<std::int16_t> generateOpenVowel(int durationMs, float pitchScale, float formantScale, float breathiness) const;
private:
    int sampleRate_;
};
}
