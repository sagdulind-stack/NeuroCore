#pragma once
#include "neurocore/types.hpp"
#include <cstddef>
#include <string>
#include <vector>
namespace neurocore {
struct NeuronState {
    double membranePotential{-70.0}, threshold{-55.0}, restingPotential{-70.0};
    double membraneTauMs{20.0}, refractoryRemainingMs{0.0};
    std::uint64_t spikeCount{0};
};
struct Synapse {
    NeuronId source{}, target{};
    float weight{0.1F}, eligibility{};
    double lastPreSpikeMs{-1.0}, lastPostSpikeMs{-1.0};
};
class Brain {
public:
    explicit Brain(std::size_t neuronCount = 256);
    NeuronId addNeuron(const NeuronState& initial = {});
    void connect(NeuronId source, NeuronId target, float weight);
    void injectCurrent(NeuronId neuron, float current);
    void enqueueInputSpike(NeuronId neuron, float amplitude = 1.0F);
    void step(double deltaSeconds);
    void setPlasticityEnabled(bool enabled) noexcept;
    void resetActivity() noexcept;
    bool saveState(const std::string& path) const;
    bool loadState(const std::string& path);
    const std::vector<NeuronState>& neurons() const noexcept { return neurons_; }
    const std::vector<Synapse>& synapses() const noexcept { return synapses_; }
    std::uint64_t totalSpikes() const noexcept { return totalSpikes_; }
private:
    void propagateSpike(NeuronId source);
    void applyStdp(Synapse& synapse, bool pre, double nowMs);
    std::vector<NeuronState> neurons_;
    std::vector<Synapse> synapses_;
    std::vector<SpikeEvent> pendingInputs_;
    std::vector<float> currents_;
    double simulationTimeMs_{0.0};
    std::uint64_t totalSpikes_{0};
    bool plasticityEnabled_{true};
};
}
