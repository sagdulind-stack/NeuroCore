#include "neurocore/brain.hpp"

#include <cassert>
#include <cstdio>
#include <filesystem>
#include <fstream>
#include <cstdint>
#include <cstring>
#include <iterator>
#include <type_traits>
#include <string>
#include <vector>


namespace {
template <typename T>
void appendPod(std::vector<std::uint8_t>& out, const T& value) {
    static_assert(std::is_trivially_copyable_v<T>);
    const auto* bytes = reinterpret_cast<const std::uint8_t*>(&value);
    out.insert(out.end(), bytes, bytes + sizeof(T));
}
bool rewriteWithVersionAndPayload(const std::string& path, std::uint32_t version,
                                  const std::vector<std::uint8_t>& payload);
std::uint64_t checksum(const std::vector<std::uint8_t>& data) {
    std::uint64_t hash = 1469598103934665603ULL;
    for (const auto byte : data) { hash ^= byte; hash *= 1099511628211ULL; }
    return hash;
}
bool writeLegacyV1OrV2(const neurocore::Brain& brain, const std::string& path, std::uint32_t version) {
    std::vector<std::uint8_t> payload;
    const double simulationTimeMs = 0.0;
    const std::uint64_t totalSpikes = brain.totalSpikes();
    const std::uint8_t plasticity = 1;
    appendPod(payload, simulationTimeMs);
    appendPod(payload, totalSpikes);
    appendPod(payload, plasticity);
    const auto neuronCount = static_cast<std::uint64_t>(brain.neurons().size());
    appendPod(payload, neuronCount);
    for (const auto& neuron : brain.neurons()) {
        appendPod(payload, neuron.membranePotential);
        appendPod(payload, neuron.threshold);
        appendPod(payload, neuron.restingPotential);
        appendPod(payload, neuron.membraneTauMs);
        appendPod(payload, neuron.refractoryRemainingMs);
        appendPod(payload, neuron.spikeCount);
    }
    const auto synapseCount = static_cast<std::uint64_t>(brain.synapses().size());
    appendPod(payload, synapseCount);
    for (const auto& synapse : brain.synapses()) {
        appendPod(payload, synapse.source);
        appendPod(payload, synapse.target);
        appendPod(payload, synapse.weight);
        appendPod(payload, synapse.eligibility);
        appendPod(payload, synapse.lastPreSpikeMs);
        appendPod(payload, synapse.lastPostSpikeMs);
    }
    if (version >= 2) {
        const auto memoryCount = static_cast<std::uint64_t>(brain.memories().size());
        appendPod(payload, memoryCount);
        for (const auto& memory : brain.memories()) {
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
    }
    return rewriteWithVersionAndPayload(path, version, payload);
}
bool writeLegacyV3(const neurocore::Brain& brain, const std::string& path) {
    std::vector<std::uint8_t> payload;
    const double simulationTimeMs = 0.0;
    const std::uint64_t totalSpikes = brain.totalSpikes();
    const std::uint8_t plasticity = 1;
    appendPod(payload, simulationTimeMs);
    appendPod(payload, totalSpikes);
    appendPod(payload, plasticity);
    const auto neuronCount = static_cast<std::uint64_t>(brain.neurons().size());
    appendPod(payload, neuronCount);
    for (const auto& neuron : brain.neurons()) {
        appendPod(payload, neuron.membranePotential);
        appendPod(payload, neuron.threshold);
        appendPod(payload, neuron.restingPotential);
        appendPod(payload, neuron.membraneTauMs);
        appendPod(payload, neuron.refractoryRemainingMs);
        appendPod(payload, neuron.spikeCount);
    }
    const auto synapseCount = static_cast<std::uint64_t>(brain.synapses().size());
    appendPod(payload, synapseCount);
    for (const auto& synapse : brain.synapses()) {
        appendPod(payload, synapse.source);
        appendPod(payload, synapse.target);
        appendPod(payload, synapse.weight);
        appendPod(payload, synapse.eligibility);
        appendPod(payload, synapse.lastPreSpikeMs);
        appendPod(payload, synapse.lastPostSpikeMs);
        const std::uint8_t inhibitory = synapse.inhibitory ? 1 : 0;
        appendPod(payload, inhibitory);
    }
    const auto memoryCount = static_cast<std::uint64_t>(brain.memories().size());
    appendPod(payload, memoryCount);
    for (const auto& memory : brain.memories()) {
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
    const char magic[4] = {'N','C','R','1'};
    const std::uint32_t version = 3;
    const auto payloadSize = static_cast<std::uint64_t>(payload.size());
    const auto digest = checksum(payload);
    std::ofstream out(path, std::ios::binary | std::ios::trunc);
    if (!out) return false;
    out.write(magic, sizeof(magic));
    out.write(reinterpret_cast<const char*>(&version), sizeof(version));
    out.write(reinterpret_cast<const char*>(&payloadSize), sizeof(payloadSize));
    out.write(reinterpret_cast<const char*>(&digest), sizeof(digest));
    out.write(reinterpret_cast<const char*>(payload.data()), static_cast<std::streamsize>(payload.size()));
    return out.good();
}
bool rewriteWithVersionAndPayload(const std::string& path, std::uint32_t version,
                                  const std::vector<std::uint8_t>& payload) {
    const char magic[4] = {'N','C','R','1'};
    const auto payloadSize = static_cast<std::uint64_t>(payload.size());
    const auto digest = checksum(payload);
    std::ofstream output(path, std::ios::binary | std::ios::trunc);
    if (!output) return false;
    output.write(magic, sizeof(magic));
    output.write(reinterpret_cast<const char*>(&version), sizeof(version));
    output.write(reinterpret_cast<const char*>(&payloadSize), sizeof(payloadSize));
    output.write(reinterpret_cast<const char*>(&digest), sizeof(digest));
    output.write(reinterpret_cast<const char*>(payload.data()), static_cast<std::streamsize>(payload.size()));
    return output.good();
}
bool convertV4FileToV5(const std::string& path) {
    std::ifstream input(path, std::ios::binary);
    if (!input) return false;
    std::vector<std::uint8_t> bytes((std::istreambuf_iterator<char>(input)), std::istreambuf_iterator<char>());
    if (bytes.size() < 24) return false;
    std::uint64_t oldSize{};
    std::memcpy(&oldSize, bytes.data() + 8, sizeof(oldSize));
    if (oldSize != bytes.size() - 24) return false;
    std::vector<std::uint8_t> payload(bytes.begin() + 24, bytes.end());
    const std::uint64_t temporalAssociationCount = 1;
    appendPod(payload, temporalAssociationCount);
    const std::uint64_t temporalId = 11;
    const std::string temporalResponse = "Временной ответ из v5";
    const auto responseSize = static_cast<std::uint32_t>(temporalResponse.size());
    const std::uint32_t repetitions = 2;
    const double reinforcedAt = 19.0;
    const std::uint32_t frameCount = 2;
    appendPod(payload, temporalId);
    appendPod(payload, responseSize);
    payload.insert(payload.end(), temporalResponse.begin(), temporalResponse.end());
    appendPod(payload, repetitions);
    appendPod(payload, reinforcedAt);
    appendPod(payload, frameCount);
    const std::vector<std::vector<neurocore::NeuronId>> frames{{5, 23}, {47, 69}};
    for (const auto& frame : frames) {
        const auto featureCount = static_cast<std::uint32_t>(frame.size());
        appendPod(payload, featureCount);
        for (const auto id : frame) appendPod(payload, id);
    }
    return rewriteWithVersionAndPayload(path, 5, payload);
}
bool convertV3FileToV4(const std::string& path) {
    std::ifstream input(path, std::ios::binary);
    if (!input) return false;
    std::vector<std::uint8_t> bytes((std::istreambuf_iterator<char>(input)), std::istreambuf_iterator<char>());
    if (bytes.size() < 24) return false;
    std::uint64_t oldSize{};
    std::memcpy(&oldSize, bytes.data() + 8, sizeof(oldSize));
    if (oldSize != bytes.size() - 24) return false;
    std::vector<std::uint8_t> payload(bytes.begin() + 24, bytes.end());
    const std::uint64_t associationCount = 1;
    appendPod(payload, associationCount);
    const std::uint64_t associationId = 7;
    const std::string response = "Ответ из формата v4";
    const auto responseSize = static_cast<std::uint32_t>(response.size());
    const std::uint32_t repetitions = 3;
    const double reinforcedAt = 12.5;
    const std::uint32_t cueCount = 4;
    appendPod(payload, associationId);
    appendPod(payload, responseSize);
    payload.insert(payload.end(), response.begin(), response.end());
    appendPod(payload, repetitions);
    appendPod(payload, reinforcedAt);
    appendPod(payload, cueCount);
    for (const auto id : std::vector<neurocore::NeuronId>{5, 23, 47, 69}) appendPod(payload, id);
    const char magic[4] = {'N','C','R','1'};
    const std::uint32_t version = 4;
    const auto payloadSize = static_cast<std::uint64_t>(payload.size());
    const auto digest = checksum(payload);
    std::ofstream output(path, std::ios::binary | std::ios::trunc);
    if (!output) return false;
    output.write(magic, sizeof(magic));
    output.write(reinterpret_cast<const char*>(&version), sizeof(version));
    output.write(reinterpret_cast<const char*>(&payloadSize), sizeof(payloadSize));
    output.write(reinterpret_cast<const char*>(&digest), sizeof(digest));
    output.write(reinterpret_cast<const char*>(payload.data()), static_cast<std::streamsize>(payload.size()));
    return output.good();
}
} // namespace

int main() {
    const auto path = (std::filesystem::temp_directory_path() / "neurocore-association-v6-test.ncr").string();
    std::remove(path.c_str());

    neurocore::Brain brain(512);
    const std::vector<neurocore::NeuronId> cue{3, 17, 41, 58, 93};

    const auto firstId = brain.teachAssociation("Привет! Чем могу помочь?", cue);
    assert(firstId != 0);

    const auto exact = brain.matchAssociation(cue);
    assert(exact.id == firstId);
    assert(exact.confidence >= 0.999F);
    assert(exact.response == "Привет! Чем могу помочь?");

    // A similar cue corrects/reinforces the same association instead of duplicating it.
    const std::vector<neurocore::NeuronId> correctedCue{3, 17, 41, 58, 94};
    const auto correctedId = brain.teachAssociation("Здравствуйте! Чем помочь?", correctedCue);
    assert(correctedId == firstId);
    assert(brain.associations().size() == 1);
    assert(brain.associations().front().repetitions == 2);
    assert(brain.associations().front().response == "Здравствуйте! Чем помочь?");

    // A sufficiently different cue creates a separate association.
    const std::vector<neurocore::NeuronId> otherCue{101, 112, 192, 207, 224, 255};
    const auto secondId = brain.teachAssociation("Это другой ответ.", otherCue);
    assert(secondId != 0 && secondId != firstId);
    assert(brain.associations().size() == 2);

    std::vector<neurocore::NeuronId> fullCue;
    for (neurocore::NeuronId id = 0; id < 512; ++id) fullCue.push_back(id);
    const auto fullId = brain.teachAssociation("Полный сенсорный вектор.", fullCue);
    assert(fullId != 0 && brain.associations().size() == 3);

    const std::vector<std::vector<neurocore::NeuronId>> orderedFrames{
        {1, 2, 3}, {20, 21, 22}, {40, 41, 42}
    };
    const auto temporalId = brain.teachTemporalAssociation("Сначала первый звук, затем второй, затем третий.", orderedFrames);
    assert(temporalId != 0);
    const auto temporalExact = brain.matchTemporalAssociation(orderedFrames);
    assert(temporalExact.id == temporalId);
    assert(temporalExact.confidence >= 0.999F);
    const std::vector<std::vector<neurocore::NeuronId>> reversedFrames{
        {40, 41, 42}, {20, 21, 22}, {1, 2, 3}
    };
    const auto reversedMatch = brain.matchTemporalAssociation(reversedFrames);
    assert(reversedMatch.id == 0);
    const std::vector<std::vector<neurocore::NeuronId>> multimodalFrames{
        {1, 2, 3}, {20, 21, 22}, {40, 41, 42}, {256, 270, 301}
    };
    const auto multimodalId = brain.teachTemporalAssociation("Ответ, связанный со зрительным контекстом.", multimodalFrames);
    assert(multimodalId != 0 && multimodalId != temporalId);
    assert(brain.matchTemporalAssociation(multimodalFrames).id == multimodalId);
    assert(brain.matchTemporalAssociation(orderedFrames).id == temporalId);
    const std::vector<std::vector<neurocore::NeuronId>> unrelatedVisualFrames{
        {1, 2, 3}, {20, 21, 22}, {40, 41, 42}, {300, 350, 400}
    };
    assert(brain.matchTemporalAssociation(unrelatedVisualFrames).id == 0);

    const auto temporalMemoryId = brain.teachTemporalMemory("выученный слог", orderedFrames);
    assert(temporalMemoryId != 0);
    assert(brain.memories().size() == 1);
    assert(brain.matchTemporalMemory(orderedFrames).id == temporalMemoryId);
    assert(brain.matchTemporalMemory(reversedFrames).id == 0);
    const auto correctedTemporalMemoryId = brain.teachTemporalMemory("исправленный слог", orderedFrames);
    assert(correctedTemporalMemoryId == temporalMemoryId);
    assert(brain.temporalMemories().front().repetitions == 2);
    assert(brain.temporalMemories().front().label == "исправленный слог");

    assert(brain.saveState(path));

    neurocore::Brain restored(24);
    assert(restored.loadState(path));
    assert(restored.associations().size() == 3);
    assert(restored.temporalAssociations().size() == 2);
    assert(restored.temporalMemories().size() == 1);
    assert(restored.memories().size() == 1);

    const auto restoredFirst = restored.matchAssociation(correctedCue);
    assert(restoredFirst.id == firstId);
    assert(restoredFirst.response == "Здравствуйте! Чем помочь?");

    const auto restoredSecond = restored.matchAssociation(otherCue);
    assert(restoredSecond.id == secondId);
    assert(restoredSecond.response == "Это другой ответ.");
    assert(restoredSecond.confidence >= 0.999F);
    const auto restoredFull = restored.matchAssociation(fullCue);
    assert(restoredFull.id == fullId);
    assert(restoredFull.confidence >= 0.999F);
    const auto restoredTemporal = restored.matchTemporalAssociation(orderedFrames);
    assert(restoredTemporal.id == temporalId);
    assert(restoredTemporal.response == "Сначала первый звук, затем второй, затем третий.");
    assert(restored.matchTemporalAssociation(reversedFrames).id == 0);
    const auto restoredMultimodal = restored.matchTemporalAssociation(multimodalFrames);
    assert(restoredMultimodal.id == multimodalId);
    assert(restored.matchTemporalAssociation(orderedFrames).id == temporalId);
    assert(restored.matchTemporalAssociation(unrelatedVisualFrames).id == 0);
    const auto restoredTemporalMemory = restored.matchTemporalMemory(orderedFrames);
    assert(restoredTemporalMemory.id == temporalMemoryId);
    assert(restoredTemporalMemory.label == "исправленный слог");
    assert(restored.matchTemporalMemory(reversedFrames).id == 0);

    std::remove(path.c_str());

    const auto legacyPath = (std::filesystem::temp_directory_path() / "neurocore-legacy-v3-test.ncr").string();
    const auto migratedPath = (std::filesystem::temp_directory_path() / "neurocore-migrated-v4-test.ncr").string();
    neurocore::Brain editable(64);
    const auto engramId = editable.teachMemory("редактируемое воспоминание", {2, 7, 11});
    assert(engramId != 0);
    assert(editable.relabelMemory(engramId, "исправленная подпись"));
    assert(editable.matchMemory({2, 7, 11}).label == "исправленная подпись");
    const auto synapsesBeforeForget = editable.synapses().size();
    assert(editable.forgetMemory(engramId));
    assert(editable.memories().empty());
    assert(editable.synapses().size() < synapsesBeforeForget);
    assert(!editable.forgetMemory(engramId));

    std::remove(legacyPath.c_str());
    std::remove(migratedPath.c_str());

    neurocore::Brain legacySource(256);
    const std::vector<neurocore::NeuronId> oldWordCue{5, 23, 47, 69};
    const auto oldMemoryId = legacySource.teachMemory("старое слово", oldWordCue);
    assert(oldMemoryId != 0);
    const auto legacyV1Path = (std::filesystem::temp_directory_path() / "neurocore-legacy-v1-test.ncr").string();
    const auto legacyV2Path = (std::filesystem::temp_directory_path() / "neurocore-legacy-v2-test.ncr").string();
    assert(writeLegacyV1OrV2(legacySource, legacyV1Path, 1));
    assert(writeLegacyV1OrV2(legacySource, legacyV2Path, 2));
    neurocore::Brain legacyV1(24);
    assert(legacyV1.loadState(legacyV1Path));
    assert(legacyV1.memories().empty());
    neurocore::Brain legacyV2(24);
    assert(legacyV2.loadState(legacyV2Path));
    assert(legacyV2.matchMemory(oldWordCue).label == "старое слово");
    std::remove(legacyV1Path.c_str());
    std::remove(legacyV2Path.c_str());
    assert(writeLegacyV3(legacySource, legacyPath));

    neurocore::Brain migrated(24);
    assert(migrated.loadState(legacyPath));
    assert(migrated.associations().empty());
    const auto oldMemory = migrated.matchMemory(oldWordCue);
    assert(oldMemory.id == oldMemoryId);
    assert(oldMemory.label == "старое слово");

    // Saving a legacy file upgrades it to v5 without discarding old engrams.
    assert(migrated.saveState(migratedPath));
    neurocore::Brain upgraded(24);
    assert(upgraded.loadState(migratedPath));
    const auto upgradedMemory = upgraded.matchMemory(oldWordCue);
    assert(upgradedMemory.id == oldMemoryId);
    assert(upgradedMemory.label == "старое слово");

    std::remove(legacyPath.c_str());
    std::remove(migratedPath.c_str());

    const auto legacyV4Path = (std::filesystem::temp_directory_path() / "neurocore-legacy-v4-test.ncr").string();
    assert(writeLegacyV3(legacySource, legacyV4Path));
    assert(convertV3FileToV4(legacyV4Path));
    neurocore::Brain legacyV4(24);
    assert(legacyV4.loadState(legacyV4Path));
    assert(legacyV4.associations().size() == 1);
    assert(legacyV4.temporalAssociations().empty());
    const auto legacyV4Memory = legacyV4.matchMemory(oldWordCue);
    assert(legacyV4Memory.id == oldMemoryId);
    assert(legacyV4Memory.label == "старое слово");
    const auto legacyV4Response = legacyV4.matchAssociation(oldWordCue);
    assert(legacyV4Response.id == 7);
    assert(legacyV4Response.response == "Ответ из формата v4");
    const auto upgradedV4Path = (std::filesystem::temp_directory_path() / "neurocore-upgraded-v4-v5-test.ncr").string();
    assert(legacyV4.saveState(upgradedV4Path));
    neurocore::Brain upgradedV4(24);
    assert(upgradedV4.loadState(upgradedV4Path));
    assert(upgradedV4.matchAssociation(oldWordCue).response == "Ответ из формата v4");
    std::remove(upgradedV4Path.c_str());

    const auto legacyV5Path = (std::filesystem::temp_directory_path() / "neurocore-legacy-v5-test.ncr").string();
    assert(writeLegacyV3(legacySource, legacyV5Path));
    assert(convertV3FileToV4(legacyV5Path));
    assert(convertV4FileToV5(legacyV5Path));
    neurocore::Brain legacyV5(24);
    assert(legacyV5.loadState(legacyV5Path));
    assert(legacyV5.temporalAssociations().size() == 1);
    assert(legacyV5.temporalMemories().empty());
    assert(legacyV5.matchAssociation(oldWordCue).response == "Ответ из формата v4");
    const std::vector<std::vector<neurocore::NeuronId>> oldTemporalCue{{5, 23}, {47, 69}};
    assert(legacyV5.matchTemporalAssociation(oldTemporalCue).response == "Временной ответ из v5");
    const auto upgradedV5Path = (std::filesystem::temp_directory_path() / "neurocore-upgraded-v5-v6-test.ncr").string();
    assert(legacyV5.saveState(upgradedV5Path));
    neurocore::Brain upgradedV5(24);
    assert(upgradedV5.loadState(upgradedV5Path));
    assert(upgradedV5.matchAssociation(oldWordCue).response == "Ответ из формата v4");
    assert(upgradedV5.matchTemporalAssociation(oldTemporalCue).response == "Временной ответ из v5");
    std::remove(upgradedV5Path.c_str());
    std::remove(legacyV5Path.c_str());
    std::remove(legacyV4Path.c_str());
    return 0;
}
