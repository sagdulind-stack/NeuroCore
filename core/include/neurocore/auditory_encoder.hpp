#pragma once
#include "neurocore/types.hpp"
#include <array>
#include <cstddef>
#include <vector>
namespace neurocore {
/** Cochlea-inspired feature bank; no vocabulary, phoneme model or pretrained ASR. */
class AuditoryEncoder {
public:
    static constexpr std::size_t kChannelCount = 24;
    explicit AuditoryEncoder(int sampleRate = 16000);
    std::vector<SensorySpike> processFrame(const float* samples, std::size_t count);
    void reset() noexcept;
private:
    int sampleRate_;
    std::array<float, kChannelCount> noiseFloor_{};
    std::array<float, kChannelCount> previousEnergy_{};
    float smoothedPitchHz_{0.0F};
    float smoothedPitchConfidence_{0.0F};
};
}
