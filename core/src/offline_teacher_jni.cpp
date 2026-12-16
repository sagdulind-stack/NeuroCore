#include <jni.h>
#include "llama.h"
#include <algorithm>
#include <mutex>
#include <string>
#include <vector>

namespace {
std::mutex gTeacherMutex;
llama_model * gTeacherModel = nullptr;
llama_context * gTeacherContext = nullptr;
const llama_vocab * gTeacherVocab = nullptr;

std::string fromJava(JNIEnv * env, jstring value) {
    if (!value) return {};
    const char * chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

void unloadTeacherLocked() {
    if (gTeacherContext) {
        llama_free(gTeacherContext);
        gTeacherContext = nullptr;
    }
    if (gTeacherModel) {
        llama_model_free(gTeacherModel);
        gTeacherModel = nullptr;
    }
    gTeacherVocab = nullptr;
}
}

extern "C" JNIEXPORT jboolean JNICALL
Java_org_neurocore_app_OfflineTeacherRuntime_nativeLoad(JNIEnv * env, jobject, jstring pathValue, jint threads) {
    const std::string path = fromJava(env, pathValue);
    if (path.empty()) return JNI_FALSE;
    std::lock_guard<std::mutex> lock(gTeacherMutex);
    if (gTeacherModel && gTeacherContext) return JNI_TRUE;

    llama_backend_init();
    auto modelParams = llama_model_default_params();
    modelParams.n_gpu_layers = 0;
    gTeacherModel = llama_model_load_from_file(path.c_str(), modelParams);
    if (!gTeacherModel) return JNI_FALSE;

    auto contextParams = llama_context_default_params();
    // Keep inference buffers bounded while allowing full grading prompts.
    contextParams.n_ctx = 2048;
    contextParams.n_batch = 1536;
    contextParams.n_ubatch = 256;
    contextParams.n_threads = std::clamp(static_cast<int>(threads), 2, 6);
    contextParams.n_threads_batch = contextParams.n_threads;
    contextParams.offload_kqv = false;
    gTeacherContext = llama_init_from_model(gTeacherModel, contextParams);
    if (!gTeacherContext) {
        unloadTeacherLocked();
        return JNI_FALSE;
    }
    gTeacherVocab = llama_model_get_vocab(gTeacherModel);
    if (!gTeacherVocab) {
        unloadTeacherLocked();
        return JNI_FALSE;
    }
    return JNI_TRUE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_neurocore_app_OfflineTeacherRuntime_nativeGenerate(JNIEnv * env, jobject, jstring promptValue, jint maxTokens) {
    const std::string userPrompt = fromJava(env, promptValue);
    if (userPrompt.empty() || userPrompt.size() > 12000) return env->NewStringUTF("");
    std::lock_guard<std::mutex> lock(gTeacherMutex);
    if (!gTeacherModel || !gTeacherContext || !gTeacherVocab) return env->NewStringUTF("");

    llama_memory_clear(llama_get_memory(gTeacherContext), true);
    const std::string formatted =
        "<|im_start|>system\nТы офлайн-учитель NeuroCore. Объясняй материал точно и на русском языке. "
        "Если просят JSON, верни только корректный JSON без Markdown и комментариев.<|im_end|>\n"
        "<|im_start|>user\n" + userPrompt + "<|im_end|>\n<|im_start|>assistant\n";
    const int32_t needed = llama_tokenize(gTeacherVocab, formatted.c_str(),
        static_cast<int32_t>(formatted.size()), nullptr, 0, true, true);
    const int32_t tokenCapacity = -needed;
    // Qwen's grading prompt includes the question, reference and student answer.
    // 480 tokens silently rejected normal evaluation prompts.
    if (tokenCapacity <= 0 || tokenCapacity > 1536) return env->NewStringUTF("");
    std::vector<llama_token> tokens(static_cast<size_t>(tokenCapacity));
    const int32_t tokenCount = llama_tokenize(gTeacherVocab, formatted.c_str(),
        static_cast<int32_t>(formatted.size()), tokens.data(), tokenCapacity, true, true);
    if (tokenCount <= 0) return env->NewStringUTF("");

    auto batch = llama_batch_get_one(tokens.data(), tokenCount);
    if (llama_decode(gTeacherContext, batch) != 0) return env->NewStringUTF("");

    auto samplerParams = llama_sampler_chain_default_params();
    llama_sampler * sampler = llama_sampler_chain_init(samplerParams);
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(0.65f));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    std::string output;
    const int availableContext = 2048 - tokenCount - 8;
    if (availableContext <= 0) {
        llama_sampler_free(sampler);
        return env->NewStringUTF("");
    }
    const int limit = std::clamp(
        std::min(static_cast<int>(maxTokens), availableContext), 1, 1400);
    for (int i = 0; i < limit; ++i) {
        const llama_token token = llama_sampler_sample(sampler, gTeacherContext, -1);
        if (llama_vocab_is_eog(gTeacherVocab, token)) break;
        char piece[512];
        const int32_t length = llama_token_to_piece(gTeacherVocab, token, piece, sizeof(piece), 0, false);
        if (length > 0) output.append(piece, static_cast<size_t>(length));
        if (output.size() > 24000) break;
        llama_sampler_accept(sampler, token);
        llama_token next = token;
        auto nextBatch = llama_batch_get_one(&next, 1);
        if (llama_decode(gTeacherContext, nextBatch) != 0) break;
    }
    llama_sampler_free(sampler);
    return env->NewStringUTF(output.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_org_neurocore_app_OfflineTeacherRuntime_nativeUnload(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(gTeacherMutex);
    unloadTeacherLocked();
}
