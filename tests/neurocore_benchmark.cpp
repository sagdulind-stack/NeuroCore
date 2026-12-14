#include "neurocore/brain.hpp"
#include "neurocore/visual_encoder.hpp"

#include <chrono>
#include <cstdint>
#include <iomanip>
#include <iostream>
#include <vector>

namespace {
using Clock = std::chrono::steady_clock;

template <typename Work>
double measureMilliseconds(Work&& work) {
    const auto start = Clock::now();
    work();
    return std::chrono::duration<double, std::milli>(Clock::now() - start).count();
}
}

int main() {
    constexpr int warmupSteps = 500;
    constexpr int measuredSteps = 10000;
    neurocore::Brain brain(512);

    for (int i = 0; i < warmupSteps; ++i) {
        brain.enqueueInputSpike(static_cast<neurocore::NeuronId>(i % 256));
        brain.step(0.001);
    }

    const double simulationMs = measureMilliseconds([&] {
        for (int i = 0; i < measuredSteps; ++i) {
            if ((i % 4) == 0)
                brain.enqueueInputSpike(static_cast<neurocore::NeuronId>((i / 4) % 256));
            brain.step(0.001);
        }
    });

    neurocore::VisualEncoder visual;
    constexpr std::size_t width = 96;
    constexpr std::size_t height = 96;
    std::vector<std::uint8_t> frame(width * height);
    for (std::size_t y = 0; y < height; ++y) {
        for (std::size_t x = 0; x < width; ++x) {
            const auto checker = ((x / 8) + (y / 8)) % 2;
            frame[y * width + x] = static_cast<std::uint8_t>(checker ? 190 : 55);
        }
    }
    constexpr int measuredFrames = 500;
    const double visionMs = measureMilliseconds([&] {
        for (int i = 0; i < measuredFrames; ++i) {
            frame[static_cast<std::size_t>(i % static_cast<int>(frame.size()))] ^= 1U;
            (void)visual.processGrayFrame(frame.data(), width, height);
            (void)visual.describeGrayFrame(frame.data(), width, height);
            (void)visual.detectAndTrackRegions(frame.data(), width, height);
        }
    });

    const double stepUs = simulationMs * 1000.0 / measuredSteps;
    const double frameMs = visionMs / measuredFrames;
    std::cout << std::fixed << std::setprecision(3)
              << "{\n"
              << "  \"benchmark\": \"neurocore-host-smoke-benchmark\",\n"
              << "  \"simulation_steps\": " << measuredSteps << ",\n"
              << "  \"simulation_total_ms\": " << simulationMs << ",\n"
              << "  \"simulation_us_per_step\": " << stepUs << ",\n"
              << "  \"simulation_steps_per_second\": "
              << (simulationMs > 0.0 ? measuredSteps * 1000.0 / simulationMs : 0.0) << ",\n"
              << "  \"visual_frames\": " << measuredFrames << ",\n"
              << "  \"visual_total_ms\": " << visionMs << ",\n"
              << "  \"visual_ms_per_frame\": " << frameMs << ",\n"
              << "  \"neurons\": " << brain.neurons().size() << ",\n"
              << "  \"synapses\": " << brain.synapses().size() << ",\n"
              << "  \"total_spikes\": " << brain.totalSpikes() << "\n"
              << "}\n";
    return 0;
}
