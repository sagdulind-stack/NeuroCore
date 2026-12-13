#include <jni.h>
#include "neurocore/auditory_encoder.hpp"
#include "neurocore/brain.hpp"
#include <algorithm>
#include <memory>
#include <mutex>
#include <string>
#include <vector>
namespace {
std::mutex gMutex;
std::unique_ptr<neurocore::Brain> gBrain = std::make_unique<neurocore::Brain>(512);
neurocore::AuditoryEncoder gAuditory(16000);
std::string toUtf8(JNIEnv* env, jstring value) {
    if (!value) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}
}
extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeStatus(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lock(gMutex);
    const std::string status = "C++ event-driven core · neurons=" +
        std::to_string(gBrain->neurons().size()) + " · synapses=" +
        std::to_string(gBrain->synapses().size()) + " · spikes=" +
        std::to_string(gBrain->totalSpikes());
    return env->NewStringUTF(status.c_str());
}
extern "C" JNIEXPORT void JNICALL
Java_org_neurocore_app_NeuroCoreBridge_nativeStep(JNIEnv*, jobject, jdouble dt) {
    std::lock_guard<std::mutex> lock(gMutex); gBrain->step(dt);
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
    const auto events = gAuditory.processFrame(transientFrame.data(), transientFrame.size());
    for (const auto& event : events) {
        const auto id = static_cast<neurocore::NeuronId>(event.channel);
        gBrain->enqueueInputSpike(id, std::clamp(event.strength * 2.0F, 0.1F, 2.0F));
    }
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
    return gBrain->loadState(filename) ? JNI_TRUE : JNI_FALSE;
}
