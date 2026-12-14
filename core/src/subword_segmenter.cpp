#include "neurocore/subword_segmenter.hpp"
#include <algorithm>
#include <cmath>

namespace neurocore {
SubwordSegmenter::SubwordSegmenter(std::size_t minimumFrames,
                                   std::size_t maximumFrames,
                                   float boundaryThreshold)
    : minimumFrames_(std::max<std::size_t>(1, minimumFrames)),
      maximumFrames_(std::max(minimumFrames_, maximumFrames)),
      boundaryThreshold_(std::clamp(boundaryThreshold, 0.05F, 0.95F)) {
    pending_.reserve(maximumFrames_);
}

float SubwordSegmenter::distance(const AcousticFeatureFrame& a,
                                 const AcousticFeatureFrame& b) noexcept {
    double sumA = 0.0, sumB = 0.0, dot = 0.0;
    for (std::size_t i = 0; i < a.bands.size(); ++i) {
        const double x = std::max(0.0F, a.bands[i]);
        const double y = std::max(0.0F, b.bands[i]);
        sumA += x * x;
        sumB += y * y;
        dot += x * y;
    }
    const double denom = std::sqrt(sumA * sumB);
    const double spectral = denom > 1e-9 ? 1.0 - std::clamp(dot / denom, 0.0, 1.0)
                                          : (sumA + sumB < 1e-9 ? 0.0 : 1.0);
    double pitch = 0.0;
    if (a.pitchConfidence >= 0.35F && b.pitchConfidence >= 0.35F &&
        a.pitchHz > 0.0F && b.pitchHz > 0.0F) {
        pitch = std::min(1.0, std::abs(std::log(a.pitchHz / b.pitchHz)) / std::log(2.0));
    } else if ((a.pitchConfidence >= 0.35F) != (b.pitchConfidence >= 0.35F)) {
        pitch = 0.5;
    }
    const double onset = std::min(1.0, static_cast<double>(std::abs(a.onset - b.onset)));
    return static_cast<float>(std::clamp(0.72 * spectral + 0.18 * pitch + 0.10 * onset, 0.0, 1.0));
}

bool SubwordSegmenter::push(const AcousticFeatureFrame& frame, AcousticSegment& completed) {
    completed = {};
    AcousticFeatureFrame safe = frame;
    for (auto& value : safe.bands) if (!std::isfinite(value) || value < 0.0F) value = 0.0F;
    if (!std::isfinite(safe.pitchHz) || safe.pitchHz < 0.0F) safe.pitchHz = 0.0F;
    if (!std::isfinite(safe.pitchConfidence)) safe.pitchConfidence = 0.0F;
    if (!std::isfinite(safe.onset)) safe.onset = 0.0F;
    safe.pitchConfidence = std::clamp(safe.pitchConfidence, 0.0F, 1.0F);
    safe.onset = std::clamp(safe.onset, 0.0F, 1.0F);

    float change = 0.0F;
    if (!pending_.empty()) change = distance(pending_.back(), safe);
    if (pending_.size() >= minimumFrames_ && change >= boundaryThreshold_) {
        completed.frames.swap(pending_);
        completed.boundaryStrength = change;
    }
    pending_.push_back(safe);
    if (pending_.size() >= maximumFrames_) {
        completed.frames.insert(completed.frames.end(), pending_.begin(), pending_.end());
        pending_.clear();
        completed.boundaryStrength = std::max(completed.boundaryStrength, 1.0F);
        return true;
    }
    return !completed.frames.empty();
}

bool SubwordSegmenter::flush(AcousticSegment& completed) {
    completed = {};
    if (pending_.empty()) return false;
    completed.frames.swap(pending_);
    return true;
}

void SubwordSegmenter::reset() noexcept { pending_.clear(); }
} // namespace neurocore
