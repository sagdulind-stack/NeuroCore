#include "neurocore/auditory_encoder.hpp"
#include <algorithm>
#include <cmath>
namespace neurocore {
namespace {
constexpr float kPi = 3.14159265358979323846F;
struct PitchEstimate { float hz{}; float confidence{}; };

PitchEstimate estimatePitch(const float* x, std::size_t count, int sampleRate) {
    if (!x || count < 160 || sampleRate <= 0) return {};
    double mean = 0.0;
    for (std::size_t i = 0; i < count; ++i) mean += x[i];
    mean /= static_cast<double>(count);

    const int minLag = std::max(2, sampleRate / 320);
    const int maxLag = std::min(static_cast<int>(count / 2), sampleRate / 70);
    if (maxLag <= minLag) return {};

    double best = 0.0;
    int bestLag = 0;
    for (int lag = minLag; lag <= maxLag; ++lag) {
        double cross = 0.0, left = 0.0, right = 0.0;
        const std::size_t limit = count - static_cast<std::size_t>(lag);
        for (std::size_t i = 0; i < limit; ++i) {
            const double a = static_cast<double>(x[i]) - mean;
            const double b = static_cast<double>(x[i + static_cast<std::size_t>(lag)]) - mean;
            cross += a * b;
            left += a * a;
            right += b * b;
        }
        const double denominator = std::sqrt(left * right);
        const double correlation = denominator > 1.0e-12 ? cross / denominator : 0.0;
        if (correlation > best) { best = correlation; bestLag = lag; }
    }
    if (bestLag == 0 || best < 0.35) return {};
    return {static_cast<float>(sampleRate) / static_cast<float>(bestLag),
            static_cast<float>(std::clamp(best, 0.0, 1.0))};
}
}

AuditoryEncoder::AuditoryEncoder(int rate) : sampleRate_(rate) {
    noiseFloor_.fill(0.0005F);
}

std::vector<SensorySpike> AuditoryEncoder::processFrame(const float* x, std::size_t count) {
    std::vector<SensorySpike> out;
    if (!x || count == 0 || sampleRate_ <= 0) return out;

    double sumSquares = 0.0;
    for (std::size_t i = 0; i < count; ++i) {
        if (!std::isfinite(x[i])) return out;
        sumSquares += static_cast<double>(x[i]) * x[i];
    }
    const float frameRms = static_cast<float>(std::sqrt(sumSquares / static_cast<double>(count)));
    const PitchEstimate rawPitch = estimatePitch(x, count, sampleRate_);
    if (rawPitch.confidence > 0.35F) {
        smoothedPitchHz_ = smoothedPitchHz_ > 0.0F ? smoothedPitchHz_ * 0.72F + rawPitch.hz * 0.28F : rawPitch.hz;
        smoothedPitchConfidence_ = smoothedPitchConfidence_ * 0.65F + rawPitch.confidence * 0.35F;
    } else {
        smoothedPitchConfidence_ *= 0.82F;
        if (smoothedPitchConfidence_ < 0.08F) smoothedPitchHz_ = 0.0F;
    }
    const PitchEstimate pitch{smoothedPitchHz_, smoothedPitchConfidence_};

    for (std::size_t ch = 0; ch < kChannelCount; ++ch) {
        const float fraction = static_cast<float>(ch + 1) / static_cast<float>(kChannelCount + 1);
        const float freq = 90.0F * std::pow(80.0F, fraction);
        const float omega = 2.0F * kPi * freq / static_cast<float>(sampleRate_);
        const float coeff = 2.0F * std::cos(omega);
        float q1 = 0.0F, q2 = 0.0F;
        for (std::size_t i = 0; i < count; ++i) {
            const float q0 = x[i] + coeff * q1 - q2;
            q2 = q1;
            q1 = q0;
        }
        const float power = std::max(0.0F, q1 * q1 + q2 * q2 - coeff * q1 * q2);
        const float energy = std::sqrt(power) / static_cast<float>(count);
        const float threshold = std::max(0.001F, noiseFloor_[ch] * 2.5F);
        const float relativeEnergy = energy / std::max(frameRms, 0.0005F);
        const float flux = std::max(0.0F, relativeEnergy - previousEnergy_[ch]);
        const float onset = std::clamp(flux * 1.5F, 0.0F, 1.0F);

        if (energy > threshold) {
            const float level = std::clamp((energy - threshold) / (threshold + 0.01F), 0.0F, 1.0F);
            const float strength = std::clamp(0.55F * level + 0.30F * onset +
                0.15F * pitch.confidence, 0.0F, 1.0F);
            out.push_back({static_cast<ChannelId>(ch), strength, pitch.hz,
                           pitch.confidence, onset});
        }

        previousEnergy_[ch] = relativeEnergy * 0.72F + previousEnergy_[ch] * 0.28F;
        if (energy < noiseFloor_[ch] * 2.0F)
            noiseFloor_[ch] = noiseFloor_[ch] * 0.995F + energy * 0.005F;
    }
    return out;
}

void AuditoryEncoder::reset() noexcept {
    noiseFloor_.fill(0.0005F);
    previousEnergy_.fill(0.0F);
    smoothedPitchHz_ = 0.0F;
    smoothedPitchConfidence_ = 0.0F;
}
}
