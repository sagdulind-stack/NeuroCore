#pragma once
#include <cstdint>
namespace neurocore {
using NeuronId = std::uint32_t;
using ChannelId = std::uint16_t;
struct SpikeEvent { NeuronId neuron{}; double timeSeconds{}; float amplitude{1.0F}; };
struct SensorySpike {
    ChannelId channel{};
    float strength{};
    float pitchHz{};
    float pitchConfidence{};
    float onsetStrength{};
};
}
