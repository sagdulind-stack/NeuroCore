#include "neurocore/auditory_encoder.hpp"

#include <cassert>
#include <cmath>
#include <cstddef>
#include <vector>

int main() {
    constexpr int sampleRate = 16000;
    constexpr std::size_t frameSize = 320;
    constexpr float pi = 3.14159265358979323846F;
    neurocore::AuditoryEncoder encoder(sampleRate);

    std::vector<float> frame(frameSize);
    for (std::size_t i = 0; i < frame.size(); ++i) {
        frame[i] = 0.45F * std::sin(2.0F * pi * 220.0F *
            static_cast<float>(i) / static_cast<float>(sampleRate));
    }

    bool foundPitch = false;
    for (int repeat = 0; repeat < 5; ++repeat) {
        const auto events = encoder.processFrame(frame.data(), frame.size());
        assert(!events.empty());
        for (const auto& event : events) {
            if (event.pitchConfidence > 0.35F && event.pitchHz > 180.0F && event.pitchHz < 260.0F)
                foundPitch = true;
        }
    }
    assert(foundPitch);

    encoder.reset();
    const std::vector<float> silence(frameSize, 0.0F);
    const auto silentEvents = encoder.processFrame(silence.data(), silence.size());
    assert(silentEvents.empty());
    return 0;
}
