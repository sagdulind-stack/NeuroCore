#include "neurocore/brain.hpp"
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <limits>
#include <stdexcept>
#include <type_traits>
#include <utility>
namespace neurocore {
namespace {
template <typename T> void appendPod(std::vector<std::uint8_t>& out, const T& value) {
    static_assert(std::is_trivially_copyable_v<T>);
    const auto* p = reinterpret_cast<const std::uint8_t*>(&value);
    out.insert(out.end(), p, p + sizeof(T));
}
template <typename T> bool readPod(const std::vector<std::uint8_t>& in, std::size_t& offset, T& value) {
    static_assert(std::is_trivially_copyable_v<T>);
    if (offset > in.size() || in.size() - offset < sizeof(T)) return false;
    std::memcpy(&value, in.data() + offset, sizeof(T));
    offset += sizeof(T);
    return true;
}
std::uint64_t checksum(const std::vector<std::uint8_t>& data) {
    std::uint64_t hash = 1469598103934665603ULL;
    for (const auto byte : data) { hash ^= byte; hash *= 1099511628211ULL; }
    return hash;
}
constexpr std::uint64_t kMaxNeurons = 1'000'000;
constexpr std::uint64_t kMaxSynapses = 20'000'000;
constexpr std::uint64_t kMaxPayload = 256ULL * 1024ULL * 1024ULL;
constexpr float kMaxSynapticWeight = 2.0F;
constexpr float kMaxInjectedCurrent = 1000.0F;
constexpr std::size_t kMaxPendingInputs = 1'000'000;

double temporalSimilarity(const std::vector<std::vector<NeuronId>>& left,
                          const std::vector<std::vector<NeuronId>>& right) {
    if (left.empty() || right.empty()) return 0.0;
    const auto visualFeatures = [](const auto& frames) {
        std::vector<NeuronId> features;
        for (const auto& frame : frames)
            for (const auto id : frame) if (id >= 256 && id < 512) features.push_back(id);
        std::sort(features.begin(), features.end());
        features.erase(std::unique(features.begin(), features.end()), features.end());
        return features;
    };
    const auto leftVisual = visualFeatures(left);
    const auto rightVisual = visualFeatures(right);
    if (leftVisual.empty() != rightVisual.empty()) return 0.0;
    if (!leftVisual.empty()) {
        std::size_t commonVisual = 0;
        for (const auto id : leftVisual)
            if (std::binary_search(rightVisual.begin(), rightVisual.end(), id)) ++commonVisual;
        const std::size_t totalVisual = leftVisual.size() + rightVisual.size() - commonVisual;
        const double visualScore = totalVisual ? static_cast<double>(commonVisual) / totalVisual : 0.0;
        if (visualScore < 0.25) return 0.0;
    }
    struct Cell { double cost{std::numeric_limits<double>::infinity()}; std::size_t length{}; };
    std::vector<std::vector<Cell>> dp(left.size() + 1, std::vector<Cell>(right.size() + 1));
    dp[0][0] = {0.0, 0};
    for (std::size_t i = 1; i <= left.size(); ++i) {
        for (std::size_t j = 1; j <= right.size(); ++j) {
            std::size_t common = 0;
            for (const auto id : left[i - 1])
                if (std::binary_search(right[j - 1].begin(), right[j - 1].end(), id)) ++common;
            const std::size_t total = left[i - 1].size() + right[j - 1].size() - common;
            const double frameScore = total == 0 ? 1.0 : static_cast<double>(common) / total;
            const double distance = 1.0 - frameScore;
            const Cell* previous = &dp[i - 1][j - 1];
            if (dp[i - 1][j].cost < previous->cost) previous = &dp[i - 1][j];
            if (dp[i][j - 1].cost < previous->cost) previous = &dp[i][j - 1];
            dp[i][j] = {previous->cost + distance, previous->length + 1};
        }
    }
    const auto& result = dp.back().back();
    if (result.length == 0) return 0.0;
    return std::clamp(1.0 - result.cost / static_cast<double>(result.length), 0.0, 1.0);
}
}

Brain::Brain(std::size_t count) : neurons_(std::max<std::size_t>(count, 24)), currents_(std::max<std::size_t>(count, 24), 0.0F) {
    outgoingSynapses_.resize(neurons_.size());
    incomingSynapses_.resize(neurons_.size());
    // Deterministic sparse starter topology: reserve 256 auditory feature IDs
    // (spectral/time, pitch and onset) as input neurons in the default 512-neuron
    // network. The remaining neurons form the recurrent association layer.
    // Visual feature events stimulate the second half directly; no object labels
    // or semantic meanings are preloaded.
    const std::size_t sensoryCount = std::min<std::size_t>(256, neurons_.size() / 2);
    if (neurons_.size() > sensoryCount) {
        const std::size_t hiddenCount = neurons_.size() - sensoryCount;
        for (std::size_t channel = 0; channel < sensoryCount; ++channel) {
            for (std::size_t branch = 0; branch < 8; ++branch) {
                const auto target = static_cast<NeuronId>(sensoryCount + ((channel * 37 + branch * 53) % hiddenCount));
                connect(static_cast<NeuronId>(channel), target, 0.65F);
            }
        }
        const std::size_t inhibitoryCount = std::max<std::size_t>(1, hiddenCount / 8);
        const std::size_t excitatoryCount = hiddenCount - inhibitoryCount;
        for (std::size_t i = 0; i < excitatoryCount; ++i) {
            const auto source = static_cast<NeuronId>(sensoryCount + i);
            const auto target = static_cast<NeuronId>(sensoryCount + ((i * 17 + 29) % excitatoryCount));
            if (source != target) connect(source, target, 0.18F);
        }
        // Sparse inhibitory interneurons provide local feedback to the association layer.
        for (std::size_t i = 0; i < inhibitoryCount; ++i) {
            const auto interneuron = static_cast<NeuronId>(sensoryCount + excitatoryCount + i);
            const auto driver = static_cast<NeuronId>(sensoryCount + (i * 7) % excitatoryCount);
            connect(driver, interneuron, 0.28F);
            for (std::size_t branch = 0; branch < 8; ++branch) {
                const auto target = static_cast<NeuronId>(sensoryCount + (i * 19 + branch * 11) % excitatoryCount);
                connect(interneuron, target, 0.35F, true);
            }
        }
    }
}
NeuronId Brain::addNeuron(const NeuronState& initial) {
    neurons_.push_back(initial);
    currents_.push_back(0.0F);
    outgoingSynapses_.emplace_back();
    incomingSynapses_.emplace_back();
    return static_cast<NeuronId>(neurons_.size() - 1);
}
void Brain::connect(NeuronId source, NeuronId target, float weight, bool inhibitory) {
    if (source >= neurons_.size() || target >= neurons_.size())
        throw std::out_of_range("Invalid synapse endpoint");
    if (!std::isfinite(weight)) throw std::invalid_argument("Synapse weight must be finite");
    const auto index = synapses_.size();
    synapses_.push_back({source, target, std::clamp(weight, 0.0F, kMaxSynapticWeight),
                         0.0F, inhibitory, -1.0, -1.0});
    outgoingSynapses_[source].push_back(index);
    incomingSynapses_[target].push_back(index);
}
void Brain::injectCurrent(NeuronId id, float current) {
    if (id >= neurons_.size()) throw std::out_of_range("Unknown neuron");
    if (!std::isfinite(current)) return;
    currents_[id] = std::clamp(currents_[id] + current, -kMaxInjectedCurrent, kMaxInjectedCurrent);
}
void Brain::enqueueInputSpike(NeuronId id, float amplitude) {
    if (id >= neurons_.size()) throw std::out_of_range("Unknown neuron");
    if (!std::isfinite(amplitude) || pendingInputs_.size() >= kMaxPendingInputs) return;
    pendingInputs_.push_back({id, simulationTimeMs_ / 1000.0, std::clamp(amplitude, 0.0F, 4.0F)});
}
void Brain::setPlasticityEnabled(bool enabled) noexcept { plasticityEnabled_ = enabled; }
void Brain::resetActivity() noexcept {
    for (auto& n : neurons_) { n.membranePotential = n.restingPotential; n.refractoryRemainingMs = 0.0; }
    std::fill(currents_.begin(), currents_.end(), 0.0F);
    pendingInputs_.clear();
}

MemoryMatch Brain::matchMemory(const std::vector<NeuronId>& input) const {
    if (input.empty()) return {};
    std::vector<NeuronId> cue = input;
    std::sort(cue.begin(), cue.end());
    cue.erase(std::unique(cue.begin(), cue.end()), cue.end());
    for (const auto id : cue) if (id >= neurons_.size()) return {};

    MemoryMatch best;
    double bestScore = 0.0;
    for (const auto& memory : memories_) {
        std::size_t common = 0;
        for (const auto id : cue)
            if (std::binary_search(memory.cueNeurons.begin(), memory.cueNeurons.end(), id)) ++common;
        const std::size_t total = cue.size() + memory.cueNeurons.size() - common;
        const double score = total ? static_cast<double>(common) / total : 0.0;
        if (score > bestScore) {
            bestScore = score;
            best.id = memory.id;
            best.label = memory.label;
        }
    }
    best.confidence = static_cast<float>(bestScore);
    if (bestScore < 0.65) best.id = 0;
    return best;
}
std::uint64_t Brain::findMemory(const std::vector<NeuronId>& input) const {
    return matchMemory(input).id;
}

bool Brain::relabelMemory(std::uint64_t id,const std::string& label) {
    if(label.empty()||label.size()>4096)return false;
    auto it=std::find_if(memories_.begin(),memories_.end(),[&](const auto& memory){return memory.id==id;});
    if(it==memories_.end())return false;
    it->label=label;return true;
}
bool Brain::forgetMemory(std::uint64_t id) {
    auto it=std::find_if(memories_.begin(),memories_.end(),[&](const auto& memory){return memory.id==id;});
    if(it==memories_.end())return false;
    const auto assembly=it->assemblyNeurons;
    synapses_.erase(std::remove_if(synapses_.begin(),synapses_.end(),[&](const Synapse& s){
        return std::binary_search(assembly.begin(),assembly.end(),s.source)||
               std::binary_search(assembly.begin(),assembly.end(),s.target);
    }),synapses_.end());
    memories_.erase(it);
    rebuildSynapseIndex();
    return true;
}

std::uint64_t Brain::teachAssociation(const std::string& response, const std::vector<NeuronId>& input) {
    if (response.empty() || response.size() > 8192 || input.empty()) return 0;
    std::vector<NeuronId> cue = input;
    std::sort(cue.begin(), cue.end());
    cue.erase(std::unique(cue.begin(), cue.end()), cue.end());
    if (cue.size() > 512) return 0;
    for (const auto id : cue) if (id >= neurons_.size()) return 0;

    AssociationTrace* best = nullptr;
    double bestScore = 0.0;
    for (auto& association : associations_) {
        std::size_t common = 0;
        for (const auto id : cue)
            if (std::binary_search(association.cueNeurons.begin(), association.cueNeurons.end(), id)) ++common;
        const std::size_t total = cue.size() + association.cueNeurons.size() - common;
        const double score = total ? static_cast<double>(common) / total : 0.0;
        if (score > bestScore) { bestScore = score; best = &association; }
    }
    if (best && bestScore >= 0.65 && best->response == response) {
        // Reinforce an existing context→symbol candidate. A different symbol
        // becomes a separate competing output neuron instead of overwriting it.
        ++best->repetitions;
        best->lastReinforcedMs = simulationTimeMs_;
        return ensureOutputNeuron(*best) ? best->id : 0;
    }

    AssociationTrace association;
    association.id = nextAssociationId_++;
    association.response = response;
    association.cueNeurons = std::move(cue);
    association.lastReinforcedMs = simulationTimeMs_;
    associations_.push_back(std::move(association));
    if (!ensureOutputNeuron(associations_.back())) { associations_.pop_back(); return 0; }
    return associations_.back().id;
}

AssociationMatch Brain::matchAssociation(const std::vector<NeuronId>& input) const {
    if (input.empty()) return {};
    std::vector<NeuronId> cue = input;
    std::sort(cue.begin(), cue.end());
    cue.erase(std::unique(cue.begin(), cue.end()), cue.end());
    if (cue.size() > 512) return {};
    for (const auto id : cue) if (id >= neurons_.size()) return {};

    AssociationMatch best;
    double bestScore = 0.0;
    for (const auto& association : associations_) {
        std::size_t common = 0;
        for (const auto id : cue)
            if (std::binary_search(association.cueNeurons.begin(), association.cueNeurons.end(), id)) ++common;
        const std::size_t total = cue.size() + association.cueNeurons.size() - common;
        const double score = total ? static_cast<double>(common) / total : 0.0;
        if (score > bestScore) {
            bestScore = score;
            best.id = association.id;
            best.response = association.response;
        }
    }
    best.confidence = static_cast<float>(bestScore);
    if (bestScore < 0.65) best.id = 0;
    return best;
}


std::uint64_t Brain::teachTemporalAssociation(
    const std::string& response, const std::vector<std::vector<NeuronId>>& inputFrames) {
    if (response.empty() || response.size() > 8192 || inputFrames.empty() || inputFrames.size() > 9) return 0;
    std::vector<std::vector<NeuronId>> frames = inputFrames;
    std::size_t totalFeatures = 0;
    for (auto& frame : frames) {
        std::sort(frame.begin(), frame.end());
        frame.erase(std::unique(frame.begin(), frame.end()), frame.end());
        if (frame.size() > 512) return 0;
        totalFeatures += frame.size();
        for (const auto id : frame) if (id >= neurons_.size()) return 0;
    }
    if (totalFeatures == 0 || totalFeatures > 2048) return 0;

    TemporalAssociationTrace* best = nullptr;
    double bestScore = 0.0;
    for (auto& association : temporalAssociations_) {
        const double score = temporalSimilarity(frames, association.frames);
        if (score > bestScore) { bestScore = score; best = &association; }
    }
    if (best && bestScore >= 0.65) {
        best->response = response;
        best->frames = std::move(frames);
        ++best->repetitions;
        best->lastReinforcedMs = simulationTimeMs_;
        return best->id;
    }
    TemporalAssociationTrace association;
    association.id = nextTemporalAssociationId_++;
    association.response = response;
    association.frames = std::move(frames);
    association.lastReinforcedMs = simulationTimeMs_;
    temporalAssociations_.push_back(std::move(association));
    return temporalAssociations_.back().id;
}

TemporalAssociationMatch Brain::matchTemporalAssociation(
    const std::vector<std::vector<NeuronId>>& inputFrames) const {
    if (inputFrames.empty() || inputFrames.size() > 9) return {};
    std::vector<std::vector<NeuronId>> frames = inputFrames;
    std::size_t totalFeatures = 0;
    for (auto& frame : frames) {
        std::sort(frame.begin(), frame.end());
        frame.erase(std::unique(frame.begin(), frame.end()), frame.end());
        if (frame.size() > 512) return {};
        totalFeatures += frame.size();
        for (const auto id : frame) if (id >= neurons_.size()) return {};
    }
    if (totalFeatures == 0 || totalFeatures > 2048) return {};

    TemporalAssociationMatch best;
    for (const auto& association : temporalAssociations_) {
        const double score = temporalSimilarity(frames, association.frames);
        if (score > best.confidence) {
            best.confidence = static_cast<float>(score);
            best.id = association.id;
            best.response = association.response;
        }
    }
    if (best.confidence < 0.65F) best.id = 0;
    return best;
}


std::uint64_t Brain::teachTemporalMemory(
    const std::string& label, const std::vector<std::vector<NeuronId>>& inputFrames) {
    if (label.empty() || label.size() > 4096 || inputFrames.empty() || inputFrames.size() > 9) return 0;
    std::vector<std::vector<NeuronId>> frames = inputFrames;
    std::size_t totalFeatures = 0;
    for (auto& frame : frames) {
        std::sort(frame.begin(), frame.end());
        frame.erase(std::unique(frame.begin(), frame.end()), frame.end());
        if (frame.size() > 512) return 0;
        totalFeatures += frame.size();
        for (const auto id : frame) if (id >= neurons_.size()) return 0;
    }
    if (totalFeatures == 0 || totalFeatures > 2048) return 0;
    std::vector<NeuronId> flattenedCue;
    for (const auto& frame : frames)
        flattenedCue.insert(flattenedCue.end(), frame.begin(), frame.end());
    std::sort(flattenedCue.begin(), flattenedCue.end());
    flattenedCue.erase(std::unique(flattenedCue.begin(), flattenedCue.end()), flattenedCue.end());
    TemporalMemoryTrace* best = nullptr;
    double bestScore = 0.0;
    for (auto& memory : temporalMemories_) {
        const double score = temporalSimilarity(frames, memory.frames);
        if (score > bestScore) { bestScore = score; best = &memory; }
    }
    if (best && bestScore >= 0.65) {
        // Keep the temporal trace linked to a neural engram assembly as well.
        (void)teachMemory(label, flattenedCue);
        best->label = label;
        best->frames = std::move(frames);
        ++best->repetitions;
        best->strength = std::min(8.0F, best->strength + 0.15F);
        best->lastReinforcedMs = simulationTimeMs_;
        return best->id;
    }
    if (teachMemory(label, flattenedCue) == 0) return 0;
    TemporalMemoryTrace memory;
    memory.id = nextTemporalMemoryId_++;
    memory.label = label;
    memory.frames = std::move(frames);
    memory.lastReinforcedMs = simulationTimeMs_;
    temporalMemories_.push_back(std::move(memory));
    return temporalMemories_.back().id;
}

MemoryMatch Brain::matchTemporalMemory(const std::vector<std::vector<NeuronId>>& inputFrames) const {
    if (inputFrames.empty() || inputFrames.size() > 9) return {};
    std::vector<std::vector<NeuronId>> frames = inputFrames;
    std::size_t totalFeatures = 0;
    for (auto& frame : frames) {
        std::sort(frame.begin(), frame.end());
        frame.erase(std::unique(frame.begin(), frame.end()), frame.end());
        if (frame.size() > 512) return {};
        totalFeatures += frame.size();
        for (const auto id : frame) if (id >= neurons_.size()) return {};
    }
    if (totalFeatures == 0 || totalFeatures > 2048) return {};
    MemoryMatch best;
    for (const auto& memory : temporalMemories_) {
        const double score = temporalSimilarity(frames, memory.frames);
        if (score > best.confidence) {
            best.confidence = static_cast<float>(score);
            best.id = memory.id;
            best.label = memory.label;
        }
    }
    if (best.confidence < 0.65F) best.id = 0;
    return best;
}

std::uint64_t Brain::teachMemory(const std::string& label, const std::vector<NeuronId>& input) {
    if (label.empty() || input.empty()) return 0;
    std::vector<NeuronId> cue = input;
    std::sort(cue.begin(), cue.end());
    cue.erase(std::unique(cue.begin(), cue.end()), cue.end());
    for (const auto id : cue) if (id >= neurons_.size()) return 0;

    const auto existingId = findMemory(cue);
    if (existingId != 0) {
        auto it = std::find_if(memories_.begin(), memories_.end(),
            [existingId](const MemoryTrace& item) { return item.id == existingId; });
        if (it != memories_.end()) {
            ++it->repetitions;
            it->strength = std::min(8.0F, it->strength + 0.15F);
            it->lastReinforcedMs = simulationTimeMs_;
            // The user-provided label is authoritative: teaching the same cue with a corrected label relabels this engram.
            it->label = label;
            for (auto& synapse : synapses_) {
                if (std::binary_search(cue.begin(), cue.end(), synapse.source) &&
                    std::binary_search(it->assemblyNeurons.begin(), it->assemblyNeurons.end(), synapse.target))
                    synapse.weight = std::min(2.0F, synapse.weight + 0.05F);
            }
            return it->id;
        }
    }

    if (neurons_.size() + 4U > kGrowthNeuronLimit ||
        synapses_.size() + cue.size() * 4U + 4U > kGrowthSynapseLimit) return 0;

    MemoryTrace memory;
    memory.id = nextMemoryId_++;
    memory.label = label;
    memory.cueNeurons = cue;
    memory.lastReinforcedMs = simulationTimeMs_;
    constexpr std::size_t kAssemblySize = 4;
    for (std::size_t i = 0; i < kAssemblySize; ++i) {
        NeuronState state;
        state.threshold = -52.0;
        memory.assemblyNeurons.push_back(addNeuron(state));
    }
    for (const auto cueNeuron : cue)
        for (const auto assemblyNeuron : memory.assemblyNeurons)
            connect(cueNeuron, assemblyNeuron, 0.35F);
    for (std::size_t i = 0; i < memory.assemblyNeurons.size(); ++i) {
        const auto from = memory.assemblyNeurons[i];
        const auto to = memory.assemblyNeurons[(i + 1) % memory.assemblyNeurons.size()];
        connect(from, to, 0.22F);
    }
    memories_.push_back(std::move(memory));
    return memories_.back().id;
}

void Brain::applyStdp(Synapse& s, bool pre, double nowMs) {
    if (!plasticityEnabled_) return;
    constexpr double tau = 20.0;
    constexpr float rate = 0.002F;
    // Pre-before-post potentiates; post-before-pre depresses.
    if (pre) {
        if (s.lastPostSpikeMs >= 0.0) {
            const double dt = nowMs - s.lastPostSpikeMs;
            if (dt >= 0.0) s.weight -= rate * static_cast<float>(std::exp(-dt / tau));
        }
        s.lastPreSpikeMs = nowMs;
    } else {
        if (s.lastPreSpikeMs >= 0.0) {
            const double dt = nowMs - s.lastPreSpikeMs;
            if (dt >= 0.0) s.weight += rate * static_cast<float>(std::exp(-dt / tau));
        }
        s.lastPostSpikeMs = nowMs;
    }
    s.weight = std::clamp(s.weight, 0.0F, kMaxSynapticWeight);
}
void Brain::propagateSpike(NeuronId source) {
    for (const auto index : outgoingSynapses_[source]) {
        auto& synapse = synapses_[index];
        applyStdp(synapse, true, simulationTimeMs_);
        const double sign = synapse.inhibitory ? -1.0 : 1.0;
        neurons_[synapse.target].membranePotential += sign * static_cast<double>(synapse.weight) * 5.0;
    }
    for (const auto index : incomingSynapses_[source])
        applyStdp(synapses_[index], false, simulationTimeMs_);
}
bool Brain::hasSynapse(NeuronId source, NeuronId target) const {
    if (source >= outgoingSynapses_.size()) return false;
    for (const auto index : outgoingSynapses_[source]) {
        if (index < synapses_.size() && synapses_[index].target == target) return true;
    }
    return false;
}

bool Brain::ensureOutputNeuron(AssociationTrace& association) {
    if (association.hasOutputNeuron && association.outputNeuron < neurons_.size()) return true;
    if (association.cueNeurons.empty() || neurons_.size() >= kGrowthNeuronLimit ||
        synapses_.size() + association.cueNeurons.size() > kGrowthSynapseLimit) return false;
    NeuronState output;
    output.threshold = -63.0;
    output.membraneTauMs = 8.0;
    const auto outputId = addNeuron(output);
    association.outputNeuron = outputId;
    association.hasOutputNeuron = true;
    for (const auto source : association.cueNeurons) {
        if (source != outputId && !hasSynapse(source, outputId)) connect(source, outputId, 1.8F);
    }
    return true;
}

void Brain::adaptStructure(NeuronId justFired) {
    // Structural plasticity is deliberately bounded for mobile devices.
    // Repeated co-activity creates a weak connection; occasional novelty creates
    // a new neuron with links to the current active assembly.
    recentSpikeNeurons_.push_back(justFired);
    if (recentSpikeNeurons_.size() > 32) recentSpikeNeurons_.erase(recentSpikeNeurons_.begin());

    if ((totalSpikes_ % 8U) == 0U && recentSpikeNeurons_.size() >= 2 &&
        synapses_.size() < kGrowthSynapseLimit) {
        const auto source = recentSpikeNeurons_[recentSpikeNeurons_.size() - 2];
        const auto target = recentSpikeNeurons_.back();
        if (source != target && !hasSynapse(source, target))
            connect(source, target, 0.06F);
    }

    if ((totalSpikes_ - lastNeurogenesisSpike_) >= 256U &&
        neurons_.size() < kGrowthNeuronLimit &&
        synapses_.size() + 3U <= kGrowthSynapseLimit) {
        NeuronState newborn;
        newborn.threshold = -53.0;
        newborn.membraneTauMs = 18.0;
        const auto fresh = addNeuron(newborn);
        lastNeurogenesisSpike_ = totalSpikes_;
        // The newborn joins the active assembly instead of receiving a fixed meaning.
        const std::size_t links = std::min<std::size_t>(3, recentSpikeNeurons_.size());
        for (std::size_t i = 0; i < links; ++i) {
            const auto peer = recentSpikeNeurons_[recentSpikeNeurons_.size() - 1U - i];
            if (peer != fresh && !hasSynapse(peer, fresh)) connect(peer, fresh, 0.08F);
        }
    }
}

void Brain::rebuildSynapseIndex() {
    outgoingSynapses_.assign(neurons_.size(), {});
    incomingSynapses_.assign(neurons_.size(), {});
    for (std::size_t i = 0; i < synapses_.size(); ++i) {
        const auto& synapse = synapses_[i];
        if (synapse.source >= neurons_.size() || synapse.target >= neurons_.size()) continue;
        outgoingSynapses_[synapse.source].push_back(i);
        incomingSynapses_[synapse.target].push_back(i);
    }
}
void Brain::step(double seconds) {
    if (!std::isfinite(seconds) || seconds <= 0.0) return;
    const double dt = std::clamp(seconds * 1000.0, 0.01, 50.0);
    simulationTimeMs_ += dt;
    for (const auto& event : pendingInputs_) if (event.neuron < neurons_.size())
        neurons_[event.neuron].membranePotential += 8.0 * event.amplitude;
    pendingInputs_.clear();
    // Process only neurons that existed at the beginning of this tick.
    // Neurogenesis may resize neurons_ while the tick is running; newborn neurons
    // join the next tick, avoiding iterator/reference invalidation and same-tick cascades.
    const std::size_t activeNeuronCount = neurons_.size();
    for (std::size_t i = 0; i < activeNeuronCount; ++i) {
        bool fired = false;
        {
            auto& n = neurons_[i];
            if (n.refractoryRemainingMs > 0.0) {
                n.refractoryRemainingMs = std::max(0.0, n.refractoryRemainingMs - dt);
                n.membranePotential = n.restingPotential;
                currents_[i] = 0.0F;
                continue;
            }
            const double decay = std::exp(-dt / std::max(0.1, n.membraneTauMs));
            n.membranePotential = n.restingPotential +
                (n.membranePotential - n.restingPotential) * decay +
                static_cast<double>(currents_[i]) * dt * 0.05;
            currents_[i] = 0.0F;
            if (n.membranePotential >= n.threshold) {
                n.membranePotential = n.restingPotential;
                n.refractoryRemainingMs = 2.0;
                ++n.spikeCount;
                ++totalSpikes_;
                fired = true;
            }
        }
        if (fired) {
            propagateSpike(static_cast<NeuronId>(i));
            adaptStructure(static_cast<NeuronId>(i));
        }
    }
}

bool Brain::saveState(const std::string& path) const {
    if (path.empty() || neurons_.size() > kMaxNeurons || synapses_.size() > kMaxSynapses) return false;
    std::vector<std::uint8_t> payload;
    appendPod(payload, simulationTimeMs_);
    appendPod(payload, totalSpikes_);
    const std::uint8_t plasticity = plasticityEnabled_ ? 1 : 0;
    appendPod(payload, plasticity);
    const auto neuronCount = static_cast<std::uint64_t>(neurons_.size());
    appendPod(payload, neuronCount);
    for (const auto& n : neurons_) {
        appendPod(payload, n.membranePotential); appendPod(payload, n.threshold);
        appendPod(payload, n.restingPotential); appendPod(payload, n.membraneTauMs);
        appendPod(payload, n.refractoryRemainingMs); appendPod(payload, n.spikeCount);
    }
    const auto synapseCount = static_cast<std::uint64_t>(synapses_.size());
    appendPod(payload, synapseCount);
    for (const auto& s : synapses_) {
        appendPod(payload, s.source); appendPod(payload, s.target);
        appendPod(payload, s.weight); appendPod(payload, s.eligibility);
        appendPod(payload, s.lastPreSpikeMs); appendPod(payload, s.lastPostSpikeMs);
        const std::uint8_t inhibitory = s.inhibitory ? 1 : 0; appendPod(payload, inhibitory);
    }
    const auto memoryCount = static_cast<std::uint64_t>(memories_.size());
    appendPod(payload, memoryCount);
    for (const auto& memory : memories_) {
        appendPod(payload, memory.id);
        const auto labelSize = static_cast<std::uint32_t>(memory.label.size());
        appendPod(payload, labelSize);
        payload.insert(payload.end(), memory.label.begin(), memory.label.end());
        appendPod(payload, memory.repetitions);
        appendPod(payload, memory.strength);
        appendPod(payload, memory.lastReinforcedMs);
        const auto assemblyCount = static_cast<std::uint32_t>(memory.assemblyNeurons.size());
        appendPod(payload, assemblyCount);
        for (const auto id : memory.assemblyNeurons) appendPod(payload, id);
        const auto cueCount = static_cast<std::uint32_t>(memory.cueNeurons.size());
        appendPod(payload, cueCount);
        for (const auto id : memory.cueNeurons) appendPod(payload, id);
    }
    const auto associationCount = static_cast<std::uint64_t>(associations_.size());
    appendPod(payload, associationCount);
    for (const auto& association : associations_) {
        appendPod(payload, association.id);
        const auto responseSize = static_cast<std::uint32_t>(association.response.size());
        appendPod(payload, responseSize);
        payload.insert(payload.end(), association.response.begin(), association.response.end());
        appendPod(payload, association.repetitions);
        appendPod(payload, association.lastReinforcedMs);
        const auto cueCount = static_cast<std::uint32_t>(association.cueNeurons.size());
        appendPod(payload, cueCount);
        for (const auto id : association.cueNeurons) appendPod(payload, id);
        const std::uint8_t hasOutput = association.hasOutputNeuron ? 1 : 0;
        appendPod(payload, hasOutput);
        appendPod(payload, association.outputNeuron);
    }
    const auto temporalCount = static_cast<std::uint64_t>(temporalAssociations_.size());
    appendPod(payload, temporalCount);
    for (const auto& association : temporalAssociations_) {
        appendPod(payload, association.id);
        const auto responseSize = static_cast<std::uint32_t>(association.response.size());
        appendPod(payload, responseSize);
        payload.insert(payload.end(), association.response.begin(), association.response.end());
        appendPod(payload, association.repetitions);
        appendPod(payload, association.lastReinforcedMs);
        const auto frameCount = static_cast<std::uint32_t>(association.frames.size());
        appendPod(payload, frameCount);
        for (const auto& frame : association.frames) {
            const auto featureCount = static_cast<std::uint32_t>(frame.size());
            appendPod(payload, featureCount);
            for (const auto id : frame) appendPod(payload, id);
        }
    }
    const auto temporalMemoryCount = static_cast<std::uint64_t>(temporalMemories_.size());
    appendPod(payload, temporalMemoryCount);
    for (const auto& memory : temporalMemories_) {
        appendPod(payload, memory.id);
        const auto labelSize = static_cast<std::uint32_t>(memory.label.size());
        appendPod(payload, labelSize);
        payload.insert(payload.end(), memory.label.begin(), memory.label.end());
        appendPod(payload, memory.repetitions);
        appendPod(payload, memory.strength);
        appendPod(payload, memory.lastReinforcedMs);
        const auto frameCount = static_cast<std::uint32_t>(memory.frames.size());
        appendPod(payload, frameCount);
        for (const auto& frame : memory.frames) {
            const auto featureCount = static_cast<std::uint32_t>(frame.size());
            appendPod(payload, featureCount);
            for (const auto id : frame) appendPod(payload, id);
        }
    }
    if (payload.size() > kMaxPayload) return false;

    const char magic[4] = {'N','C','R','1'};
    const std::uint32_t version = 7;
    const std::uint64_t payloadSize = payload.size();
    const std::uint64_t digest = checksum(payload);
    const std::string temporary = path + ".tmp";
    std::ofstream out(temporary, std::ios::binary | std::ios::trunc);
    if (!out) return false;
    out.write(magic, sizeof(magic));
    out.write(reinterpret_cast<const char*>(&version), sizeof(version));
    out.write(reinterpret_cast<const char*>(&payloadSize), sizeof(payloadSize));
    out.write(reinterpret_cast<const char*>(&digest), sizeof(digest));
    out.write(reinterpret_cast<const char*>(payload.data()), static_cast<std::streamsize>(payload.size()));
    out.flush();
    if (!out.good()) { out.close(); std::remove(temporary.c_str()); return false; }
    out.close();
    if (std::rename(temporary.c_str(), path.c_str()) != 0) {
        std::remove(temporary.c_str());
        return false;
    }
    return true;
}

bool Brain::loadState(const std::string& path) {
    std::ifstream in(path, std::ios::binary);
    if (!in) return false;
    char magic[4]{}; std::uint32_t version{}; std::uint64_t size{}, digest{};
    in.read(magic, sizeof(magic)); in.read(reinterpret_cast<char*>(&version), sizeof(version));
    in.read(reinterpret_cast<char*>(&size), sizeof(size)); in.read(reinterpret_cast<char*>(&digest), sizeof(digest));
    if (!in.good() || std::memcmp(magic, "NCR1", 4) != 0 || (version < 1 || version > 7) || size > kMaxPayload) return false;
    std::vector<std::uint8_t> payload(static_cast<std::size_t>(size));
    in.read(reinterpret_cast<char*>(payload.data()), static_cast<std::streamsize>(payload.size()));
    if (!in.good() || checksum(payload) != digest) return false;
    char trailing{};
    if (in.read(&trailing, 1)) return false;

    std::size_t offset = 0; double timeMs{}; std::uint64_t spikes{}; std::uint8_t plasticity{};
    std::uint64_t neuronCount{};
    if (!readPod(payload, offset, timeMs) || !readPod(payload, offset, spikes) ||
        !readPod(payload, offset, plasticity) || !readPod(payload, offset, neuronCount) ||
        !std::isfinite(timeMs) || neuronCount == 0 || neuronCount > kMaxNeurons) return false;

    std::vector<NeuronState> loadedNeurons(static_cast<std::size_t>(neuronCount));
    for (auto& n : loadedNeurons) {
        if (!readPod(payload, offset, n.membranePotential) || !readPod(payload, offset, n.threshold) ||
            !readPod(payload, offset, n.restingPotential) || !readPod(payload, offset, n.membraneTauMs) ||
            !readPod(payload, offset, n.refractoryRemainingMs) || !readPod(payload, offset, n.spikeCount)) return false;
        if (!std::isfinite(n.membranePotential) || !std::isfinite(n.threshold) ||
            !std::isfinite(n.restingPotential) || !std::isfinite(n.membraneTauMs) ||
            !std::isfinite(n.refractoryRemainingMs) || n.membraneTauMs <= 0.0) return false;
    }
    std::uint64_t synapseCount{};
    if (!readPod(payload, offset, synapseCount) || synapseCount > kMaxSynapses) return false;
    std::vector<Synapse> loadedSynapses(static_cast<std::size_t>(synapseCount));
    for (auto& s : loadedSynapses) {
        if (!readPod(payload, offset, s.source) || !readPod(payload, offset, s.target) ||
            !readPod(payload, offset, s.weight) || !readPod(payload, offset, s.eligibility) ||
            !readPod(payload, offset, s.lastPreSpikeMs) || !readPod(payload, offset, s.lastPostSpikeMs)) return false;
        std::uint8_t inhibitory = 0;
        if (version >= 3 && !readPod(payload, offset, inhibitory)) return false;
        if (inhibitory > 1 || s.source >= neuronCount || s.target >= neuronCount || !std::isfinite(s.weight) ||
            !std::isfinite(s.eligibility) || !std::isfinite(s.lastPreSpikeMs) ||
            !std::isfinite(s.lastPostSpikeMs)) return false;
        s.inhibitory = inhibitory != 0;
        s.weight = std::clamp(s.weight, 0.0F, kMaxSynapticWeight);
    }
    std::vector<MemoryTrace> loadedMemories;
    std::uint64_t loadedNextMemoryId = 1;
    if (version >= 2) {
        std::uint64_t memoryCount{};
        if (!readPod(payload, offset, memoryCount) || memoryCount > kMaxNeurons) return false;
        loadedMemories.reserve(static_cast<std::size_t>(memoryCount));
        for (std::uint64_t i = 0; i < memoryCount; ++i) {
            MemoryTrace memory;
            std::uint32_t labelSize{}, assemblyCount{}, cueCount{};
            if (!readPod(payload, offset, memory.id) || !readPod(payload, offset, labelSize) ||
                labelSize > 4096 || offset > payload.size() || payload.size() - offset < labelSize) return false;
            memory.label.assign(reinterpret_cast<const char*>(payload.data() + offset), labelSize);
            offset += labelSize;
            if (!readPod(payload, offset, memory.repetitions) ||
                !readPod(payload, offset, memory.strength) ||
                !readPod(payload, offset, memory.lastReinforcedMs) ||
                !readPod(payload, offset, assemblyCount) || assemblyCount > neuronCount) return false;
            memory.assemblyNeurons.resize(assemblyCount);
            for (auto& id : memory.assemblyNeurons)
                if (!readPod(payload, offset, id) || id >= neuronCount) return false;
            if (!readPod(payload, offset, cueCount) || cueCount > neuronCount) return false;
            memory.cueNeurons.resize(cueCount);
            for (auto& id : memory.cueNeurons)
                if (!readPod(payload, offset, id) || id >= neuronCount) return false;
            if (!std::isfinite(memory.strength) || !std::isfinite(memory.lastReinforcedMs)) return false;
            loadedNextMemoryId = std::max(loadedNextMemoryId, memory.id + 1);
            loadedMemories.push_back(std::move(memory));
        }
    }
    std::vector<AssociationTrace> loadedAssociations;
    std::uint64_t loadedNextAssociationId = 1;
    if (version >= 4) {
        std::uint64_t associationCount{};
        if (!readPod(payload, offset, associationCount) || associationCount > kMaxNeurons) return false;
        loadedAssociations.reserve(static_cast<std::size_t>(associationCount));
        for (std::uint64_t i = 0; i < associationCount; ++i) {
            AssociationTrace association;
            std::uint32_t responseSize{}, cueCount{};
            if (!readPod(payload, offset, association.id) ||
                !readPod(payload, offset, responseSize) ||
                responseSize == 0 || responseSize > 8192 ||
                offset > payload.size() || payload.size() - offset < responseSize) return false;
            association.response.assign(reinterpret_cast<const char*>(payload.data() + offset), responseSize);
            offset += responseSize;
            if (!readPod(payload, offset, association.repetitions) ||
                !readPod(payload, offset, association.lastReinforcedMs) ||
                !readPod(payload, offset, cueCount) || cueCount == 0 || cueCount > 512) return false;
            association.cueNeurons.resize(cueCount);
            for (auto& id : association.cueNeurons)
                if (!readPod(payload, offset, id) || id >= neuronCount) return false;
            if (!std::is_sorted(association.cueNeurons.begin(), association.cueNeurons.end()) ||
                std::adjacent_find(association.cueNeurons.begin(), association.cueNeurons.end()) != association.cueNeurons.end() ||
                !std::isfinite(association.lastReinforcedMs)) return false;
            if (version >= 7) {
                std::uint8_t hasOutput = 0;
                if (!readPod(payload, offset, hasOutput) || !readPod(payload, offset, association.outputNeuron) ||
                    hasOutput > 1 || (hasOutput != 0 && association.outputNeuron >= neuronCount)) return false;
                association.hasOutputNeuron = hasOutput != 0;
            }
            loadedNextAssociationId = std::max(loadedNextAssociationId, association.id + 1);
            loadedAssociations.push_back(std::move(association));
        }
    }
    std::vector<TemporalAssociationTrace> loadedTemporalAssociations;
    std::uint64_t loadedNextTemporalAssociationId = 1;
    if (version >= 5) {
        std::uint64_t temporalCount{};
        if (!readPod(payload, offset, temporalCount) || temporalCount > kMaxNeurons) return false;
        loadedTemporalAssociations.reserve(static_cast<std::size_t>(temporalCount));
        for (std::uint64_t i = 0; i < temporalCount; ++i) {
            TemporalAssociationTrace association;
            std::uint32_t responseSize{}, frameCount{};
            if (!readPod(payload, offset, association.id) || !readPod(payload, offset, responseSize) ||
                responseSize == 0 || responseSize > 8192 || offset > payload.size() || payload.size() - offset < responseSize) return false;
            association.response.assign(reinterpret_cast<const char*>(payload.data() + offset), responseSize);
            offset += responseSize;
            if (!readPod(payload, offset, association.repetitions) ||
                !readPod(payload, offset, association.lastReinforcedMs) ||
                !readPod(payload, offset, frameCount) || frameCount == 0 || frameCount > 9 ||
                !std::isfinite(association.lastReinforcedMs)) return false;
            association.frames.resize(frameCount);
            std::size_t totalFeatures = 0;
            for (auto& frame : association.frames) {
                std::uint32_t featureCount{};
                if (!readPod(payload, offset, featureCount) || featureCount > 512) return false;
                totalFeatures += featureCount;
                if (totalFeatures > 2048) return false;
                frame.resize(featureCount);
                for (auto& id : frame) if (!readPod(payload, offset, id) || id >= neuronCount) return false;
                if (!std::is_sorted(frame.begin(), frame.end()) ||
                    std::adjacent_find(frame.begin(), frame.end()) != frame.end()) return false;
            }
            if (totalFeatures == 0) return false;
            loadedNextTemporalAssociationId = std::max(loadedNextTemporalAssociationId, association.id + 1);
            loadedTemporalAssociations.push_back(std::move(association));
        }
    }
    std::vector<TemporalMemoryTrace> loadedTemporalMemories;
    std::uint64_t loadedNextTemporalMemoryId = 1;
    if (version >= 6) {
        std::uint64_t temporalMemoryCount{};
        if (!readPod(payload, offset, temporalMemoryCount) || temporalMemoryCount > kMaxNeurons) return false;
        loadedTemporalMemories.reserve(static_cast<std::size_t>(temporalMemoryCount));
        for (std::uint64_t i = 0; i < temporalMemoryCount; ++i) {
            TemporalMemoryTrace memory;
            std::uint32_t labelSize{}, frameCount{};
            if (!readPod(payload, offset, memory.id) || !readPod(payload, offset, labelSize) ||
                labelSize == 0 || labelSize > 4096 || offset > payload.size() || payload.size() - offset < labelSize) return false;
            memory.label.assign(reinterpret_cast<const char*>(payload.data() + offset), labelSize);
            offset += labelSize;
            if (!readPod(payload, offset, memory.repetitions) || !readPod(payload, offset, memory.strength) ||
                !readPod(payload, offset, memory.lastReinforcedMs) || !readPod(payload, offset, frameCount) ||
                frameCount == 0 || frameCount > 9 || !std::isfinite(memory.strength) ||
                !std::isfinite(memory.lastReinforcedMs)) return false;
            memory.frames.resize(frameCount);
            std::size_t totalFeatures = 0;
            for (auto& frame : memory.frames) {
                std::uint32_t featureCount{};
                if (!readPod(payload, offset, featureCount) || featureCount > 512) return false;
                totalFeatures += featureCount;
                if (totalFeatures > 2048) return false;
                frame.resize(featureCount);
                for (auto& id : frame) if (!readPod(payload, offset, id) || id >= neuronCount) return false;
                if (!std::is_sorted(frame.begin(), frame.end()) ||
                    std::adjacent_find(frame.begin(), frame.end()) != frame.end()) return false;
            }
            if (totalFeatures == 0 || memory.strength < 0.0F || memory.strength > 8.0F) return false;
            loadedNextTemporalMemoryId = std::max(loadedNextTemporalMemoryId, memory.id + 1);
            loadedTemporalMemories.push_back(std::move(memory));
        }
    }
    if (offset != payload.size()) return false;
    neurons_ = std::move(loadedNeurons);
    synapses_ = std::move(loadedSynapses);
    rebuildSynapseIndex();
    memories_ = std::move(loadedMemories);
    nextMemoryId_ = loadedNextMemoryId;
    associations_ = std::move(loadedAssociations);
    nextAssociationId_ = loadedNextAssociationId;
    temporalAssociations_ = std::move(loadedTemporalAssociations);
    nextTemporalAssociationId_ = loadedNextTemporalAssociationId;
    temporalMemories_ = std::move(loadedTemporalMemories);
    nextTemporalMemoryId_ = loadedNextTemporalMemoryId;
    currents_.assign(neurons_.size(), 0.0F);
    pendingInputs_.clear();
    recentSpikeNeurons_.clear();
    lastNeurogenesisSpike_ = spikes - (spikes % 256U);
    simulationTimeMs_ = timeMs;
    totalSpikes_ = spikes;
    plasticityEnabled_ = plasticity != 0;
    return true;
}
}
