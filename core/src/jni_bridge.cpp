#include <jni.h>
#include "neurocore/auditory_encoder.hpp"
#include "neurocore/brain.hpp"
#include "neurocore/learning_cortex.hpp"
#include "neurocore/voice_synth.hpp"
#include "neurocore/visual_encoder.hpp"
#include "neurocore/subword_segmenter.hpp"
#include <algorithm>
#include <array>
#include <cstdint>
#include <deque>
#include <cmath>
#include <chrono>
#include <memory>
#include <sstream>
#include <iomanip>
#include <mutex>
#include <string>
#include <vector>

namespace {
std::mutex gMutex;
double gAudioMsTotal=0.0,gVisualMsTotal=0.0,gStepMsTotal=0.0;
std::uint64_t gAudioCalls=0,gVisualCalls=0,gStepCalls=0;
std::unique_ptr<neurocore::Brain> gBrain = std::make_unique<neurocore::Brain>(512);
neurocore::AuditoryEncoder gAuditory(16000);
neurocore::VoiceSynth gVoice(16000);
neurocore::VisualEncoder gVisual;
std::vector<float> gCurrentVisualDescriptor;
neurocore::LearningCortex gLearning;
std::uint64_t gDialogueContextId = 0;
neurocore::SubwordSegmenter gSubwordSegmenter;
constexpr std::uint64_t kSamplesPerBin = 16000ULL * 320ULL / 1000ULL;
// Keep an utterance open for up to eight seconds; the eight temporal feature bins
// become progressively coarser after the first 2.56 seconds, without allocating
// additional sensory-neuron IDs outside the reserved 0..255 auditory range.
constexpr std::uint64_t kMaxUtteranceSamples = 16000ULL * 60ULL;
constexpr std::uint64_t kSilenceToFinalize = 16000ULL * 450ULL / 1000ULL;
float gNoiseFloorRms = 0.001F;
constexpr float kMinimumSpeechStartRms = 0.006F;
constexpr float kMinimumSpeechStopRms = 0.004F;
std::uint64_t gUtteranceSamples = 0;
std::uint64_t gSilenceSamples = 0;
std::uint32_t gSpeechStartStreak = 0;
bool gSpeechActive = false;
std::array<std::vector<neurocore::NeuronId>, 8> gUtteranceCue;
std::vector<neurocore::NeuronId> gLastUtteranceCue;
std::vector<std::int16_t> gCurrentUtterancePcm;
std::vector<std::int16_t> gPushToTalkRawPcm;
std::vector<std::int16_t> gLastUtterancePcm;
std::vector<neurocore::NeuronId> gVisualCue;
std::deque<std::vector<neurocore::NeuronId>> gRecentUtterances;
std::deque<std::vector<neurocore::AcousticPattern>> gRecentAcousticSegments;
std::vector<std::vector<neurocore::AcousticPattern>> gCurrentUtteranceSegments;
std::deque<std::vector<std::vector<neurocore::AcousticPattern>>> gRecentUtteranceSegments;
std::uint64_t gUtteranceRevision = 0;
bool gPushToTalkCapture = false;
std::int64_t gLastVisualObservationMs = 0;
std::uint64_t gVisualFrameRevision = 0;
std::uint64_t gLastObservedVisualFrameRevision = 0;
std::uint64_t gCurrentVisualMemoryId = 0;
std::uint64_t gCurrentVisualSequenceId = 0;
float gCurrentVisualSequenceConfidence = 0.0F;
std::uint32_t gVisualSequenceObservationCount = 0;
std::deque<std::vector<float>> gRecentVisualFrames;
std::vector<neurocore::AcousticPattern> toAcousticSequence(const neurocore::AcousticSegment& segment);
neurocore::AcousticPattern acousticPattern(const std::vector<neurocore::NeuronId>& cue);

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
    if (count <= 0 || count > 512) return cue;
    std::vector<jint> values(static_cast<std::size_t>(count));
    env->GetIntArrayRegion(array, 0, count, values.data());
    if (env->ExceptionCheck()) { env->ExceptionClear(); return {}; }
    cue.reserve(values.size());
    for (const auto value : values) {
        if (value < 0 || value >= 512) return {};
        cue.push_back(static_cast<neurocore::NeuronId>(value));
    }
    std::sort(cue.begin(), cue.end());
    cue.erase(std::unique(cue.begin(), cue.end()), cue.end());
    return cue;
}

std::vector<neurocore::NeuronId> textToImpulseCue(const std::string& text) {
    std::vector<neurocore::NeuronId> cue;
    if (text.empty()) return cue;
    std::vector<std::uint8_t> outputMask(gBrain->neurons().size(), 0);
    for (const auto& association : gBrain->associations())
        if (association.hasOutputNeuron && association.outputNeuron < outputMask.size())
            outputMask[association.outputNeuron] = 1;
    const std::size_t safeLength = std::min<std::size_t>(text.size(), 576);
    constexpr std::size_t bytesPerFrame = 64;
    for (std::size_t start = 0; start < safeLength; start += bytesPerFrame) {
        const std::size_t end = std::min(safeLength, start + bytesPerFrame);
        gBrain->resetActivity();
        std::vector<std::uint64_t> before;
        before.reserve(gBrain->neurons().size());
        for (const auto& neuron : gBrain->neurons()) before.push_back(neuron.spikeCount);
        std::vector<neurocore::NeuronId> active;
        for (int pass = 0; pass < 3; ++pass) {
            for (std::size_t i = start; i < end; ++i) {
                const auto value = static_cast<unsigned char>(text[i]);
                const auto position = static_cast<std::uint32_t>(i);
                const auto directChannel = static_cast<neurocore::NeuronId>(value);
                const auto sequenceChannel = static_cast<neurocore::NeuronId>(
                    (static_cast<std::uint32_t>(value) + position * 37U) & 255U);
                gBrain->enqueueInputSpike(directChannel, 2.0F);
                gBrain->enqueueInputSpike(sequenceChannel, 2.0F);
                if (pass == 0) {
                    active.push_back(directChannel);
                    active.push_back(sequenceChannel);
                }
            }
            gBrain->step(0.001);
            gBrain->step(0.001);
            gBrain->step(0.001);
        }
        const auto& neurons = gBrain->neurons();
        std::size_t hiddenAdded = 0;
        for (std::size_t i = 256; i < neurons.size() && hiddenAdded < 96; ++i) {
            const bool isOutput = i < outputMask.size() && outputMask[i] != 0;
            const std::uint64_t previousSpikes = i < before.size() ? before[i] : 0;
            if (!isOutput && neurons[i].spikeCount > previousSpikes) {
                active.push_back(static_cast<neurocore::NeuronId>(i));
                ++hiddenAdded;
            }
        }
        cue.insert(cue.end(), active.begin(), active.end());
    }
    std::sort(cue.begin(), cue.end());
    cue.erase(std::unique(cue.begin(), cue.end()), cue.end());
    if (cue.size() > 512) cue.resize(512);
    return cue;
}


// UTF-8 output filter: preserve complete Unicode code points when advancing context.
std::vector<std::string> utf8Units(const std::string& value) {
    std::vector<std::string> units;
    for (std::size_t i = 0; i < value.size();) {
        const unsigned char lead = static_cast<unsigned char>(value[i]);
        std::size_t width = lead < 0x80 ? 1 : (lead & 0xE0) == 0xC0 ? 2 : (lead & 0xF0) == 0xE0 ? 3 : (lead & 0xF8) == 0xF0 ? 4 : 1;
        if (i + width > value.size()) width = 1;
        bool valid = true;
        for (std::size_t j = 1; valid && j < width; ++j) valid = (static_cast<unsigned char>(value[i+j]) & 0xC0) == 0x80;
        if (!valid) width = 1;
        units.emplace_back(value.substr(i, width)); i += width;
    }
    return units;
}
std::string tailContext(const std::string& text, std::size_t maxUnits = 192) {
    const auto units = utf8Units(text); const std::size_t begin = units.size() > maxUnits ? units.size()-maxUnits : 0;
    std::string tail; for (std::size_t i=begin;i<units.size();++i) tail += units[i]; return tail;
}
std::vector<std::vector<neurocore::NeuronId>> toTemporalFrames(
    const std::vector<neurocore::NeuronId>& cue) {
    std::vector<std::vector<neurocore::NeuronId>> frames(9);
    for (const auto id : cue) {
        std::size_t bin = 0;
        if (id < 192) bin = id / 24;
        else if (id < 224) bin = ((id - 192) / 8) * 2;
        else if (id < 256) bin = (id - 224) / 4;
        else if (id < 512) bin = 8;
        else continue;
        frames[std::min<std::size_t>(8, bin)].push_back(id);
    }
    for (auto& frame : frames) {
        std::sort(frame.begin(), frame.end());
        frame.erase(std::unique(frame.begin(), frame.end()), frame.end());
    }
    while (!frames.empty() && frames.back().empty()) frames.pop_back();
    return frames;
}

std::vector<neurocore::NeuronId> snapshotCue() {
    std::vector<neurocore::NeuronId> cue;
    if (gSpeechActive) {
        for (const auto& bin : gUtteranceCue)
            cue.insert(cue.end(), bin.begin(), bin.end());
    } else {
        cue = gLastUtteranceCue;
    }
    cue.insert(cue.end(), gVisualCue.begin(), gVisualCue.end());
    std::sort(cue.begin(), cue.end());
    cue.erase(std::unique(cue.begin(), cue.end()), cue.end());
    return cue;
}
void clearCue() {
    for (auto& bin : gUtteranceCue) bin.clear();
    gLastUtteranceCue.clear();
    gVisualCue.clear();
    gRecentUtterances.clear();
    gRecentAcousticSegments.clear();
    gCurrentUtteranceSegments.clear();
    gRecentUtteranceSegments.clear();
    gSubwordSegmenter.reset();
    gUtteranceSamples = 0;
    gSilenceSamples = 0;
    gSpeechStartStreak = 0;
    gSpeechActive = false;
    gNoiseFloorRms = 0.001F;
    gAuditory.reset();
}
jintArray makeIntArray(JNIEnv* env, const std::vector<neurocore::NeuronId>& values) {
    jintArray result = env->NewIntArray(static_cast<jsize>(values.size()));
    if (!result || values.empty()) return result;
    std::vector<jint> converted(values.begin(), values.end());
    env->SetIntArrayRegion(result, 0, static_cast<jsize>(converted.size()), converted.data());
    return result;
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeTeachTextAssociation(
    JNIEnv* env, jobject, jstring inputValue, jstring responseValue, jstring statePathValue) {
    const auto input = toUtf8(env, inputValue);
    const auto response = toUtf8(env, responseValue);
    const auto statePath = toUtf8(env, statePathValue);
    if (input.empty() || response.empty() || statePath.empty() ||
        input.size() > 4096 || response.size() > 8192) return 0;
    std::lock_guard<std::mutex> lock(gMutex);
    const auto cue = textToImpulseCue(input);
    if (cue.empty()) return 0;
    const auto id = gBrain->teachAssociation(response, cue);
    if (id == 0 || !gBrain->saveState(statePath)) return 0;
    return static_cast<jlong>(id);
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeRecallTextAssociation(
    JNIEnv* env, jobject, jstring inputValue) {
    const auto input = toUtf8(env, inputValue);
    if (input.empty() || input.size() > 4096) return env->NewStringUTF("0|0|");
    std::lock_guard<std::mutex> lock(gMutex);
    const auto cue = textToImpulseCue(input);
    if (cue.empty()) return env->NewStringUTF("0|0|");
    const auto match = gBrain->matchAssociation(cue);
    std::ostringstream result;
    result << match.id << "|" << std::fixed << std::setprecision(3)
           << match.confidence << "|" << match.response;
    const auto encoded = result.str();
    return env->NewStringUTF(encoded.c_str());
}

extern "C" JNIEXPORT jint JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeTeachTextSequence(JNIEnv* env, jobject, jstring promptValue, jstring textValue, jstring statePathValue) {
    const auto prompt=toUtf8(env,promptValue), text=toUtf8(env,textValue);
    if(prompt.empty()||text.empty()||prompt.size()>4096||text.size()>8192)return 0;
    const auto units=utf8Units(text); if(units.empty()||units.size()>2048)return 0;
    std::lock_guard<std::mutex> lock(gMutex); std::string history=prompt; jint learned=0;
    for(const auto& unit:units){const auto cue=textToImpulseCue(tailContext(history));
        if(cue.empty()||gBrain->teachAssociation(unit,cue)==0)break;
        history+=unit; ++learned;
    }
    // The caller commits both brain and cortex through BrainStateStore.
    return learned;
}
extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeGenerateText(JNIEnv* env, jobject, jstring promptValue, jint maxCharacters) {
    const auto prompt=toUtf8(env,promptValue); if(prompt.empty()||prompt.size()>4096)return env->NewStringUTF("");
    const jint limit=std::clamp(maxCharacters,1,2000); std::lock_guard<std::mutex> lock(gMutex);
    std::string history=prompt, output;
    std::size_t wordCount=0;
    bool insideWord=false;
    for(jint i=0;i<limit && wordCount<2000;++i){
        std::vector<std::uint64_t> outputBefore(gBrain->neurons().size(), 0);
        for(const auto& association : gBrain->associations())
            if(association.hasOutputNeuron && association.outputNeuron < outputBefore.size())
                outputBefore[association.outputNeuron] = gBrain->neurons()[association.outputNeuron].spikeCount;
        const auto cue=textToImpulseCue(tailContext(history));
        if(cue.empty())break;

        const neurocore::AssociationTrace* best=nullptr;
        std::uint64_t bestSpikeDelta=0;
        double bestScore=0.0;
        std::uint32_t bestRepetitions=0;
        const auto& neurons=gBrain->neurons();
        for(const auto& association : gBrain->associations()){
            if(!association.hasOutputNeuron || association.outputNeuron>=outputBefore.size() ||
               association.outputNeuron>=neurons.size()) continue;
            const auto current=neurons[association.outputNeuron].spikeCount;
            const auto delta=current>=outputBefore[association.outputNeuron]
                ? current-outputBefore[association.outputNeuron] : 0;
            if(delta==0 || association.cueNeurons.empty()) continue;

            // Require both an actual output-neuron spike and a sufficiently close
            // sensory context. This prevents a weakly related association from
            // winning merely because its output neuron received one propagated spike.
            std::size_t common=0, left=0, right=0;
            while(left<cue.size() && right<association.cueNeurons.size()){
                if(cue[left]==association.cueNeurons[right]){++common;++left;++right;}
                else if(cue[left]<association.cueNeurons[right])++left;
                else ++right;
            }
            const std::size_t unionCount=cue.size()+association.cueNeurons.size()-common;
            const double similarity=unionCount
                ? static_cast<double>(common)/static_cast<double>(unionCount) : 0.0;
            if(similarity<0.50) continue;
            const double score=similarity*(1.0+0.05*std::log1p(static_cast<double>(association.repetitions)));
            if(score>bestScore || (std::abs(score-bestScore)<1e-9 && delta>bestSpikeDelta) ||
               (std::abs(score-bestScore)<1e-9 && delta==bestSpikeDelta && association.repetitions>bestRepetitions)){
                best=&association;
                bestScore=score;
                bestSpikeDelta=delta;
                bestRepetitions=association.repetitions;
            }
        }
        if(!best || bestSpikeDelta==0 || best->response.empty())break;
        const auto units=utf8Units(best->response);
        if(units.size()!=1)break;
        output+=units.front();
        history+=units.front();
        const auto& symbol=units.front();
        const bool whitespace=symbol==" "||symbol=="\n"||symbol=="\r"||symbol=="\t";
        if(whitespace) insideWord=false;
        else if(!insideWord){++wordCount;insideWord=true;}
    }
    return env->NewStringUTF(output.c_str());
}
extern "C" JNIEXPORT jshortArray JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeGenerateVoice(JNIEnv* env, jobject, jint durationMs) {
    std::lock_guard<std::mutex> lock(gMutex);
    const auto profile = gLearning.voiceProfile();
    const auto pcm = gVoice.generateOpenVowel(durationMs, profile.pitchScale, profile.formantScale, profile.breathiness);
    jshortArray result = env->NewShortArray(static_cast<jsize>(pcm.size()));
    if (!result || pcm.empty()) return result;
    std::vector<jshort> converted(pcm.begin(), pcm.end());
    env->SetShortArrayRegion(result, 0, static_cast<jsize>(converted.size()), converted.data());
    return result;
}

extern "C" JNIEXPORT jshortArray JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeGenerateRecentSegment(JNIEnv* env,jobject){
 std::lock_guard<std::mutex> lock(gMutex);
 if(gRecentAcousticSegments.empty())return env->NewShortArray(0);
 const auto match=gLearning.recognizeSoundSequence(gRecentAcousticSegments.back());
 const auto* sound=gLearning.findSound(match.id);if(!sound)return env->NewShortArray(0);
 const auto profile=gLearning.voiceProfile();
 const std::vector<neurocore::AcousticPattern> fallback{sound->prototype};
 const auto& learnedFrames=sound->temporalPrototype.empty()?fallback:sound->temporalPrototype;
 const auto pcm=gVoice.generateLearnedSequence(learnedFrames,learnedFrames.size()==1?120:20,profile.pitchScale);
 jshortArray result=env->NewShortArray(static_cast<jsize>(pcm.size()));
 if(result&&!pcm.empty())env->SetShortArrayRegion(result,0,static_cast<jsize>(pcm.size()),reinterpret_cast<const jshort*>(pcm.data()));
 return result;
}
extern "C" JNIEXPORT jshortArray JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeGenerateRecentPhrase(JNIEnv* env,jobject){
 std::lock_guard<std::mutex> lock(gMutex);std::vector<std::int16_t> output;
 const auto profile=gLearning.voiceProfile();
 if(gRecentUtteranceSegments.empty())return env->NewShortArray(0);
 const auto& utterance=gRecentUtteranceSegments.back();
 for(const auto& sequence:utterance){
   const auto match=gLearning.recognizeSoundSequence(sequence);
   const auto* sound=gLearning.findSound(match.id);if(!sound)return env->NewShortArray(0);
   const std::vector<neurocore::AcousticPattern> fallback{sound->prototype};
   const auto& learnedFrames=sound->temporalPrototype.empty()?fallback:sound->temporalPrototype;
   auto unit=gVoice.generateLearnedSequence(learnedFrames,learnedFrames.size()==1?120:20,profile.pitchScale);
   output.insert(output.end(),unit.begin(),unit.end());
   output.insert(output.end(),static_cast<std::size_t>(16000*35/1000),0);
  }
 output.insert(output.end(),static_cast<std::size_t>(16000*80/1000),0);
 if(output.empty()||output.size()>16000U*8U)return env->NewShortArray(0);
 jshortArray result=env->NewShortArray(static_cast<jsize>(output.size()));
 if(result)env->SetShortArrayRegion(result,0,static_cast<jsize>(output.size()),reinterpret_cast<const jshort*>(output.data()));
 return result;
}
extern "C" JNIEXPORT jshortArray JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeGenerateWrittenForm(JNIEnv* env,jobject,jstring textValue){
 const auto text=toUtf8(env,textValue);
 if(text.empty()||text.size()>256)return env->NewShortArray(0);
 std::lock_guard<std::mutex> lock(gMutex);
 const auto soundIds=gLearning.composeWrittenForm(text);
 if(soundIds.empty())return env->NewShortArray(0);
 std::vector<std::int16_t> output;
 const auto profile=gLearning.voiceProfile();
 for(std::size_t i=0;i<soundIds.size();++i){
  const auto* sound=gLearning.findSound(soundIds[i]);if(!sound)return env->NewShortArray(0);
  const std::vector<neurocore::AcousticPattern> fallback{sound->prototype};
  const auto& frames=sound->temporalPrototype.empty()?fallback:sound->temporalPrototype;
  auto unit=gVoice.generateLearnedSequence(frames,frames.size()==1?120:20,profile.pitchScale);
  if(unit.empty()||output.size()+unit.size()+16000U*35U/1000U>16000U*8U)return env->NewShortArray(0);
  output.insert(output.end(),unit.begin(),unit.end());
  if(i+1<soundIds.size())output.insert(output.end(),16000U*35U/1000U,0);
 }
 jshortArray result=env->NewShortArray(static_cast<jsize>(output.size()));
 if(result&&!output.empty())env->SetShortArrayRegion(result,0,static_cast<jsize>(output.size()),reinterpret_cast<const jshort*>(output.data()));
 return result;
}
extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeStatus(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lock(gMutex);
    const std::string status = "C++ event-driven core · neurons=" +
        std::to_string(gBrain->neurons().size()) + " · synapses=" +
        std::to_string(gBrain->synapses().size()) + " · memories=" +
        std::to_string(gBrain->memories().size()) + " · associations=" +
        std::to_string(gBrain->associations().size()) + " · temporal=" +
        std::to_string(gBrain->temporalAssociations().size()) + " · temporalMemories=" +
        std::to_string(gBrain->temporalMemories().size()) + " · spikes=" +
        std::to_string(gBrain->totalSpikes()) + " · growthCaps=4096 neurons/65536 synapses";
    return env->NewStringUTF(status.c_str());
}
extern "C" JNIEXPORT jfloatArray JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeGraphSnapshot(JNIEnv* env,jobject){
 std::lock_guard<std::mutex> lock(gMutex);
 const auto& neurons=gBrain->neurons();const auto& synapses=gBrain->synapses();
 const std::size_t n=std::min<std::size_t>(neurons.size(),2048);
 const std::size_t e=std::min<std::size_t>(synapses.size(),4096);
 std::vector<jfloat> values;values.reserve(2+n*2+e*3);
 values.push_back(static_cast<float>(n));values.push_back(static_cast<float>(e));
 std::uint64_t maxSpikes=1;for(std::size_t i=0;i<n;i++)maxSpikes=std::max(maxSpikes,neurons[i].spikeCount);
 for(std::size_t i=0;i<n;i++)values.push_back(static_cast<float>(std::clamp((neurons[i].membranePotential+90.0)/50.0,0.0,1.0)));
 for(std::size_t i=0;i<n;i++)values.push_back(static_cast<float>(neurons[i].spikeCount)/static_cast<float>(maxSpikes));
 for(std::size_t i=0;i<e;i++){values.push_back(static_cast<float>(synapses[i].source));values.push_back(static_cast<float>(synapses[i].target));values.push_back(synapses[i].inhibitory?-std::abs(synapses[i].weight):synapses[i].weight);}
 jfloatArray result=env->NewFloatArray(static_cast<jsize>(values.size()));
 if(result&&!values.empty())env->SetFloatArrayRegion(result,0,static_cast<jsize>(values.size()),values.data());
 return result;
}
extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeTimingSnapshot(JNIEnv* env,jobject){
 std::lock_guard<std::mutex> lock(gMutex);std::ostringstream out;
 out<<std::fixed<<std::setprecision(3)
    <<"native step avg="<<(gStepCalls?gStepMsTotal/gStepCalls:0.0)<<"ms ("<<gStepCalls<<")"
    <<" · audio avg="<<(gAudioCalls?gAudioMsTotal/gAudioCalls:0.0)<<"ms ("<<gAudioCalls<<")"
    <<" · vision avg="<<(gVisualCalls?gVisualMsTotal/gVisualCalls:0.0)<<"ms ("<<gVisualCalls<<")";
 return env->NewStringUTF(out.str().c_str());
}
extern "C" JNIEXPORT void JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeStep(JNIEnv*, jobject, jdouble dt) {
    const auto started=std::chrono::steady_clock::now();
    std::lock_guard<std::mutex> lock(gMutex);
    gBrain->step(dt);
    gStepMsTotal+=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-started).count();
    ++gStepCalls;
}
extern "C" JNIEXPORT void JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeSetPushToTalkCapture(JNIEnv*, jobject, jboolean enabled) {
    std::lock_guard<std::mutex> lock(gMutex);
    const bool wasCapturing = gPushToTalkCapture;
    gPushToTalkCapture = enabled == JNI_TRUE;

    if (!wasCapturing && gPushToTalkCapture) {
        // Start a fresh clip. Retain the raw microphone frames only while
        // the user physically holds the training button (maximum 8 seconds).
        gPushToTalkRawPcm.clear();
        gCurrentUtterancePcm.clear();
        gCurrentUtteranceSegments.clear();
        for (auto& bin : gUtteranceCue) bin.clear();
        gSpeechActive = false;
        gUtteranceSamples = 0;
        gSilenceSamples = 0;
        gSpeechStartStreak = 0;
        gSubwordSegmenter.reset();
        return;
    }
    if (!wasCapturing || gPushToTalkCapture) return;

    // Release always creates a reviewable clip, even if the VAD did not
    // detect speech. The recognition field can then show "not recognized".
    gLastUtterancePcm = !gPushToTalkRawPcm.empty()
        ? gPushToTalkRawPcm : gCurrentUtterancePcm;
    gPushToTalkRawPcm.clear();
    gPushToTalkRawPcm.shrink_to_fit();

    gLastUtteranceCue.clear();
    for (const auto& bin : gUtteranceCue)
        gLastUtteranceCue.insert(gLastUtteranceCue.end(), bin.begin(), bin.end());

    // If the speech detector missed a quiet/short utterance, derive an acoustic
    // impulse sequence directly from the exact PCM clip the user will review.
    // This keeps the training path usable without treating the ASR transcript
    // as ground truth.
    if (gLastUtteranceCue.empty() && !gLastUtterancePcm.empty()) {
        std::vector<neurocore::AcousticPattern> rawSequence;
        rawSequence.reserve((gLastUtterancePcm.size() + 319U) / 320U);
        for (std::size_t offset = 0, frameIndex = 0;
             offset < gLastUtterancePcm.size(); offset += 320U, ++frameIndex) {
            const std::size_t count = std::min<std::size_t>(320U, gLastUtterancePcm.size() - offset);
            std::vector<float> frame(count);
            double energy = 0.0;
            std::size_t zeroCrossings = 0;
            for (std::size_t i = 0; i < count; ++i) {
                frame[i] = static_cast<float>(gLastUtterancePcm[offset + i]) / 32768.0F;
                energy += static_cast<double>(frame[i]) * frame[i];
                if (i > 0 && ((frame[i - 1] < 0.0F && frame[i] >= 0.0F) ||
                              (frame[i - 1] >= 0.0F && frame[i] < 0.0F))) ++zeroCrossings;
            }
            const float rms = static_cast<float>(std::sqrt(energy / std::max<std::size_t>(1, count)));
            const std::size_t binIndex = std::min<std::size_t>(7, frameIndex / 8U);
            const auto events = gAuditory.processFrame(frame.data(), count);
            neurocore::AcousticPattern pattern{};
            for (const auto& event : events) {
                if (event.channel < pattern.spectrum.size()) {
                    pattern.spectrum[event.channel] = std::max(pattern.spectrum[event.channel], event.strength);
                    const auto id = static_cast<neurocore::NeuronId>(binIndex * 24U + event.channel);
                    gLastUtteranceCue.push_back(id);
                    gBrain->enqueueInputSpike(id, std::clamp(event.strength * 2.0F, 0.1F, 2.0F));
                }
                if (event.pitchConfidence > pattern.pitchConfidence) {
                    pattern.pitchHz = event.pitchHz;
                    pattern.pitchConfidence = event.pitchConfidence;
                }
                pattern.onset = std::max(pattern.onset, event.onsetStrength);
            }
            if (events.empty()) {
                const float logEnergy = std::clamp((std::log10(rms + 0.00001F) + 5.0F) / 5.0F, 0.0F, 0.999F);
                const auto energyBand = static_cast<std::uint32_t>(logEnergy * 24.0F);
                const auto id = static_cast<neurocore::NeuronId>(binIndex * 24U + energyBand);
                gLastUtteranceCue.push_back(id);
                pattern.spectrum[energyBand] = std::max(pattern.spectrum[energyBand], rms);
                gBrain->enqueueInputSpike(id, std::clamp(rms * 8.0F, 0.1F, 1.0F));
            }
            const auto crossingBand = static_cast<std::uint32_t>(
                std::min<std::size_t>(3U, zeroCrossings * 4U / std::max<std::size_t>(1, count)));
            const auto onsetId = static_cast<neurocore::NeuronId>(224U + binIndex * 4U + crossingBand);
            gLastUtteranceCue.push_back(onsetId);
            gBrain->enqueueInputSpike(onsetId, 0.35F + pattern.onset);
            pattern.onset = std::max(pattern.onset, static_cast<float>(crossingBand) / 3.0F);
            rawSequence.push_back(pattern);
            gBrain->step(0.001);
        }
        if (!rawSequence.empty()) {
            gRecentAcousticSegments.push_back(rawSequence);
            while (gRecentAcousticSegments.size() > 32) gRecentAcousticSegments.pop_front();
            gCurrentUtteranceSegments.clear();
            gCurrentUtteranceSegments.push_back(rawSequence);
            gRecentUtteranceSegments.push_back(gCurrentUtteranceSegments);
            while (gRecentUtteranceSegments.size() > 8) gRecentUtteranceSegments.pop_front();
        }
    }
    std::sort(gLastUtteranceCue.begin(), gLastUtteranceCue.end());
    gLastUtteranceCue.erase(
        std::unique(gLastUtteranceCue.begin(), gLastUtteranceCue.end()),
        gLastUtteranceCue.end());
    if (!gLastUtteranceCue.empty()) {
        gRecentUtterances.push_back(gLastUtteranceCue);
        while (gRecentUtterances.size() > 8) gRecentUtterances.pop_front();
    }

    if (gSpeechActive) {
        neurocore::AcousticSegment trailing;
        if (gSubwordSegmenter.flush(trailing) && !trailing.frames.empty()) {
            auto sequence = toAcousticSequence(trailing);
            gRecentAcousticSegments.push_back(sequence);
            gCurrentUtteranceSegments.push_back(std::move(sequence));
            while (gRecentAcousticSegments.size() > 32) gRecentAcousticSegments.pop_front();
        }
        if (gCurrentUtteranceSegments.empty() && !gLastUtteranceCue.empty()) {
            gCurrentUtteranceSegments.push_back({acousticPattern(gLastUtteranceCue)});
            gRecentAcousticSegments.push_back(gCurrentUtteranceSegments.back());
            while (gRecentAcousticSegments.size() > 32) gRecentAcousticSegments.pop_front();
        }
        if (!gCurrentUtteranceSegments.empty()) {
            gRecentUtteranceSegments.push_back(gCurrentUtteranceSegments);
            while (gRecentUtteranceSegments.size() > 8) gRecentUtteranceSegments.pop_front();
        }
    }

    if (!gLastUtterancePcm.empty()) ++gUtteranceRevision;
    gCurrentUtteranceSegments.clear();
    gSpeechActive = false;
    gUtteranceSamples = 0;
    gSilenceSamples = 0;
    gSpeechStartStreak = 0;
    for (auto& bin : gUtteranceCue) bin.clear();
}
extern "C" JNIEXPORT void JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeProcessAudioFrame(JNIEnv* env, jobject, jfloatArray samples, jint count) {
    const auto started=std::chrono::steady_clock::now();
    if (!samples || count <= 0) return;
    const jsize safeCount = std::min<jsize>(env->GetArrayLength(samples), count);
    if (safeCount <= 0) return;
    jfloat* data = env->GetFloatArrayElements(samples, nullptr);
    if (!data) return;
    std::vector<float> transientFrame(data, data + safeCount);
    env->ReleaseFloatArrayElements(samples, data, JNI_ABORT);

    std::lock_guard<std::mutex> lock(gMutex);
    if (gPushToTalkCapture && gPushToTalkRawPcm.size() < 16000U * 8U) {
        const std::size_t keep = std::min<std::size_t>(
            transientFrame.size(), 16000U * 8U - gPushToTalkRawPcm.size());
        for (std::size_t i = 0; i < keep; ++i) {
            const float sample = std::clamp(transientFrame[i], -1.0F, 1.0F);
            gPushToTalkRawPcm.push_back(static_cast<std::int16_t>(sample * 32767.0F));
        }
    }
    // AudioRecord normally supplies 20 ms frames. Keep segmentation relative to
    // the utterance, not to an arbitrary global clock, so repeated examples align.
    std::size_t offset = 0;
    while (offset < transientFrame.size()) {
        const std::size_t chunk = std::min<std::size_t>(320, transientFrame.size() - offset);
        double energy = 0.0;
        for (std::size_t i = 0; i < chunk; ++i) {
            const double sample = transientFrame[offset + i];
            energy += sample * sample;
        }
        const float rms = static_cast<float>(std::sqrt(energy / static_cast<double>(chunk)));
        const float startThreshold = std::clamp(gNoiseFloorRms * 3.5F, kMinimumSpeechStartRms, 0.014F);
        const float stopThreshold = std::clamp(gNoiseFloorRms * 2.0F, kMinimumSpeechStopRms, 0.008F);
        const bool speechFrame = rms >= (gSpeechActive ? stopThreshold : startThreshold);
        if (!gSpeechActive && !speechFrame) {
            gSpeechStartStreak = 0;
            gNoiseFloorRms = std::clamp(gNoiseFloorRms * 0.995F + rms * 0.005F, 0.0002F, 0.004F);
        } else if (!gSpeechActive && speechFrame) {
            ++gSpeechStartStreak;
        }

        if (!gSpeechActive && gSpeechStartStreak >= 2) {
            gSpeechActive = true;
            gSpeechStartStreak = 0;
            gUtteranceSamples = 0;
            gSilenceSamples = 0;
            gCurrentUtterancePcm.clear();
            for (auto& bin : gUtteranceCue) bin.clear();
            gCurrentUtteranceSegments.clear();
        }

        if (gSpeechActive) {
            const std::size_t binIndex = static_cast<std::size_t>(
                std::min<std::uint64_t>(7, gUtteranceSamples / kSamplesPerBin));
            const auto events = gAuditory.processFrame(transientFrame.data() + offset, chunk);
            neurocore::AcousticFeatureFrame acousticFrame;
            for (const auto& event : events) {
                if (event.channel < acousticFrame.bands.size())
                    acousticFrame.bands[event.channel] = event.strength;
                if (event.pitchConfidence > acousticFrame.pitchConfidence) {
                    acousticFrame.pitchHz = event.pitchHz;
                    acousticFrame.pitchConfidence = event.pitchConfidence;
                }
                acousticFrame.onset = std::max(acousticFrame.onset, event.onsetStrength);
            }
            neurocore::AcousticSegment completedSegment;
            const bool acousticBoundary = speechFrame &&
                gSubwordSegmenter.push(acousticFrame, completedSegment);
            if (acousticBoundary) {
                if (!completedSegment.frames.empty()) { gRecentAcousticSegments.push_back(toAcousticSequence(completedSegment)); gCurrentUtteranceSegments.push_back(toAcousticSequence(completedSegment)); while(gRecentAcousticSegments.size()>32)gRecentAcousticSegments.pop_front(); }
                const auto boundaryBin = static_cast<std::size_t>(
                    std::min<std::uint64_t>(7, gUtteranceSamples / kSamplesPerBin));
                const auto boundaryNeuron = static_cast<neurocore::NeuronId>(224 + boundaryBin * 4 + 3);
                gBrain->enqueueInputSpike(boundaryNeuron, 0.8F);
                auto& boundaryCue = gUtteranceCue[boundaryBin];
                if (std::find(boundaryCue.begin(), boundaryCue.end(), boundaryNeuron) == boundaryCue.end())
                    boundaryCue.push_back(boundaryNeuron);
            }
            if (speechFrame) for (const auto& event : events) {
                const auto channel = static_cast<neurocore::NeuronId>(event.channel);
                const auto temporalId = static_cast<neurocore::NeuronId>(binIndex * 24 + channel);
                const float modulation = 1.0F + 0.20F * event.pitchConfidence +
                    0.15F * event.onsetStrength;
                gBrain->enqueueInputSpike(temporalId,
                    std::clamp(event.strength * modulation * 2.0F, 0.1F, 2.0F));
                auto& bin = gUtteranceCue[binIndex];
                if (std::find(bin.begin(), bin.end(), temporalId) == bin.end())
                    bin.push_back(temporalId);
                if (event.pitchConfidence >= 0.35F && event.pitchHz >= 65.0F) {
                    const float normalizedPitch = std::clamp(std::log(event.pitchHz / 65.0F) / std::log(320.0F / 65.0F), 0.0F, 0.999F);
                    const auto pitchBand = static_cast<neurocore::NeuronId>(normalizedPitch * 8.0F);
                    const auto pitchTime = static_cast<neurocore::NeuronId>(binIndex / 2);
                    const auto pitchId = static_cast<neurocore::NeuronId>(192 + pitchTime * 8 + pitchBand);
                    if (std::find(bin.begin(), bin.end(), pitchId) == bin.end()) bin.push_back(pitchId);
                }
                const auto onsetBand = static_cast<neurocore::NeuronId>(std::min(3.0F, std::floor(event.onsetStrength * 4.0F)));
                const auto onsetId = static_cast<neurocore::NeuronId>(224 + binIndex * 4 + onsetBand);
                if (std::find(bin.begin(), bin.end(), onsetId) == bin.end()) bin.push_back(onsetId);
            }
            if (speechFrame) {
                gSilenceSamples = 0;
                const std::size_t remaining = static_cast<std::size_t>(kMaxUtteranceSamples) > gCurrentUtterancePcm.size()
                    ? static_cast<std::size_t>(kMaxUtteranceSamples) - gCurrentUtterancePcm.size() : 0;
                const std::size_t keep = std::min(chunk, remaining);
                for (std::size_t i = 0; i < keep; ++i) {
                    const float sample = std::clamp(transientFrame[offset + i], -1.0F, 1.0F);
                    gCurrentUtterancePcm.push_back(static_cast<std::int16_t>(sample * 32767.0F));
                }
            } else gSilenceSamples += chunk;
            if ((!gPushToTalkCapture && gSilenceSamples >= kSilenceToFinalize) || gUtteranceSamples >= kMaxUtteranceSamples) {
                gLastUtterancePcm = gCurrentUtterancePcm;
                gCurrentUtterancePcm.clear();
                gLastUtteranceCue.clear();
                for (const auto& bin : gUtteranceCue)
                    gLastUtteranceCue.insert(gLastUtteranceCue.end(), bin.begin(), bin.end());
                std::sort(gLastUtteranceCue.begin(), gLastUtteranceCue.end());
                gLastUtteranceCue.erase(std::unique(gLastUtteranceCue.begin(), gLastUtteranceCue.end()),gLastUtteranceCue.end());
                neurocore::AcousticSegment trailing;
                if(gSubwordSegmenter.flush(trailing)&&!trailing.frames.empty()){
                    auto sequence=toAcousticSequence(trailing);
                    gRecentAcousticSegments.push_back(sequence);
                    gCurrentUtteranceSegments.push_back(std::move(sequence));
                    while(gRecentAcousticSegments.size()>32)gRecentAcousticSegments.pop_front();
                }
                if (!gLastUtteranceCue.empty()) {
                    gRecentUtterances.push_back(gLastUtteranceCue);
                    while (gRecentUtterances.size() > 8) gRecentUtterances.pop_front();
                }
                if (gCurrentUtteranceSegments.empty() && !gLastUtteranceCue.empty()) {
                    // Fallback: preserve one coarse whole-utterance acoustic pattern when
                    // no stable subword boundary was detected.
                    gCurrentUtteranceSegments.push_back({acousticPattern(gLastUtteranceCue)});
                    gRecentAcousticSegments.push_back(gCurrentUtteranceSegments.back());
                    while (gRecentAcousticSegments.size() > 32) gRecentAcousticSegments.pop_front();
                }
                if (!gCurrentUtteranceSegments.empty()) {
                    gRecentUtteranceSegments.push_back(gCurrentUtteranceSegments);
                    while (gRecentUtteranceSegments.size() > 8) gRecentUtteranceSegments.pop_front();
                }
                // A captured clip is reviewable even if the acoustic segmenter did not
                // produce a stable phonetic segment; no text is inferred from the audio.
                if (!gLastUtterancePcm.empty()) ++gUtteranceRevision;
                gSpeechActive = false;
                gUtteranceSamples = 0;
                gSilenceSamples = 0;
                gSpeechStartStreak = 0;
                for (auto& bin : gUtteranceCue) bin.clear();
            }
            if (gSpeechActive) gUtteranceSamples += chunk;
        } else {
            // Keep the encoder's adaptive noise estimate warm without retaining silence.
            (void)gAuditory.processFrame(transientFrame.data() + offset, chunk);
        }
        offset += chunk;
    }
    gAudioMsTotal+=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-started).count();
    ++gAudioCalls;
}
extern "C" JNIEXPORT void JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeProcessVisualFrame(
    JNIEnv* env, jobject, jbyteArray pixels, jint width, jint height) {
    const auto started=std::chrono::steady_clock::now();
    if (!pixels || width < 3 || height < 3 ||
        static_cast<std::uint64_t>(width) * static_cast<std::uint64_t>(height) > 16ULL * 1024ULL * 1024ULL) return;
    const jsize length = env->GetArrayLength(pixels);
    const std::uint64_t expected = static_cast<std::uint64_t>(width) * static_cast<std::uint64_t>(height);
    if (expected > static_cast<std::uint64_t>(length)) return;
    jbyte* raw = env->GetByteArrayElements(pixels, nullptr);
    if (!raw) return;
    std::vector<std::uint8_t> transientPixels(static_cast<std::size_t>(expected));
    for (std::size_t i = 0; i < transientPixels.size(); ++i)
        transientPixels[i] = static_cast<std::uint8_t>(raw[i]);
    env->ReleaseByteArrayElements(pixels, raw, JNI_ABORT);
    std::lock_guard<std::mutex> lock(gMutex);
    const auto events = gVisual.processGrayFrame(transientPixels.data(),
        static_cast<std::size_t>(width), static_cast<std::size_t>(height));
    gCurrentVisualDescriptor = gVisual.describeGrayFrame(transientPixels.data(), static_cast<std::size_t>(width), static_cast<std::size_t>(height));
    ++gVisualFrameRevision;
    (void)gVisual.detectAndTrackRegions(transientPixels.data(), static_cast<std::size_t>(width), static_cast<std::size_t>(height));
    gVisualCue.clear();
    for (const auto& event : events) {
        gVisualCue.push_back(static_cast<neurocore::NeuronId>(256 + event.channel));
        const auto neuron = static_cast<neurocore::NeuronId>(256 + event.channel);
        if (neuron < gBrain->neurons().size())
            gBrain->enqueueInputSpike(neuron, std::clamp(event.strength * 2.0F, 0.1F, 2.0F));
    }
    std::sort(gVisualCue.begin(), gVisualCue.end());
    gVisualCue.erase(std::unique(gVisualCue.begin(), gVisualCue.end()), gVisualCue.end());
    gVisualMsTotal+=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-started).count();
    ++gVisualCalls;
}
extern "C" JNIEXPORT jlong JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeTeachVisualRegion(JNIEnv* env,jobject,jstring label,jlong trackId){
 const auto name=toUtf8(env,label);if(name.empty()||trackId<=0)return 0;
 std::lock_guard<std::mutex> lock(gMutex);
 for(const auto& r:gVisual.regions())if(r.trackId==static_cast<std::uint64_t>(trackId)){
  const std::vector<float> descriptor(r.descriptor.begin(),r.descriptor.end());
  return static_cast<jlong>(gLearning.teachVisual(name,descriptor));
 }
 return 0;
}
extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeRecognizeVisualRegions(JNIEnv* env,jobject){
 std::lock_guard<std::mutex> lock(gMutex);std::ostringstream out;
 for(const auto& r:gVisual.regions()){
  const std::vector<float> descriptor(r.descriptor.begin(), r.descriptor.end());
  const auto match=gLearning.recognizeVisual(descriptor);
  if(out.tellp()>0)out<<" ; ";
  out<<r.trackId<<"|"<<match.id<<"|"<<std::fixed<<std::setprecision(3)<<match.confidence<<"|"<<match.userLabel;
 }
 return env->NewStringUTF(out.str().c_str());
}
extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeVisualRegionSummary(JNIEnv* env,jobject){
 std::lock_guard<std::mutex> lock(gMutex);std::ostringstream out;
 for(const auto& r:gVisual.regions()){
  if(out.tellp()>0)out<<" ; ";
  out<<"track="<<r.trackId<<",x="<<std::fixed<<std::setprecision(2)<<r.centerX
     <<",y="<<r.centerY<<",w="<<r.width<<",h="<<r.height
     <<",area="<<r.areaFraction;
 }
 if(gCurrentVisualSequenceId)out<<" ; temporal-pattern="<<gCurrentVisualSequenceId<<"|"<<std::fixed<<std::setprecision(3)<<gCurrentVisualSequenceConfidence;
 return env->NewStringUTF(out.str().c_str());
}
extern "C" JNIEXPORT void JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeResetVisual(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(gMutex);
    gVisual.reset();
    gVisualCue.clear();
    gCurrentVisualDescriptor.clear();
    gCurrentVisualMemoryId=0;
    gCurrentVisualSequenceId=0;
    gCurrentVisualSequenceConfidence=0.0F;
    gVisualSequenceObservationCount=0;
    gLastVisualObservationMs=0;
    gLastObservedVisualFrameRevision=gVisualFrameRevision;
    gRecentVisualFrames.clear();
}
extern "C" JNIEXPORT void JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeResetModel(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(gMutex);
    gBrain = std::make_unique<neurocore::Brain>(512);
    gAuditory.reset();
    gVisual.reset();
    gLearning = neurocore::LearningCortex{};
    gSubwordSegmenter.reset();
    gCurrentVisualDescriptor.clear();
    gVisualCue.clear();
    gRecentVisualFrames.clear();
    gRecentUtterances.clear();
    gRecentAcousticSegments.clear();
    gCurrentUtteranceSegments.clear();
    gRecentUtteranceSegments.clear();
    for (auto& cue : gUtteranceCue) cue.clear();
    gLastUtteranceCue.clear();
    gCurrentUtterancePcm.clear();
    gPushToTalkRawPcm.clear();
    gLastUtterancePcm.clear();
    gUtteranceSamples = 0;
    gSilenceSamples = 0;
    gSpeechStartStreak = 0;
    gSpeechActive = false;
    gNoiseFloorRms = 0.001F;
    gUtteranceRevision = 0;
    gPushToTalkCapture = false;
    gDialogueContextId = 0;
    gCurrentVisualMemoryId = 0;
    gCurrentVisualSequenceId = 0;
    gCurrentVisualSequenceConfidence = 0.0F;
    gVisualSequenceObservationCount = 0;
    gLastVisualObservationMs = 0;
    gVisualFrameRevision = 0;
    gLastObservedVisualFrameRevision = 0;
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
Java_org_neurocore_app_NeuroCoreBridge_nativeTeachAssociation(JNIEnv* env, jobject, jstring response, jintArray cueArray) {
    const auto text = toUtf8(env, response);
    const auto cue = toCue(env, cueArray);
    if (text.empty() || cue.empty()) return 0;
    std::lock_guard<std::mutex> lock(gMutex);
    const auto id = gBrain->teachAssociation(text, cue);
    if (id != 0) clearCue();
    return static_cast<jlong>(id);
}
extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeRecallAssociation(JNIEnv* env, jobject, jintArray cueArray) {
    const auto cue = toCue(env, cueArray);
    if (cue.empty()) return env->NewStringUTF("0|0|");
    std::lock_guard<std::mutex> lock(gMutex);
    const auto match = gBrain->matchAssociation(cue);
    std::ostringstream result;
    result << match.id << "|" << std::fixed << std::setprecision(3) << match.confidence << "|" << match.response;
    return env->NewStringUTF(result.str().c_str());
}

extern "C" JNIEXPORT jlong JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeTeachTemporalMemory(
    JNIEnv* env, jobject, jstring label, jintArray cueArray) {
    const auto text = toUtf8(env, label);
    const auto cue = toCue(env, cueArray);
    if (text.empty() || cue.empty()) return 0;
    const auto frames = toTemporalFrames(cue);
    std::lock_guard<std::mutex> lock(gMutex);
    const auto id = gBrain->teachTemporalMemory(text, frames);
    if (id != 0) clearCue();
    return static_cast<jlong>(id);
}
extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeRecallTemporalMemory(
    JNIEnv* env, jobject, jintArray cueArray) {
    const auto cue = toCue(env, cueArray);
    if (cue.empty()) return env->NewStringUTF("0|0|");
    const auto frames = toTemporalFrames(cue);
    std::lock_guard<std::mutex> lock(gMutex);
    const auto match = gBrain->matchTemporalMemory(frames);
    std::ostringstream result;
    result << match.id << "|" << std::fixed << std::setprecision(3) << match.confidence << "|" << match.label;
    return env->NewStringUTF(result.str().c_str());
}
extern "C" JNIEXPORT jlong JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeTeachTemporalAssociation(
    JNIEnv* env, jobject, jstring response, jintArray cueArray) {
    const auto text = toUtf8(env, response);
    const auto cue = toCue(env, cueArray);
    if (text.empty() || cue.empty()) return 0;
    const auto frames = toTemporalFrames(cue);
    std::lock_guard<std::mutex> lock(gMutex);
    const auto id = gBrain->teachTemporalAssociation(text, frames);
    if (id != 0) clearCue();
    return static_cast<jlong>(id);
}
extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeRecallTemporalAssociation(
    JNIEnv* env, jobject, jintArray cueArray) {
    const auto cue = toCue(env, cueArray);
    if (cue.empty()) return env->NewStringUTF("0|0|");
    const auto frames = toTemporalFrames(cue);
    std::lock_guard<std::mutex> lock(gMutex);
    const auto match = gBrain->matchTemporalAssociation(frames);
    std::ostringstream result;
    result << match.id << "|" << std::fixed << std::setprecision(3) << match.confidence << "|" << match.response;
    return env->NewStringUTF(result.str().c_str());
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
Java_org_neurocore_app_NeuroCoreBridge_nativeRecentSequence(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lock(gMutex);
    std::string sequence;
    for (const auto& cue : gRecentUtterances) {
        const auto match = gBrain->matchTemporalMemory(toTemporalFrames(cue));
        if (!sequence.empty()) sequence += " ";
        sequence += match.id != 0 ? match.label : "…";
    }
    return env->NewStringUTF(sequence.c_str());
}
extern "C" JNIEXPORT jboolean JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeRelabelMemory(JNIEnv* env,jobject,jlong id,jstring label){
 const auto text=toUtf8(env,label);if(id<=0||text.empty())return JNI_FALSE;
 std::lock_guard<std::mutex> lock(gMutex);
 return gBrain->relabelMemory(static_cast<std::uint64_t>(id),text)?JNI_TRUE:JNI_FALSE;
}
extern "C" JNIEXPORT jboolean JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeForgetMemory(JNIEnv*,jobject,jlong id){
 if(id<=0)return JNI_FALSE;std::lock_guard<std::mutex> lock(gMutex);
 return gBrain->forgetMemory(static_cast<std::uint64_t>(id))?JNI_TRUE:JNI_FALSE;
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
    for (const auto& memory : gBrain->temporalMemories()) {
        if (!summary.empty()) summary += "\n";
        summary += "TM" + std::to_string(memory.id) + " | " + memory.label +
            " | repeats=" + std::to_string(memory.repetitions) + " | frames=" +
            std::to_string(memory.frames.size());
    }
    for (const auto& association : gBrain->temporalAssociations()) {
        if (!summary.empty()) summary += "\n";
        summary += "T" + std::to_string(association.id) + " | temporal response: " + association.response +
            " | repeats=" + std::to_string(association.repetitions) + " | frames=" +
            std::to_string(association.frames.size());
    }
    for (const auto& association : gBrain->associations()) {
        if (!summary.empty()) summary += "\n";
        summary += "A" + std::to_string(association.id) + " | response: " + association.response +
            " | repeats=" + std::to_string(association.repetitions);
    }
    for (const auto& trace : gLearning.visualSequences()) {
        if (!summary.empty()) summary += "\n";
        summary += "VS" + std::to_string(trace.id) + " | visual temporal pattern | repeats=" +
            std::to_string(trace.repetitions) + " | frames=" + std::to_string(trace.frames.size());
    }
    for (const auto& trace : gLearning.crossModalTraces()) {
        if (!summary.empty()) summary += "\n";
        summary += "XM" + std::to_string(trace.id) + " | visual #" + std::to_string(trace.visualId) +
            " ↔ sound units=" + std::to_string(trace.soundIds.size()) + " | repeats=" + std::to_string(trace.repetitions);
    }
    for (const auto& sound : gLearning.sounds()) {
        if (!summary.empty()) summary += "\n";
        summary += "S" + std::to_string(sound.id) + " | sound: " + sound.userLabel +
            " | grapheme=" + sound.writtenForm + " | repeats=" +
            std::to_string(sound.repetitions) + " | frames=" +
            std::to_string(sound.temporalPrototype.size());
    }
    for (const auto& phrase : gLearning.phrases()) {
        if (!summary.empty()) summary += "\n";
        summary += "P" + std::to_string(phrase.id) + " | learned phrase: " +
            phrase.userMeaning + " | repeats=" + std::to_string(phrase.repetitions) +
            " | units=" + std::to_string(phrase.soundIds.size());
    }
    for (const auto& visual : gLearning.visuals()) {
        if (!summary.empty()) summary += "\n";
        summary += "V" + std::to_string(visual.id) + " | visual: " + visual.userLabel +
            " | repeats=" + std::to_string(visual.repetitions) +
            " | descriptor=" + std::to_string(visual.descriptor.size());
    }
    for (const auto& turn : gLearning.dialogueTurns()) {
        if (!summary.empty()) summary += "\n";
        summary += "D" + std::to_string(turn.id) + " | dialogue: " + turn.userText +
            " -> " + turn.learnedResponse + " | repeats=" +
            std::to_string(turn.repetitions);
    }
    return env->NewStringUTF(summary.c_str());
}

namespace {
neurocore::AcousticPattern acousticPattern(const std::vector<neurocore::NeuronId>& cue) {
    neurocore::AcousticPattern p{};
    for (auto id : cue) {
        if (id < 192) p.spectrum[id % 24] += 1.0F;
        else if (id < 224) { p.pitchHz = 65.0F + (static_cast<float>(id - 192) / 31.0F) * 255.0F; p.pitchConfidence = 0.8F; }
        else if (id < 256) p.onset = std::max(p.onset, static_cast<float>((id - 224) % 4) / 3.0F);
    }
    float peak = 0.0F; for (float v : p.spectrum) peak = std::max(peak, v);
    if (peak > 0) for (auto& v : p.spectrum) v /= peak;
    return p;
}
std::vector<float> visualDescriptor(const std::vector<neurocore::NeuronId>& cue) {
    std::vector<float> d(256, 0.0F);
    for (auto id : cue) if (id >= 256 && id < 512) d[id - 256] = 1.0F;
    return d;
}

std::vector<float> visualTemporalDescriptor() {
    std::vector<float> descriptor=gCurrentVisualDescriptor;
    if(descriptor.size()!=256)return {};
    descriptor.resize(256+16*5,0.0F);
    const auto& regions=gVisual.regions();
    for(std::size_t i=0;i<std::min<std::size_t>(16,regions.size());++i){
        const auto offset=256+i*5;
        descriptor[offset]=regions[i].centerX;
        descriptor[offset+1]=regions[i].centerY;
        descriptor[offset+2]=regions[i].width;
        descriptor[offset+3]=regions[i].height;
        descriptor[offset+4]=regions[i].areaFraction;
    }
    return descriptor;
}

std::vector<neurocore::AcousticPattern> toAcousticSequence(const neurocore::AcousticSegment& segment) {
 std::vector<neurocore::AcousticPattern> sequence;
 const std::size_t count=std::min<std::size_t>(64,segment.frames.size());
 sequence.reserve(count);
 for(std::size_t i=0;i<count;i++){
  const auto& frame=segment.frames[i];neurocore::AcousticPattern p{};
  p.spectrum=frame.bands;p.pitchHz=frame.pitchHz;p.pitchConfidence=frame.pitchConfidence;p.onset=frame.onset;
  sequence.push_back(p);
 }
 return sequence;
}

std::vector<std::uint64_t> recentRecognizedSoundUnits() {
 std::vector<std::uint64_t> ids;
 for(const auto& sequence:gCurrentUtteranceSegments){
  const auto match=gLearning.recognizeSoundSequence(sequence);
  if(match.id)ids.push_back(match.id);
 }
 if(ids.empty()&&!gRecentUtterances.empty()){
  const auto match=gLearning.recognizeSound(acousticPattern(gRecentUtterances.back()));
  if(match.id)ids.push_back(match.id);
 }
 return ids;
}
std::vector<std::uint64_t> toSoundIds(JNIEnv* env, jlongArray array) {
    std::vector<std::uint64_t> ids; if (!array) return ids;
    jsize n=env->GetArrayLength(array); if(n<=0||n>128)return ids;
    std::vector<jlong> raw(static_cast<size_t>(n));env->GetLongArrayRegion(array,0,n,raw.data());
    if(env->ExceptionCheck()){env->ExceptionClear();return {};}
    for(auto x:raw){if(x<=0)return {};ids.push_back(static_cast<std::uint64_t>(x));}
    return ids;
}
}
extern "C" JNIEXPORT jlong JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeTeachRecentSegment(JNIEnv* env,jobject,jstring label,jstring written){
 const auto l=toUtf8(env,label),w=toUtf8(env,written);if(l.empty())return 0;
 std::lock_guard<std::mutex> lock(gMutex);if(gRecentAcousticSegments.empty())return 0;
 const auto id=gLearning.teachSoundSequence(l,w,gRecentAcousticSegments.back());
 // Bind the complete raw-audio impulse cue to the user-provided written form
 // in the same spiking Brain used by text generation.
 const std::string learnedText=w.empty()?l:w;
 if(!gLastUtteranceCue.empty()&&!learnedText.empty())
  (void)gBrain->teachAssociation(learnedText,gLastUtteranceCue);
 return static_cast<jlong>(id);
}
extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeRecentSegmentStatus(JNIEnv* env,jobject){
 std::lock_guard<std::mutex> lock(gMutex);return env->NewStringUTF(std::to_string(gRecentAcousticSegments.size()).c_str());
}
extern "C" JNIEXPORT jlong JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeTeachSound(JNIEnv* env,jobject,jstring label,jstring written,jintArray cueArray){
 const auto l=toUtf8(env,label),w=toUtf8(env,written);const auto cue=toCue(env,cueArray);if(l.empty()||cue.empty())return 0;
 std::lock_guard<std::mutex> lock(gMutex);return static_cast<jlong>(gLearning.teachSound(l,w,acousticPattern(cue)));
}
extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeRecognizeSound(JNIEnv* env,jobject,jintArray cueArray){
 const auto cue=toCue(env,cueArray);if(cue.empty())return env->NewStringUTF("0|0||");
 std::lock_guard<std::mutex> lock(gMutex);const auto m=gLearning.recognizeSound(acousticPattern(cue));
 std::ostringstream s;s<<m.id<<"|"<<std::fixed<<std::setprecision(3)<<m.confidence<<"|"<<m.userLabel<<"|"<<m.writtenForm;return env->NewStringUTF(s.str().c_str());
}


extern "C" JNIEXPORT jlong JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeGetDialogueContext(JNIEnv*,jobject){
 std::lock_guard<std::mutex> lock(gMutex);return static_cast<jlong>(gDialogueContextId);
}
extern "C" JNIEXPORT jboolean JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeSetDialogueContext(JNIEnv*,jobject,jlong id){
 if(id<0)return JNI_FALSE;std::lock_guard<std::mutex> lock(gMutex);
 if(id!=0&&std::none_of(gLearning.dialogueTurns().begin(),gLearning.dialogueTurns().end(),[&](const auto& turn){return turn.id==static_cast<std::uint64_t>(id);}))return JNI_FALSE;
 gDialogueContextId=static_cast<std::uint64_t>(id);return JNI_TRUE;
}
extern "C" JNIEXPORT void JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeResetDialogueContext(JNIEnv*,jobject){
 std::lock_guard<std::mutex> lock(gMutex);gDialogueContextId=0;
}
extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeRecentSpelling(JNIEnv* env,jobject){
 std::lock_guard<std::mutex> lock(gMutex);const auto ids=recentRecognizedSoundUnits();
 std::string spelling;
 for(const auto id:ids){const auto* sound=gLearning.findSound(id);if(sound)spelling+=sound->writtenForm;}
 return env->NewStringUTF(spelling.c_str());
}
extern "C" JNIEXPORT jlong JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeTeachRecentDialogue(JNIEnv* env,jobject,jstring userText,jstring response){
 auto user=toUtf8(env,userText),answer=toUtf8(env,response);if(user.empty()||answer.empty())return 0;
 std::lock_guard<std::mutex> lock(gMutex);if(gCurrentUtteranceSegments.empty()&&gRecentUtterances.empty())return 0;
 const auto soundIds=recentRecognizedSoundUnits();if(soundIds.empty())return 0;
 const auto id=gLearning.teachDialogueTurn(gDialogueContextId,soundIds,user,answer);
 if(id)gDialogueContextId=static_cast<std::uint64_t>(id);
 return static_cast<jlong>(id);
}
extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeRecallDialogueText(JNIEnv* env,jobject,jstring userText){
 const auto text=toUtf8(env,userText);if(text.empty())return env->NewStringUTF("0|0|");
 std::lock_guard<std::mutex> lock(gMutex);
 const auto match=gLearning.recallDialogueText(gDialogueContextId,text);
 std::ostringstream out;out<<match.id<<"|"<<std::fixed<<std::setprecision(3)<<match.confidence<<"|"<<match.response;
 return env->NewStringUTF(out.str().c_str());
}
extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeRecallRecentDialogue(JNIEnv* env,jobject){
 std::lock_guard<std::mutex> lock(gMutex);if(gCurrentUtteranceSegments.empty()&&gRecentUtterances.empty())return env->NewStringUTF("0|0|");
 const auto soundIds=recentRecognizedSoundUnits();if(soundIds.empty())return env->NewStringUTF("0|0|");
 const auto match=gLearning.recallDialogueTurn(gDialogueContextId,soundIds);
 std::ostringstream out;out<<match.id<<"|"<<std::fixed<<std::setprecision(3)<<match.confidence<<"|"<<match.response;
 return env->NewStringUTF(out.str().c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeRecognizeRecentSegment(JNIEnv* env,jobject){
 std::lock_guard<std::mutex> lock(gMutex);
 if(gRecentAcousticSegments.empty())return env->NewStringUTF("0|0||");
 const auto match=gLearning.recognizeSoundSequence(gRecentAcousticSegments.back());
 std::ostringstream out;out<<match.id<<"|"<<std::fixed<<std::setprecision(3)<<match.confidence<<"|"<<match.userLabel<<"|"<<match.writtenForm;
 return env->NewStringUTF(out.str().c_str());
}
extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeDecodeLatestUtterance(JNIEnv* env,jobject){
 std::lock_guard<std::mutex> lock(gMutex);
 if(gLastUtteranceCue.empty())return env->NewStringUTF("");
 // Decode through the impulse Brain's learned output-neuron associations.
 const auto match=gBrain->matchAssociation(gLastUtteranceCue);
 if(!match.id||match.confidence<0.65F||match.response.empty())
  return env->NewStringUTF("");
 return env->NewStringUTF(match.response.c_str());
}
extern "C" JNIEXPORT jlong JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeLatestUtteranceRevision(JNIEnv*,jobject){
 std::lock_guard<std::mutex> lock(gMutex);
 return static_cast<jlong>(gUtteranceRevision);
}
extern "C" JNIEXPORT jintArray JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeLatestUtteranceCue(JNIEnv* env,jobject){
    std::lock_guard<std::mutex> lock(gMutex);
    return makeIntArray(env, gLastUtteranceCue);
}
extern "C" JNIEXPORT jshortArray JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeLatestUtteranceAudio(JNIEnv* env,jobject){
 std::lock_guard<std::mutex> lock(gMutex);
 const jsize count=static_cast<jsize>(std::min<std::size_t>(gLastUtterancePcm.size(),16000U*8U));
 jshortArray result=env->NewShortArray(count);
 if(result&&count>0)env->SetShortArrayRegion(result,0,count,reinterpret_cast<const jshort*>(gLastUtterancePcm.data()));
 return result;
}
extern "C" JNIEXPORT void JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeClearLatestUtteranceAudio(JNIEnv*,jobject){
 std::lock_guard<std::mutex> lock(gMutex);
 gLastUtterancePcm.clear();
 gLastUtterancePcm.shrink_to_fit();
}
extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeObserveLatestUtterance(JNIEnv* env,jobject){
 std::lock_guard<std::mutex> lock(gMutex);
 if(gRecentUtteranceSegments.empty())return env->NewStringUTF("");
 const auto& utterance=gRecentUtteranceSegments.back();
 std::ostringstream out;
 bool first=true;
 for(const auto& sequence:utterance){
  const auto existing=gLearning.recognizeSoundSequence(sequence);
  if(gLearning.sounds().size()>=8192&&(!existing.id||existing.confidence<0.84F))continue;
  const auto id=gLearning.teachSoundSequence("", "", sequence);
  const auto* sound=gLearning.findSound(id);
  if(id&&sound){if(!first)out<<";";first=false;out<<id<<"|"<<sound->repetitions;}
 }
 std::vector<std::uint64_t> learnedIds;
 for(const auto& sequence:utterance){const auto match=gLearning.recognizeSoundSequence(sequence);if(match.id)learnedIds.push_back(match.id);}
 if(learnedIds.size()>32)learnedIds.resize(32);
 if(gCurrentVisualMemoryId&&!learnedIds.empty())(void)gLearning.teachCrossModalAssociation(gCurrentVisualMemoryId,learnedIds);
 return env->NewStringUTF(out.str().c_str());
}
extern "C" JNIEXPORT jshortArray JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeGenerateLatestUtterance(JNIEnv* env,jobject){
 std::lock_guard<std::mutex> lock(gMutex);
 if(gRecentUtteranceSegments.empty())return env->NewShortArray(0);
 std::vector<std::int16_t> output;
 const auto profile=gLearning.voiceProfile();
 for(const auto& sequence:gRecentUtteranceSegments.back()){
  const auto match=gLearning.recognizeSoundSequence(sequence);
  const auto* sound=gLearning.findSound(match.id);
  if(!sound)return env->NewShortArray(0);
  const std::vector<neurocore::AcousticPattern> fallback{sound->prototype};
  const auto& learnedFrames=sound->temporalPrototype.empty()?fallback:sound->temporalPrototype;
  auto unit=gVoice.generateLearnedSequence(learnedFrames,learnedFrames.size()==1?120:20,profile.pitchScale);
  output.insert(output.end(),unit.begin(),unit.end());
  output.insert(output.end(),static_cast<std::size_t>(16000*55/1000),0);
 }
 if(output.empty()||output.size()>16000U*6U)return env->NewShortArray(0);
 jshortArray result=env->NewShortArray(static_cast<jsize>(output.size()));
 if(result)env->SetShortArrayRegion(result,0,static_cast<jsize>(output.size()),reinterpret_cast<const jshort*>(output.data()));
 return result;
}

extern "C" JNIEXPORT jlong JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeTeachRecentPhrase(JNIEnv* env,jobject,jstring meaning){
 auto text=toUtf8(env,meaning);if(text.empty())return 0;
 std::lock_guard<std::mutex> lock(gMutex);std::vector<std::uint64_t> ids;
 if(gRecentUtteranceSegments.size()<2)return 0;
 for(const auto& utterance:gRecentUtteranceSegments){
  for(const auto& sequence:utterance){const auto match=gLearning.recognizeSoundSequence(sequence);if(!match.id)return 0;ids.push_back(match.id);}
 }
 if(ids.size()<2)return 0;return static_cast<jlong>(gLearning.teachPhrase(ids,text));
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeRecognizeRecentPhrase(JNIEnv* env,jobject){
 std::lock_guard<std::mutex> lock(gMutex);std::vector<std::uint64_t> ids;
 if(gRecentUtteranceSegments.size()<2)return env->NewStringUTF("0|0|");
 for(const auto& utterance:gRecentUtteranceSegments){
  for(const auto& sequence:utterance){const auto match=gLearning.recognizeSoundSequence(sequence);if(!match.id)return env->NewStringUTF("0|0|");ids.push_back(match.id);}
 }
 if(ids.size()<2)return env->NewStringUTF("0|0|");
 const auto match=gLearning.recognizePhrase(ids);
 std::ostringstream out;out<<match.id<<"|"<<std::fixed<<std::setprecision(3)<<match.confidence<<"|"<<match.userMeaning;
 return env->NewStringUTF(out.str().c_str());
}
extern "C" JNIEXPORT jlong JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeTeachPhrase(JNIEnv* env,jobject,jlongArray ids,jstring meaning){
 auto values=toSoundIds(env,ids);auto label=toUtf8(env,meaning);if(values.empty())return 0;
 std::lock_guard<std::mutex> lock(gMutex);return static_cast<jlong>(gLearning.teachPhrase(values,label));
}
extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeRecognizePhrase(JNIEnv* env,jobject,jlongArray ids){
 auto values=toSoundIds(env,ids);if(values.empty())return env->NewStringUTF("0|0|");
 std::lock_guard<std::mutex> lock(gMutex);auto m=gLearning.recognizePhrase(values);
 std::ostringstream s;s<<m.id<<"|"<<std::fixed<<std::setprecision(3)<<m.confidence<<"|"<<m.userMeaning;return env->NewStringUTF(s.str().c_str());
}
extern "C" JNIEXPORT jlong JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeTeachVisual(JNIEnv* env,jobject,jstring label,jintArray cueArray){
 auto name=toUtf8(env,label);auto cue=toCue(env,cueArray);if(name.empty()||cue.empty())return 0;
 std::lock_guard<std::mutex> lock(gMutex);const auto d=gCurrentVisualDescriptor.empty()?visualDescriptor(cue):gCurrentVisualDescriptor;return static_cast<jlong>(gLearning.teachVisual(name,d));
}
extern "C" JNIEXPORT jlong JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeObserveVisualFrame(JNIEnv*,jobject){
 std::lock_guard<std::mutex> lock(gMutex);
 if(gCurrentVisualDescriptor.empty()||gVisualFrameRevision==gLastObservedVisualFrameRevision)return 0;
 const auto now=std::chrono::duration_cast<std::chrono::milliseconds>(
  std::chrono::steady_clock::now().time_since_epoch()).count();
 if(now-gLastVisualObservationMs<1500)return 0;
 gLastVisualObservationMs=now;
 gLastObservedVisualFrameRevision=gVisualFrameRevision;
 double energy=0.0;
 for(const float value:gCurrentVisualDescriptor)energy+=static_cast<double>(value)*value;
 if(energy<1e-8){gCurrentVisualMemoryId=0;return 0;}
 const auto match=gLearning.recognizeVisual(gCurrentVisualDescriptor);
 if(gLearning.visuals().size()>=4096&&(!match.id||match.confidence<0.90F)){gCurrentVisualMemoryId=0;return 0;}
 gCurrentVisualMemoryId=static_cast<std::uint64_t>(gLearning.teachVisual("",gCurrentVisualDescriptor));
 if(gCurrentVisualMemoryId==0)return 0;
 const auto temporalDescriptor=visualTemporalDescriptor();
 if(temporalDescriptor.empty())return static_cast<jlong>(gCurrentVisualMemoryId);
 gRecentVisualFrames.push_back(temporalDescriptor);
 while(gRecentVisualFrames.size()>8)gRecentVisualFrames.pop_front();
 ++gVisualSequenceObservationCount;
 if(gRecentVisualFrames.size()==8&&gVisualSequenceObservationCount%4==0){
  const std::vector<std::vector<float>> frames(gRecentVisualFrames.begin(),gRecentVisualFrames.end());
  const auto sequenceMatch=gLearning.recognizeVisualSequence(frames);
  if(gLearning.visualSequences().size()<2048||(sequenceMatch.id&&sequenceMatch.confidence>=0.88F))
   gCurrentVisualSequenceId=gLearning.teachVisualSequence(frames);
  else gCurrentVisualSequenceId=0;
  gCurrentVisualSequenceConfidence=gCurrentVisualSequenceId?(sequenceMatch.id?sequenceMatch.confidence:1.0F):0.0F;
 }
 return static_cast<jlong>(gCurrentVisualMemoryId);
}
extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeRecognizeVisual(JNIEnv* env,jobject,jintArray cueArray){
 auto cue=toCue(env,cueArray);if(cue.empty())return env->NewStringUTF("0|0|");
 std::lock_guard<std::mutex> lock(gMutex);const auto d=gCurrentVisualDescriptor.empty()?visualDescriptor(cue):gCurrentVisualDescriptor;auto m=gLearning.recognizeVisual(d);
 std::ostringstream s;s<<m.id<<"|"<<std::fixed<<std::setprecision(3)<<m.confidence<<"|"<<m.userLabel;return env->NewStringUTF(s.str().c_str());
}
extern "C" JNIEXPORT void JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeTeachVoiceSample(JNIEnv*,jobject,jfloat measured,jfloat target,jfloat measuredTilt,jfloat targetTilt){
 std::lock_guard<std::mutex> lock(gMutex);gLearning.teachVoiceSample(measured,target,measuredTilt,targetTilt);
}
extern "C" JNIEXPORT jboolean JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeSaveLearning(JNIEnv* env,jobject,jstring path){
 auto p=toUtf8(env,path);if(p.empty())return JNI_FALSE;std::lock_guard<std::mutex> lock(gMutex);return gLearning.save(p)?JNI_TRUE:JNI_FALSE;
}
extern "C" JNIEXPORT jboolean JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeLoadLearning(JNIEnv* env,jobject,jstring path){
 auto p=toUtf8(env,path);if(p.empty())return JNI_FALSE;std::lock_guard<std::mutex> lock(gMutex);
 const bool ok=gLearning.load(p);if(ok)gDialogueContextId=gLearning.dialogueTurns().empty()?0:gLearning.dialogueTurns().back().id;
 return ok?JNI_TRUE:JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeValidateLearning(JNIEnv* env,jobject,jstring path){
  auto filename=toUtf8(env,path);if(filename.empty())return JNI_FALSE;
  std::lock_guard<std::mutex> lock(gMutex);
  neurocore::LearningCortex candidate;
  return candidate.load(filename)?JNI_TRUE:JNI_FALSE;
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
    if (loaded) {
        // Older valid checkpoints may contain fewer sensory neurons. Append the
        // new feature range without changing any existing neuron IDs or memories.
        while (gBrain->neurons().size() < 512) gBrain->addNeuron();
        clearCue();
    }
    return loaded ? JNI_TRUE : JNI_FALSE;
}
