#include <jni.h>
#include "neurocore/auditory_encoder.hpp"
#include "neurocore/brain.hpp"
#include "neurocore/voice_synth.hpp"
#include <algorithm>
#include <array>
#include <cstdint>
#include <memory>
#include <sstream>
#include <iomanip>
#include <mutex>
#include <string>
#include <vector>

namespace {
std::mutex gMutex;
std::unique_ptr<neurocore::Brain> gBrain = std::make_unique<neurocore::Brain>(512);
neurocore::AuditoryEncoder gAuditory(16000);
neurocore::VoiceSynth gVoice(16000);
constexpr std::uint64_t kSamplesPerBin = 16000ULL * 320ULL / 1000ULL;
constexpr std::uint64_t kSamplesPerWindow = kSamplesPerBin * 8ULL;
std::uint64_t gAudioSamplesProcessed = 0;
std::array<std::vector<neurocore::NeuronId>, 8> gTemporalCue;

std::string toUtf8(JNIEnv* env, jstring value) {
    if (!value) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}
std::vector<neurocore::NeuronId> toCue(JNIEnv* env, jintArray array) {
    std::vector<neurocore::NeuronId> cue;
    if (!array) return cue;
    const jsize count = env->GetArrayLength(array);
    if (count <= 0 || count > 192) return cue;
    std::vector<jint> values(static_cast<std::size_t>(count));
    env->GetIntArrayRegion(array, 0, count, values.data());
    if (env->ExceptionCheck()) { env->ExceptionClear(); return {}; }
    cue.reserve(values.size());
    for (const auto value : values) {
        if (value < 0 || value >= 192) return {};
        cue.push_back(static_cast<neurocore::NeuronId>(value));
    }
    std::sort(cue.begin(), cue.end());
    cue.erase(std::unique(cue.begin(), cue.end()), cue.end());
    return cue;
}
std::vector<neurocore::NeuronId> snapshotCue() {
    std::vector<neurocore::NeuronId> cue;
    for (const auto& bin : gTemporalCue) cue.insert(cue.end(), bin.begin(), bin.end());
    std::sort(cue.begin(), cue.end());
    cue.erase(std::unique(cue.begin(), cue.end()), cue.end());
    return cue;
}
void clearCue() {
    for (auto& bin : gTemporalCue) bin.clear();
    gAudioSamplesProcessed = 0;
}
jintArray makeIntArray(JNIEnv* env, const std::vector<neurocore::NeuronId>& values) {
    jintArray result = env->NewIntArray(static_cast<jsize>(values.size()));
    if (!result || values.empty()) return result;
    std::vector<jint> converted(values.begin(), values.end());
    env->SetIntArrayRegion(result, 0, static_cast<jsize>(converted.size()), converted.data());
    return result;
}
}

extern "C" JNIEXPORT jshortArray JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeGenerateVoice(JNIEnv* env, jobject, jint durationMs) {
    std::lock_guard<std::mutex> lock(gMutex);
    const auto pcm = gVoice.generateOpenVowel(durationMs);
    jshortArray result = env->NewShortArray(static_cast<jsize>(pcm.size()));
    if (!result || pcm.empty()) return result;
    std::vector<jshort> converted(pcm.begin(), pcm.end());
    env->SetShortArrayRegion(result, 0, static_cast<jsize>(converted.size()), converted.data());
    return result;
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeStatus(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lock(gMutex);
    const std::string status = "C++ event-driven core · neurons=" +
        std::to_string(gBrain->neurons().size()) + " · synapses=" +
        std::to_string(gBrain->synapses().size()) + " · memories=" +
        std::to_string(gBrain->memories().size()) + " · spikes=" +
        std::to_string(gBrain->totalSpikes());
    return env->NewStringUTF(status.c_str());
}
extern "C" JNIEXPORT void JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeStep(JNIEnv*, jobject, jdouble dt) {
    std::lock_guard<std::mutex> lock(gMutex);
    gBrain->step(dt);
}
extern "C" JNIEXPORT void JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeProcessAudioFrame(JNIEnv* env, jobject, jfloatArray samples, jint count) {
    if (!samples || count <= 0) return;
    const jsize safeCount = std::min<jsize>(env->GetArrayLength(samples), count);
    if (safeCount <= 0) return;
    jfloat* data = env->GetFloatArrayElements(samples, nullptr);
    if (!data) return;
    std::vector<float> transientFrame(data, data + safeCount);
    env->ReleaseFloatArrayElements(samples, data, JNI_ABORT);

    std::lock_guard<std::mutex> lock(gMutex);
    // Advance the eight 320 ms bins by actual PCM sample count, not AudioRecord
    // read-call count. Partial reads therefore cannot distort the time window.
    std::size_t offset = 0;
    while (offset < transientFrame.size()) {
        const std::uint64_t positionInWindow = gAudioSamplesProcessed % kSamplesPerWindow;
        const std::size_t binIndex = static_cast<std::size_t>(positionInWindow / kSamplesPerBin);
        const std::uint64_t positionInBin = positionInWindow % kSamplesPerBin;
        if (positionInBin == 0) gTemporalCue[binIndex].clear();

        const std::size_t remainingInBin = static_cast<std::size_t>(kSamplesPerBin - positionInBin);
        const std::size_t chunk = std::min(remainingInBin, transientFrame.size() - offset);
        const auto events = gAuditory.processFrame(transientFrame.data() + offset, chunk);
        for (const auto& event : events) {
            const auto channel = static_cast<neurocore::NeuronId>(event.channel);
            const auto temporalId = static_cast<neurocore::NeuronId>(binIndex * 24 + channel);
            // Pitch confidence and onset modulate neural input amplitude. The cue
            // signature remains the existing 192-feature format for old-memory safety.
            const float modulation = 1.0F + 0.20F * event.pitchConfidence +
                0.15F * event.onsetStrength;
            gBrain->enqueueInputSpike(temporalId,
                std::clamp(event.strength * modulation * 2.0F, 0.1F, 2.0F));
            auto& bin = gTemporalCue[binIndex];
            if (std::find(bin.begin(), bin.end(), temporalId) == bin.end()) bin.push_back(temporalId);
        }
        offset += chunk;
        gAudioSamplesProcessed += chunk;
    }
}
extern "C" JNIEXPORT jintArray JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeRecentCue(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lock(gMutex);
    return makeIntArray(env, snapshotCue());
}
extern "C" JNIEXPORT void JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeClearCue(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(gMutex);
    clearCue();
}
extern "C" JNIEXPORT jlong JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeTeachMemory(JNIEnv* env, jobject, jstring label, jintArray cueArray) {
    const auto name = toUtf8(env, label);
    const auto cue = toCue(env, cueArray);
    if (name.empty() || cue.empty()) return 0;
    std::lock_guard<std::mutex> lock(gMutex);
    const auto id = gBrain->teachMemory(name, cue);
    if (id != 0) clearCue();
    return static_cast<jlong>(id);
}
extern "C" JNIEXPORT jlong JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeFindMemory(JNIEnv* env, jobject, jintArray cueArray) {
    const auto cue = toCue(env, cueArray);
    if (cue.empty()) return 0;
    std::lock_guard<std::mutex> lock(gMutex);
    return static_cast<jlong>(gBrain->findMemory(cue));
}
extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeRecallMemory(JNIEnv* env, jobject, jintArray cueArray) {
    const auto cue = toCue(env, cueArray);
    if (cue.empty()) return env->NewStringUTF("0|0|");
    std::lock_guard<std::mutex> lock(gMutex);
    const auto match = gBrain->matchMemory(cue);
    std::ostringstream result;
    result << match.id << "|" << std::fixed << std::setprecision(3) << match.confidence << "|" << match.label;
    return env->NewStringUTF(result.str().c_str());
}
extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeMemorySummary(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lock(gMutex);
    std::string summary;
    for (const auto& memory : gBrain->memories()) {
        if (!summary.empty()) summary += "\n";
        summary += std::to_string(memory.id) + " | " + memory.label + " | repeats=" +
            std::to_string(memory.repetitions) + " | neurons=" +
            std::to_string(memory.assemblyNeurons.size());
    }
    return env->NewStringUTF(summary.c_str());
}
extern "C" JNIEXPORT jboolean JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeValidateState(JNIEnv* env, jobject, jstring path) {
    const auto filename = toUtf8(env, path);
    if (filename.empty()) return JNI_FALSE;
    std::lock_guard<std::mutex> lock(gMutex);
    neurocore::Brain candidate(24);
    return candidate.loadState(filename) ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT jboolean JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeSaveState(JNIEnv* env, jobject, jstring path) {
    const auto filename = toUtf8(env, path);
    if (filename.empty()) return JNI_FALSE;
    std::lock_guard<std::mutex> lock(gMutex);
    return gBrain->saveState(filename) ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT jboolean JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeLoadState(JNIEnv* env, jobject, jstring path) {
    const auto filename = toUtf8(env, path);
    if (filename.empty()) return JNI_FALSE;
    std::lock_guard<std::mutex> lock(gMutex);
    const bool loaded = gBrain->loadState(filename);
    if (loaded) clearCue();
    return loaded ? JNI_TRUE : JNI_FALSE;
}
