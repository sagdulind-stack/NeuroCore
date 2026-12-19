package org.neurocore.app

import android.content.Context
import java.io.File
import java.util.Properties
import kotlin.math.max

data class LanguageModelStats(
    val examples: Int,
    val contexts: Int,
    val transitions: Int,
    val trainedCharacters: Int
)

/**
 * Small from-scratch Unicode character n-gram language model.
 * It has no pretrained vocabulary or imported weights. It learns only from text
 * explicitly supplied by the user. It is intentionally not marketed as an LLM.
 */
class CharacterLanguageModel(context: Context) {
    companion object {
        private const val MAX_EXAMPLES = 4000
        private const val MAX_TEXT_CHARS = 2048
        private const val MAX_TOTAL_CHARS = 1_000_000
        private const val ORDER = 4
        private const val MAX_CONTEXTS = 60_000
        private const val MAX_NEXT_PER_CONTEXT = 96
        private const val END = 0
    }

    private val file = File(ModelProfileStore.storageRoot(context), "language_model/character_model.properties")
    private val resourceGovernor = ResourceGovernor(context.applicationContext)
    private val examples = ArrayList<Pair<String, String>>()
    private val transitions = HashMap<String, HashMap<Int, Int>>()
    private var trainedCharacters = 0

    init { load() }

    @Synchronized
    fun teach(prompt: String, response: String): Boolean {
        if (!resourceGovernor.mayRunTraining(resourceGovernor.snapshot())) return false
        val q = prompt.trim()
        val a = response.trim()
        if (q.isEmpty() || a.isEmpty() || q.length > MAX_TEXT_CHARS || a.length > MAX_TEXT_CHARS) return false
        if (examples.size >= MAX_EXAMPLES || trainedCharacters + q.length + a.length > MAX_TOTAL_CHARS) return false
        examples.add(q to a)
        addSequence((q + " → " + a + "\n").codePoints().toArray())
        trainedCharacters += q.length + a.length
        return persist()
    }

    @Synchronized
    fun generate(prompt: String, maxOutputChars: Int = 240): String {
        val q = prompt.trim()
        if (q.isEmpty() || examples.isEmpty()) return ""
        val exact = examples.lastOrNull { it.first.equals(q, ignoreCase = true) }
        if (exact != null) return exact.second

        val seed = (q + " → ").codePoints().toArray().toMutableList()
        val output = StringBuilder()
        repeat(maxOutputChars.coerceIn(1, 500)) {
            val next = predict(seed) ?: return@repeat
            if (next == END || next == '\n'.code) return output.toString().trim()
            output.appendCodePoint(next)
            seed.add(next)
            if (seed.size > ORDER) seed.removeAt(0)
            if (output.length >= maxOutputChars) return output.toString().trim()
        }
        return output.toString().trim()
    }

    @Synchronized
    fun stats(): LanguageModelStats = LanguageModelStats(
        examples.size, transitions.size, transitions.values.sumOf { it.size }, trainedCharacters
    )

    @Synchronized
    fun examples(): List<Pair<String, String>> = examples.toList()

    private fun contextKey(points: List<Int>): String = points.joinToString(",")

    private fun addSequence(points: IntArray) {
        for (i in points.indices) {
            val from = max(0, i - ORDER)
            val context = contextKey(points.slice(from until i))
            val next = if (i + 1 <= points.size) points[i] else END
            if (transitions.size >= MAX_CONTEXTS && !transitions.containsKey(context)) continue
            val options = transitions.getOrPut(context) { HashMap() }
            if (options.size < MAX_NEXT_PER_CONTEXT || options.containsKey(next)) {
                options[next] = (options[next] ?: 0) + 1
            }
        }
        val endContext = contextKey(points.takeLast(ORDER).toList())
        val options = transitions.getOrPut(endContext) { HashMap() }
        options[END] = (options[END] ?: 0) + 1
    }

    private fun rebuild() {
        transitions.clear()
        trainedCharacters = 0
        for ((prompt, response) in examples) {
            val sequence = (prompt + " → " + response + "\n").codePoints().toArray()
            addSequence(sequence)
            trainedCharacters += prompt.length + response.length
        }
    }

    private fun predict(seed: List<Int>): Int? {
        for (size in minOf(ORDER, seed.size) downTo 2) {
            val key = contextKey(seed.takeLast(size))
            val options = transitions[key] ?: continue
            return options.entries.maxByOrNull { it.value }?.key
        }
        return null
    }

    private fun persist(): Boolean = runCatching {
        file.parentFile?.mkdirs()
        val p = Properties()
        p.setProperty("version", "1")
        p.setProperty("count", examples.size.toString())
        examples.forEachIndexed { index, pair ->
            p.setProperty("$index.q", pair.first)
            p.setProperty("$index.a", pair.second)
        }
        val temp = File(file.parentFile, "character_model.tmp")
        temp.outputStream().use { p.store(it, "NeuroCore from-scratch character language model"); it.fd.sync() }
        try {
            java.nio.file.Files.move(
                temp.toPath(), file.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: Exception) {
            java.nio.file.Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
        true
    }.getOrDefault(false)

    private fun load() {
        if (!file.isFile) return
        runCatching {
            val p = Properties().apply { file.inputStream().use(::load) }
            val count = (p.getProperty("count") ?: "0").toInt().coerceIn(0, MAX_EXAMPLES)
            var chars = 0
            for (i in 0 until count) {
                val q = p.getProperty("$i.q") ?: continue
                val a = p.getProperty("$i.a") ?: continue
                if (q.isBlank() || a.isBlank() || q.length > MAX_TEXT_CHARS || a.length > MAX_TEXT_CHARS) continue
                if (chars + q.length + a.length > MAX_TOTAL_CHARS) break
                examples.add(q to a)
                chars += q.length + a.length
            }
            rebuild()
        }.onFailure { examples.clear(); transitions.clear(); trainedCharacters = 0 }
    }
}


object CharacterLanguageModelProvider {
    @Volatile private var shared: CharacterLanguageModel? = null
    @Volatile private var sharedProfileId: String = ""
    fun get(context: Context): CharacterLanguageModel {
        val profileId = ModelProfileStore.activeId(context)
        return shared?.takeIf { sharedProfileId == profileId } ?: synchronized(this) {
            if (sharedProfileId != profileId || shared == null) {
                shared = CharacterLanguageModel(context.applicationContext)
                sharedProfileId = profileId
            }
            shared!!
        }
    }
}
