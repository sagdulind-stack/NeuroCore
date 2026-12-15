package org.neurocore.app

/**
 * JNI facade for the bundled llama.cpp inference engine.
 * The native library is loaded by NeuroCoreBridge before these methods are used.
 */
object OfflineTeacherRuntime {
    external fun nativeLoad(modelPath: String, threads: Int): Boolean
    external fun nativeGenerate(prompt: String, maxTokens: Int): String
    external fun nativeUnload()

    fun load(modelPath: String): Boolean = runCatching {
        nativeLoad(modelPath, (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 6))
    }.getOrDefault(false)

    fun generate(prompt: String, maxTokens: Int = 1100): String =
        runCatching { nativeGenerate(prompt, maxTokens.coerceIn(64, 1400)) }.getOrDefault("")

    fun unload() {
        runCatching { nativeUnload() }
    }
}
