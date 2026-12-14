#pragma once
#include "neurocore/types.hpp"
#include <cstddef>
#include <array>
#include <cstdint>
#include <vector>
namespace neurocore {
struct VisualRegion {
    std::uint64_t trackId{};
    float centerX{}, centerY{}, width{}, height{}, areaFraction{}, meanLuminance{}, edgeStrength{};
    std::array<float,27> descriptor{};
};
class VisualEncoder {
public:
    std::vector<SensorySpike> processGrayFrame(const std::uint8_t* pixels, std::size_t width, std::size_t height);
    std::vector<float> describeGrayFrame(const std::uint8_t* pixels, std::size_t width, std::size_t height) const;
    std::vector<VisualRegion> detectAndTrackRegions(const std::uint8_t* pixels, std::size_t width, std::size_t height);
    const std::vector<VisualRegion>& regions() const noexcept { return regions_; }
    void reset() noexcept;
private:
    std::vector<std::uint8_t> previousFrame_;
    std::size_t previousWidth_{0};
    std::size_t previousHeight_{0};
    std::vector<VisualRegion> regions_;
    std::uint64_t nextTrackId_{1};
};
}
