#pragma once
#include "neurocore/types.hpp"
#include <cstddef>
#include <cstdint>
#include <vector>
namespace neurocore {
class VisualEncoder {
public:
    std::vector<SensorySpike> processGrayFrame(const std::uint8_t* pixels, std::size_t width, std::size_t height);
    std::vector<float> describeGrayFrame(const std::uint8_t* pixels, std::size_t width, std::size_t height) const;
    void reset() noexcept;
private:
    std::vector<std::uint8_t> previousFrame_;
    std::size_t previousWidth_{0};
    std::size_t previousHeight_{0};
};
}
