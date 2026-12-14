#include "neurocore/visual_encoder.hpp"

#include <cassert>
#include <cstddef>
#include <cstdint>
#include <vector>

int main() {
    constexpr std::size_t width = 64;
    constexpr std::size_t height = 64;
    neurocore::VisualEncoder encoder;
    std::vector<std::uint8_t> checker(width * height);
    for (std::size_t y = 0; y < height; ++y)
        for (std::size_t x = 0; x < width; ++x)
            checker[y * width + x] = ((x / 8 + y / 8) % 2 == 0) ? 0 : 255;

    const auto descriptor = encoder.describeGrayFrame(checker.data(), width, height);
    assert(descriptor.size() == 256);
    for (float value : descriptor) assert(value >= 0.0F && value <= 1.0F);

    const auto first = encoder.processGrayFrame(checker.data(), width, height);
    assert(!first.empty());

    std::vector<std::uint8_t> changed(width * height, 0);
    const auto motion = encoder.processGrayFrame(changed.data(), width, height);
    assert(!motion.empty());

    std::vector<std::uint8_t> objectFrame(width * height, 0);
    for (std::size_t y = 12; y < 52; ++y)
        for (std::size_t x = 14; x < 50; ++x)
            objectFrame[y * width + x] = 220;
    const auto regions = encoder.detectAndTrackRegions(objectFrame.data(), width, height);
    assert(!regions.empty());
    const auto trackId = regions.front().trackId;
    assert(regions.front().descriptor.size() == 27);
    for (float value : regions.front().descriptor) assert(value >= 0.0F && value <= 1.0F);
    assert(trackId != 0);
    const auto repeatedRegions = encoder.detectAndTrackRegions(objectFrame.data(), width, height);
    assert(!repeatedRegions.empty());
    assert(repeatedRegions.front().trackId == trackId);

    encoder.reset();
    const auto blank = encoder.processGrayFrame(changed.data(), width, height);
    assert(blank.empty());
    return 0;
}
