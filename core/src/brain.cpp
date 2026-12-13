#include "neurocore/brain.hpp"
#include <algorithm>
#include <cmath>
#include <stdexcept>
namespace neurocore {
Brain::Brain(std::size_t count) : neurons_(std::max<std::size_t>(count, 24)), currents_(std::max<std::size_t>(count, 24), 0.0F) {
    // Deterministic sparse starter topology: 24 sensory input neurons project
    // into a distributed association layer. No words or meanings are encoded.
    const std::size_t sensoryCount = std::min<std::size_t>(24, neurons_.size());
    if (neurons_.size() > sensoryCount) {
        const std::size_t hiddenCount = neurons_.size() - sensoryCount;
        for (std::size_t channel = 0; channel < sensoryCount; ++channel) {
            for (std::size_t branch = 0; branch < 8; ++branch) {
                const auto target = static_cast<NeuronId>(
                    sensoryCount + ((channel * 37 + branch * 53) % hiddenCount));
                connect(static_cast<NeuronId>(channel), target, 0.65F);
            }
        }
        // Sparse lateral paths let coincident activity interact over time.
        for (std::size_t i = 0; i < hiddenCount; ++i) {
            const auto source = static_cast<NeuronId>(sensoryCount + i);
            const auto target = static_cast<NeuronId>(sensoryCount + ((i * 17 + 29) % hiddenCount));
            if (source != target) connect(source, target, 0.18F);
        }
    }
}
NeuronId Brain::addNeuron(const NeuronState& initial) {
    neurons_.push_back(initial); currents_.push_back(0.0F);
    return static_cast<NeuronId>(neurons_.size() - 1);
}
void Brain::connect(NeuronId source, NeuronId target, float weight) {
    if (source >= neurons_.size() || target >= neurons_.size()) throw std::out_of_range("Invalid synapse endpoint");
    synapses_.push_back({source, target, std::clamp(weight, 0.0F, 2.0F)});
}
void Brain::injectCurrent(NeuronId id, float current) {
    if (id >= neurons_.size()) throw std::out_of_range("Unknown neuron");
    currents_[id] += current;
}
void Brain::enqueueInputSpike(NeuronId id, float amplitude) {
    if (id >= neurons_.size()) throw std::out_of_range("Unknown neuron");
    pendingInputs_.push_back({id, simulationTimeMs_ / 1000.0, amplitude});
}
void Brain::setPlasticityEnabled(bool enabled) noexcept { plasticityEnabled_ = enabled; }
void Brain::resetActivity() noexcept {
    for (auto& n : neurons_) { n.membranePotential = n.restingPotential; n.refractoryRemainingMs = 0.0; }
    std::fill(currents_.begin(), currents_.end(), 0.0F);
    pendingInputs_.clear();
}
void Brain::applyStdp(Synapse& s, bool pre, double nowMs) {
    if (!plasticityEnabled_) return;
    constexpr double tau = 20.0; constexpr float rate = 0.002F;
    if (pre) {
        if (s.lastPostSpikeMs >= 0.0) { const double dt = nowMs - s.lastPostSpikeMs; if (dt >= 0.0) s.weight += rate * static_cast<float>(std::exp(-dt / tau)); }
        s.lastPreSpikeMs = nowMs;
    } else {
        if (s.lastPreSpikeMs >= 0.0) { const double dt = nowMs - s.lastPreSpikeMs; if (dt >= 0.0) s.weight -= rate * static_cast<float>(std::exp(-dt / tau)); }
        s.lastPostSpikeMs = nowMs;
    }
    s.weight = std::clamp(s.weight, 0.0F, 2.0F);
}
void Brain::propagateSpike(NeuronId source) {
    for (auto& s : synapses_) if (s.source == source) {
        applyStdp(s, true, simulationTimeMs_);
        neurons_[s.target].membranePotential += static_cast<double>(s.weight) * 5.0;
    }
    for (auto& s : synapses_) if (s.target == source) applyStdp(s, false, simulationTimeMs_);
}
void Brain::step(double seconds) {
    if (!std::isfinite(seconds) || seconds <= 0.0) return;
    const double dt = std::clamp(seconds * 1000.0, 0.01, 50.0);
    simulationTimeMs_ += dt;
    for (const auto& event : pendingInputs_) if (event.neuron < neurons_.size())
        neurons_[event.neuron].membranePotential += 8.0 * event.amplitude;
    pendingInputs_.clear();
    for (std::size_t i = 0; i < neurons_.size(); ++i) {
        auto& n = neurons_[i];
        if (n.refractoryRemainingMs > 0.0) {
            n.refractoryRemainingMs = std::max(0.0, n.refractoryRemainingMs - dt);
            n.membranePotential = n.restingPotential; currents_[i] = 0.0F; continue;
        }
        const double decay = std::exp(-dt / std::max(0.1, n.membraneTauMs));
        n.membranePotential = n.restingPotential +
            (n.membranePotential - n.restingPotential) * decay +
            static_cast<double>(currents_[i]) * dt * 0.05;
        currents_[i] = 0.0F;
        if (n.membranePotential >= n.threshold) {
            n.membranePotential = n.restingPotential; n.refractoryRemainingMs = 2.0;
            ++n.spikeCount; ++totalSpikes_; propagateSpike(static_cast<NeuronId>(i));
        }
    }
}
}
