#include "neurocore/auditory_encoder.hpp"
#include <algorithm>
#include <cmath>
namespace neurocore {
AuditoryEncoder::AuditoryEncoder(int rate) : sampleRate_(rate) { noiseFloor_.fill(0.0005F); }
std::vector<SensorySpike> AuditoryEncoder::processFrame(const float* x, std::size_t count) {
    std::vector<SensorySpike> out;
    if (!x || count == 0 || sampleRate_ <= 0) return out;
    double sumSquares = 0.0;
    for (std::size_t i = 0; i < count; ++i) sumSquares += static_cast<double>(x[i]) * x[i];
    const float frameRms = static_cast<float>(std::sqrt(sumSquares / static_cast<double>(count)));

    for (std::size_t ch = 0; ch < kChannelCount; ++ch) {
        const float fraction = static_cast<float>(ch + 1) / static_cast<float>(kChannelCount + 1);
        const float freq = 90.0F * std::pow(80.0F, fraction);
        const float omega = 2.0F * 3.14159265358979323846F * freq / static_cast<float>(sampleRate_);
        const float coeff = 2.0F * std::cos(omega);
        float q1 = 0.0F, q2 = 0.0F;
        for (std::size_t i = 0; i < count; ++i) { const float q0 = x[i] + coeff*q1 - q2; q2=q1; q1=q0; }
        const float power = std::max(0.0F, q1*q1 + q2*q2 - coeff*q1*q2);
        const float energy = std::sqrt(power) / static_cast<float>(count);
        const float threshold = std::max(0.001F, noiseFloor_[ch] * 2.5F);
        const float relativeEnergy = energy / std::max(frameRms, 0.0005F);
        const float spectralFlux = std::max(0.0F, relativeEnergy - previousEnergy_[ch]);
        if (energy > threshold) {
            const float level = std::clamp((energy - threshold) / (threshold + 0.01F), 0.0F, 1.0F);
            const float strength = std::clamp(0.65F * level + 0.35F * spectralFlux * 1.5F, 0.0F, 1.0F);
            out.push_back({static_cast<ChannelId>(ch), strength});
        }
        previousEnergy_[ch] = relativeEnergy * 0.72F + previousEnergy_[ch] * 0.28F;
        if (energy < noiseFloor_[ch] * 2.0F)
            noiseFloor_[ch] = noiseFloor_[ch] * 0.995F + energy * 0.005F;
    }
    return out;
}
void AuditoryEncoder::reset() noexcept { noiseFloor_.fill(0.0005F); previousEnergy_.fill(0.0F); }
}
