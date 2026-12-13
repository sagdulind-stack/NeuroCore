#pragma once
#include <array>
#include <cstddef>
#include <cstdint>
#include <vector>

namespace neurocore {

// Unsupervised change-point segmentation. It discovers repeatable acoustic
// regions from feature movement; it does not assign phoneme or syllable names.
struct AcousticFeatureFrame {
    std::array<float, 24> bands{};
    float pitchHz{};
    float pitchConfidence{};
    float onset{};
};

struct AcousticSegment {
    std::vector<AcousticFeatureFrame> frames;
    float boundaryStrength{};
};

class SubwordSegmenter {
public:
    explicit SubwordSegmenter(std::size_t minimumFrames = 3,
                              std::size_t maximumFrames = 40,
                              float boundaryThreshold = 0.42F);
    // Returns a completed segment when a change point or maximum length occurs.
    bool push(const AcousticFeatureFrame& frame, AcousticSegment& completed);
    bool flush(AcousticSegment& completed);
    void reset() noexcept;
    std::size_t pendingFrames() const noexcept { return pending_.size(); }
private:
    static float distance(const AcousticFeatureFrame& a,
                          const AcousticFeatureFrame& b) noexcept;
    std::size_t minimumFrames_;
    std::size_t maximumFrames_;
    float boundaryThreshold_;
    std::vector<AcousticFeatureFrame> pending_;
};

} // namespace neurocore
