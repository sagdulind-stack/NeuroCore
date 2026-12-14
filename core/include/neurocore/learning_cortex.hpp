#pragma once
#include <array>
#include <cstdint>
#include <filesystem>
#include <string>
#include <vector>

namespace neurocore {

// All labels are supplied by the user. No built-in alphabet, phoneme inventory,
// vocabulary, pretrained recognizer or language model is included.
struct AcousticPattern {
    std::array<float, 24> spectrum{};
    float pitchHz{};
    float pitchConfidence{};
    float onset{};
};
struct LearnedSound {
    std::uint64_t id{};
    std::string userLabel;       // e.g. user-entered "А" or "ма"
    std::string writtenForm;     // user-entered grapheme/word
    AcousticPattern prototype{};
    std::vector<AcousticPattern> temporalPrototype;
    std::uint32_t repetitions{1};
};
struct SoundMatch { std::uint64_t id{}; float confidence{}; std::string userLabel; std::string writtenForm; };
struct PhraseTrace {
    std::uint64_t id{};
    std::vector<std::uint64_t> soundIds;
    std::string userMeaning;     // optional user-provided meaning/correction
    std::uint32_t repetitions{1};
};
struct PhraseMatch { std::uint64_t id{}; float confidence{}; std::string userMeaning; };
struct VisualPrototype {
    std::uint64_t id{};
    std::string userLabel;
    std::vector<float> descriptor;
    std::uint32_t repetitions{1};
};
struct VisualMatch { std::uint64_t id{}; float confidence{}; std::string userLabel; };
struct VisualSequenceTrace { std::uint64_t id{}; std::vector<std::vector<float>> frames; std::uint32_t repetitions{1}; };
struct VisualSequenceMatch { std::uint64_t id{}; float confidence{}; };
struct CrossModalTrace { std::uint64_t id{}; std::uint64_t visualId{}; std::vector<std::uint64_t> soundIds; std::uint32_t repetitions{1}; };
struct CrossModalMatch { std::uint64_t id{}; float confidence{}; std::vector<std::uint64_t> soundIds; };
struct DialogueTurn { std::uint64_t id{}; std::uint64_t previousTurnId{}; std::vector<std::uint64_t> recognizedSoundIds; std::string userText; std::string learnedResponse; std::uint32_t repetitions{1}; };
struct DialogueMatch { std::uint64_t id{}; float confidence{}; std::string response; };
struct VoiceProfile {
    float pitchScale{1.0F};
    float formantScale{1.0F};
    float breathiness{0.0F};
    std::uint32_t samples{0};
};

class LearningCortex {
public:
    std::uint64_t teachSound(const std::string& userLabel, const std::string& writtenForm,
                             const AcousticPattern& pattern);
    SoundMatch recognizeSound(const AcousticPattern& pattern) const;
    std::uint64_t teachSoundSequence(const std::string& userLabel, const std::string& writtenForm, const std::vector<AcousticPattern>& frames);
    SoundMatch recognizeSoundSequence(const std::vector<AcousticPattern>& frames) const;
    std::vector<std::uint64_t> composeWrittenForm(const std::string& text) const;
    std::uint64_t teachPhrase(const std::vector<std::uint64_t>& soundIds,
                              const std::string& userMeaning);
    PhraseMatch recognizePhrase(const std::vector<std::uint64_t>& soundIds) const;
    std::uint64_t teachVisual(const std::string& userLabel, const std::vector<float>& descriptor);
    VisualMatch recognizeVisual(const std::vector<float>& descriptor) const;
    std::uint64_t teachVisualSequence(const std::vector<std::vector<float>>& frames);
    VisualSequenceMatch recognizeVisualSequence(const std::vector<std::vector<float>>& frames) const;
    std::uint64_t teachCrossModalAssociation(std::uint64_t visualId, const std::vector<std::uint64_t>& soundIds);
    CrossModalMatch recallCrossModalAssociation(std::uint64_t visualId, const std::vector<std::uint64_t>& soundIds) const;
    std::uint64_t teachDialogueTurn(std::uint64_t previousTurnId, const std::vector<std::uint64_t>& soundIds, const std::string& userText, const std::string& response);
    DialogueMatch recallDialogueTurn(std::uint64_t previousTurnId, const std::vector<std::uint64_t>& soundIds) const;
    DialogueMatch recallDialogueText(std::uint64_t previousTurnId, const std::string& userText) const;
    const std::vector<DialogueTurn>& dialogueTurns() const noexcept { return dialogueTurns_; }
    void teachVoiceSample(float measuredPitchHz, float targetPitchHz,
                          float measuredSpectralTilt, float targetSpectralTilt);
    VoiceProfile voiceProfile() const noexcept { return voice_; }
    const std::vector<LearnedSound>& sounds() const noexcept { return sounds_; }
    const LearnedSound* findSound(std::uint64_t id) const noexcept;
    const std::vector<PhraseTrace>& phrases() const noexcept { return phrases_; }
    const std::vector<VisualPrototype>& visuals() const noexcept { return visuals_; }
    const std::vector<VisualSequenceTrace>& visualSequences() const noexcept { return visualSequences_; }
    const std::vector<CrossModalTrace>& crossModalTraces() const noexcept { return crossModalTraces_; }
    bool save(const std::filesystem::path& file) const;
    bool load(const std::filesystem::path& file);
private:
    static float acousticSimilarity(const AcousticPattern&, const AcousticPattern&) noexcept;
    static float vectorSimilarity(const std::vector<float>&, const std::vector<float>&) noexcept;
    std::vector<LearnedSound> sounds_;
    std::vector<PhraseTrace> phrases_;
    std::vector<VisualPrototype> visuals_;
    std::vector<VisualSequenceTrace> visualSequences_;
    std::vector<CrossModalTrace> crossModalTraces_;
    std::vector<DialogueTurn> dialogueTurns_;
    VoiceProfile voice_{};
    std::uint64_t nextId_{1};
};

} // namespace neurocore
