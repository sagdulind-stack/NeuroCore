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
struct MemoryTrace {
    std::uint64_t id{};
    std::string label;
    std::vector<NeuronId> assemblyNeurons;
    std::vector<NeuronId> cueNeurons;
    std::uint32_t repetitions{1};
    float strength{1.0F};
    double lastReinforcedMs{0.0};
};
struct MemoryMatch { std::uint64_t id{}; float confidence{}; std::string label; };
struct AssociationTrace {
    std::uint64_t id{};
    std::string response;
    std::vector<NeuronId> cueNeurons;
    NeuronId outputNeuron{};
    bool hasOutputNeuron{false};
    std::uint32_t repetitions{1};
    double lastReinforcedMs{0.0};
};
struct AssociationMatch { std::uint64_t id{}; float confidence{}; std::string response; };
struct TemporalAssociationTrace {
    std::uint64_t id{};
    std::string response;
    std::vector<std::vector<NeuronId>> frames;
    std::uint32_t repetitions{1};
    double lastReinforcedMs{0.0};
};
struct TemporalAssociationMatch { std::uint64_t id{}; float confidence{}; std::string response; };
struct TemporalMemoryTrace {
    std::uint64_t id{};
    std::string label;
    std::vector<std::vector<NeuronId>> frames;
    std::uint32_t repetitions{1};
    float strength{1.0F};
    double lastReinforcedMs{0.0};
};
struct Synapse {
    NeuronId source{}, target{};
    float weight{0.1F}, eligibility{};
    bool inhibitory{false};
    double lastPreSpikeMs{-1.0}, lastPostSpikeMs{-1.0};
};
class Brain {
public:
    explicit Brain(std::size_t neuronCount = 256);
    NeuronId addNeuron(const NeuronState& initial = {});
    void connect(NeuronId source, NeuronId target, float weight, bool inhibitory = false);
    void injectCurrent(NeuronId neuron, float current);
    void enqueueInputSpike(NeuronId neuron, float amplitude = 1.0F);
    void step(double deltaSeconds);
    void setPlasticityEnabled(bool enabled) noexcept;
    void resetActivity() noexcept;
    std::uint64_t teachMemory(const std::string& label, const std::vector<NeuronId>& cueNeurons);
    std::uint64_t findMemory(const std::vector<NeuronId>& cueNeurons) const;
    MemoryMatch matchMemory(const std::vector<NeuronId>& cueNeurons) const;
    bool relabelMemory(std::uint64_t id, const std::string& label);
    bool forgetMemory(std::uint64_t id);
    std::uint64_t teachAssociation(const std::string& response, const std::vector<NeuronId>& cueNeurons);
    AssociationMatch matchAssociation(const std::vector<NeuronId>& cueNeurons) const;
    std::uint64_t teachTemporalAssociation(const std::string& response, const std::vector<std::vector<NeuronId>>& frames);
    TemporalAssociationMatch matchTemporalAssociation(const std::vector<std::vector<NeuronId>>& frames) const;
    std::uint64_t teachTemporalMemory(const std::string& label, const std::vector<std::vector<NeuronId>>& frames);
    MemoryMatch matchTemporalMemory(const std::vector<std::vector<NeuronId>>& frames) const;
    const std::vector<AssociationTrace>& associations() const noexcept { return associations_; }
    const std::vector<TemporalAssociationTrace>& temporalAssociations() const noexcept { return temporalAssociations_; }
    const std::vector<TemporalMemoryTrace>& temporalMemories() const noexcept { return temporalMemories_; }
    const std::vector<MemoryTrace>& memories() const noexcept { return memories_; }
    bool saveState(const std::string& path) const;
    bool loadState(const std::string& path);
    const std::vector<NeuronState>& neurons() const noexcept { return neurons_; }
    const std::vector<Synapse>& synapses() const noexcept { return synapses_; }
    std::uint64_t totalSpikes() const noexcept { return totalSpikes_; }
private:
    void propagateSpike(NeuronId source);
    void applyStdp(Synapse& synapse, bool pre, double nowMs);
    void rebuildSynapseIndex();
    void adaptStructure(NeuronId justFired);
    bool hasSynapse(NeuronId source, NeuronId target) const;
    bool ensureOutputNeuron(AssociationTrace& association);
    std::vector<NeuronState> neurons_;
    std::vector<Synapse> synapses_;
    std::vector<std::vector<std::size_t>> outgoingSynapses_;
    std::vector<std::vector<std::size_t>> incomingSynapses_;
    std::vector<MemoryTrace> memories_;
    std::uint64_t nextMemoryId_{1};
    std::vector<AssociationTrace> associations_;
    std::uint64_t nextAssociationId_{1};
    std::vector<TemporalAssociationTrace> temporalAssociations_;
    std::uint64_t nextTemporalAssociationId_{1};
    std::vector<TemporalMemoryTrace> temporalMemories_;
    std::uint64_t nextTemporalMemoryId_{1};
    std::vector<SpikeEvent> pendingInputs_;
    std::vector<float> currents_;
    // Bounded structural plasticity: a short co-activity trace drives new synapses
    // and occasional neurogenesis. The trace is transient; learned structure is persisted.
    std::vector<NeuronId> recentSpikeNeurons_;
    std::uint64_t lastNeurogenesisSpike_{0};
    static constexpr std::size_t kGrowthNeuronLimit = 4096;
    static constexpr std::size_t kGrowthSynapseLimit = 65536;
    double simulationTimeMs_{0.0};
    std::uint64_t totalSpikes_{0};
    bool plasticityEnabled_{true};
};
}
