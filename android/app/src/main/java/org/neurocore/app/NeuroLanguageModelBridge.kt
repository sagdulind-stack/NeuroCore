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

    suspend fun train(context: Context, text: String, epochs: Int = 1): Boolean = withContext(Dispatchers.IO) {
        if (!available || text.length < 2) return@withContext false
        val governor = ResourceGovernor(context.applicationContext)
        if (!governor.mayRunTraining(governor.snapshot())) return@withContext false
        runCatching {
            nativeTrain(modelFile(context).absolutePath, text.take(12_000), epochs.coerceIn(1, 2))
        }.getOrDefault(false)
    }

    suspend fun trainNewExamples(context: Context, examples: List<Pair<String, String>>): Boolean = withContext(Dispatchers.IO) {
        if (!available || examples.isEmpty()) return@withContext false
        val governor = ResourceGovernor(context.applicationContext)
        if (!governor.mayRunTraining(governor.snapshot())) return@withContext false
        val prefs = context.applicationContext.getSharedPreferences("neurocore_language_training", Context.MODE_PRIVATE)
        var cursor = prefs.getInt("trained_example_count", 0).coerceIn(0, examples.size)
        if (nativeTrainedSteps(modelFile(context).absolutePath) == 0L && cursor > 0) {
            cursor = 0
            prefs.edit().putInt("trained_example_count", 0).apply()
        }
        val target = minOf(examples.size, cursor + 32)
        while (cursor < target) {
            val end = minOf(target, cursor + 8)
            val corpus = examples.subList(cursor, end).joinToString("\n") {
                "Пользователь: \${it.first.take(512)}\nNeuroCore: \${it.second.take(512)}\n"
            }
            val ok = runCatching {
                nativeTrain(modelFile(context).absolutePath, corpus, 1)
            }.getOrDefault(false)
            if (!ok) return@withContext false
            cursor = end
            prefs.edit().putInt("trained_example_count", cursor).apply()
        }
        true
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
