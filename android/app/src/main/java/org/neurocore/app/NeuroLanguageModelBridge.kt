package org.neurocore.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * NeuroCore's own trainable autoregressive neural language model.
 * This is a compact byte-level Elman RNN trained from local text, not a pretrained model.
 */
object NeuroLanguageModelBridge {
    private val available = runCatching { System.loadLibrary("neurocore"); true }.getOrDefault(false)
    private external fun nativeTrain(path: String, text: String, epochs: Int): Boolean
    private external fun nativeGenerate(path: String, prompt: String, maxTokens: Int): String
    private external fun nativeTrainedSteps(path: String): Long

    private fun modelFile(context: Context): File =
        File(context.applicationContext.filesDir, "neurocore_language/neurocore_rnn.bin").apply {
            parentFile?.mkdirs()
        }

    suspend fun train(context: Context, text: String, epochs: Int = 2): Boolean = withContext(Dispatchers.IO) {
        if (!available || text.length < 2) return@withContext false
        val safeText = text.take(180_000)
        runCatching { nativeTrain(modelFile(context).absolutePath, safeText, epochs.coerceIn(1, 5)) }
            .getOrDefault(false)
    }

    suspend fun generate(context: Context, prompt: String, maxTokens: Int = 240): String = withContext(Dispatchers.IO) {
        if (!available || prompt.isBlank()) return@withContext ""
        runCatching {
            nativeGenerate(modelFile(context).absolutePath, prompt.take(1200), maxTokens.coerceIn(1, 500)).trim()
        }.getOrDefault("")
    }

    suspend fun trainedSteps(context: Context): Long = withContext(Dispatchers.IO) {
        if (!available) 0L else runCatching { nativeTrainedSteps(modelFile(context).absolutePath) }.getOrDefault(0L)
    }
}
