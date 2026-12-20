package org.neurocore.app

/**
 * JNI facade for the bundled llama.cpp inference engine.
 * The native library is loaded by NeuroCoreBridge before these methods are used.
 */
object OfflineTeacherRuntime {
    private val nativeAvailable = runCatching { System.loadLibrary("neurocore"); true }.getOrDefault(false)
    external fun nativeLoad(modelPath: String, threads: Int): Boolean
    external fun nativeGenerate(prompt: String, maxTokens: Int): String
    external fun nativeUnload()

    // llama.cpp owns one native context in this app. Serialize access so a second
    // request cannot race a load/unload or accidentally create overlapping contexts.
    @Synchronized
    fun load(modelPath: String): Boolean = if (!nativeAvailable) false else runCatching {
        nativeLoad(modelPath, (Runtime.getRuntime().availableProcessors() - 2).coerceIn(2, 4))
    }.getOrDefault(false)

    @Synchronized
    fun generate(prompt: String, maxTokens: Int = 1100): String =
        if (!nativeAvailable) "" else runCatching { nativeGenerate(prompt, maxTokens.coerceIn(64, 1400)) }.getOrDefault("")

    @Synchronized
    fun unload() {
        if (nativeAvailable) runCatching { nativeUnload() }
    }
}
