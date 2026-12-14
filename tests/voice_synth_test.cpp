#include "neurocore/voice_synth.hpp"
#include <array>
#include <cassert>
#include <cstdint>
#include <algorithm>

int main() {
    neurocore::VoiceSynth synth(16000);
    const auto vowel = synth.generateOpenVowel(250, 1.1F, 1.05F, 0.08F);
    assert(vowel.size() == 4000);
    assert(std::any_of(vowel.begin(), vowel.end(), [](std::int16_t x) { return x != 0; }));

    std::array<float,24> voiced{};
    voiced[4] = 0.9F; voiced[8] = 0.7F; voiced[14] = 0.35F;
    const auto learnedVoiced = synth.generateLearnedSound(voiced, 180.0F, 0.9F, 0.2F, 200);
    assert(learnedVoiced.size() == 3200);
    assert(std::any_of(learnedVoiced.begin(), learnedVoiced.end(), [](std::int16_t x) { return x != 0; }));

    const auto learnedUnvoiced = synth.generateLearnedSound(voiced, 0.0F, 0.0F, 0.8F, 120);
    assert(learnedUnvoiced.size() == 1920);
    assert(std::any_of(learnedUnvoiced.begin(), learnedUnvoiced.end(), [](std::int16_t x) { return x != 0; }));

    neurocore::AcousticPattern frame{};
    frame.spectrum = voiced;
    frame.pitchHz = 180.0F;
    frame.pitchConfidence = 0.9F;
    const auto temporal = synth.generateLearnedSequence({frame, frame, frame}, 30);
    assert(!temporal.empty());
    assert(temporal.size() > synth.generateLearnedSound(voiced, 180.0F, 0.9F, 0.2F, 30).size());
    return 0;
}
