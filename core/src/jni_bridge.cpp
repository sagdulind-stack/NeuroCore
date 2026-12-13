#include <jni.h>
#include "neurocore/brain.hpp"
#include <memory>
#include <mutex>
#include <string>
namespace {
std::mutex gMutex;
std::unique_ptr<neurocore::Brain> gBrain=std::make_unique<neurocore::Brain>(512);
}
extern "C" JNIEXPORT jstring JNICALL Java_org_neurocore_app_NeuroCoreBridge_nativeStatus(JNIEnv* env,jobject) {
    std::lock_guard<std::mutex> lock(gMutex);
    const std::string s="C++ event-driven core ready; neurons="+std::to_string(gBrain->neurons().size())+", spikes="+std::to_string(gBrain->totalSpikes());
    return env->NewStringUTF(s.c_str());
}
extern "C" JNIEXPORT void JNICALL Java_org_neurocore_app_NeuroCoreBridge_nativeStep(JNIEnv*,jobject,jdouble dt) {
    std::lock_guard<std::mutex> lock(gMutex); gBrain->step(dt);
}
extern "C" JNIEXPORT void JNICALL Java_org_neurocore_app_NeuroCoreBridge_nativePushAuditorySpikes(JNIEnv* env,jobject,jintArray ids,jfloatArray values) {
    if(!ids||!values)return;
    const jsize n=std::min(env->GetArrayLength(ids),env->GetArrayLength(values));
    jint* a=env->GetIntArrayElements(ids,nullptr); jfloat* b=env->GetFloatArrayElements(values,nullptr);
    if(!a||!b){if(a)env->ReleaseIntArrayElements(ids,a,JNI_ABORT);if(b)env->ReleaseFloatArrayElements(values,b,JNI_ABORT);return;}
    { std::lock_guard<std::mutex> lock(gMutex);
      for(jsize i=0;i<n;++i) gBrain->enqueueInputSpike(static_cast<neurocore::NeuronId>(static_cast<unsigned int>(a[i])%gBrain->neurons().size()),b[i]); }
    env->ReleaseIntArrayElements(ids,a,JNI_ABORT); env->ReleaseFloatArrayElements(values,b,JNI_ABORT);
}
extern "C" JNIEXPORT jboolean JNICALL Java_org_neurocore_app_NeuroCoreBridge_nativeSaveState(JNIEnv*,jobject,jstring) {
    // Deliberately reports failure until versioned atomic serialization is implemented.
    return JNI_FALSE;
}
