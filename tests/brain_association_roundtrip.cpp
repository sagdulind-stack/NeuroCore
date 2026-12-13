#include "neurocore/brain.hpp"

#include <cassert>
#include <cstdio>
#include <filesystem>
#include <string>
#include <vector>

int main() {
    const auto path = (std::filesystem::temp_directory_path() / "neurocore-association-v4-test.ncr").string();
    std::remove(path.c_str());

    neurocore::Brain brain(256);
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
    const std::vector<neurocore::NeuronId> otherCue{101, 112, 124, 137, 149};
    const auto secondId = brain.teachAssociation("Это другой ответ.", otherCue);
    assert(secondId != 0 && secondId != firstId);
    assert(brain.associations().size() == 2);

    assert(brain.saveState(path));

    neurocore::Brain restored(24);
    assert(restored.loadState(path));
    assert(restored.associations().size() == 2);

    const auto restoredFirst = restored.matchAssociation(correctedCue);
    assert(restoredFirst.id == firstId);
    assert(restoredFirst.response == "Здравствуйте! Чем помочь?");

    const auto restoredSecond = restored.matchAssociation(otherCue);
    assert(restoredSecond.id == secondId);
    assert(restoredSecond.response == "Это другой ответ.");

    std::remove(path.c_str());
    return 0;
}
