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

    const auto descriptor = encoder.describeGrayFrame(checker.data(), width, height);\n    assert(descriptor.size() == 256);\n    for (float value : descriptor) assert(value >= 0.0F && value <= 1.0F);\n\n    const auto first = encoder.processGrayFrame(checker.data(), width, height);
    assert(!first.empty());

    std::vector<std::uint8_t> changed(width * height, 0);
    const auto motion = encoder.processGrayFrame(changed.data(), width, height);
    assert(!motion.empty());

    encoder.reset();
    const auto blank = encoder.processGrayFrame(changed.data(), width, height);
    assert(blank.empty());
    return 0;
}
